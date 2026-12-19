package dev.ujhhgtg.wekit.utils.reflection

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Resolves an ARM64 JNI registration from a semantic function label in the actual ELF.
 * No host offsets, generated Java names, native execution or symbol-loading are required.
 * Unsupported layouts and ambiguous registrations are errors, never a first-match fallback.
 */
class ElfJniLookup(image: ByteArray) {
    data class Registration(val name: String, val signature: String, val functionAddress: Long)
    private data class Section(val nameIndex: Int, val kind: Long, val flags: Long, val address: Long,
                               val offset: Int, val size: Int, val entrySize: Int)
    private val bytes = image
    private val buffer = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN)
    private val sections: List<Section>
    private val names: Map<String, Section>

    init {
        require(image.size in 64..64 * 1024 * 1024) { "ELF size is invalid or exceeds 64 MiB" }
        require(image.take(6).map { it.toInt() and 255 } == listOf(127, 69, 76, 70, 2, 1)) { "Expected ELF64 little-endian" }
        require(u16(18) == 183) { "Expected ARM64 ELF" }
        val table = index(u64(40))
        val stride = u16(58)
        val count = u16(60)
        val stringIndex = u16(62)
        require(stride >= 64 && count in 1..4096 && stringIndex in 1 until count)
        bounds(table.toLong(), stride.toLong() * count)
        sections = List(count) { i ->
            val p = table + i * stride
            val kind = u32(p + 4)
            val size = index(u64(p + 32))
            val offset = index(u64(p + 24))
            if (kind != 8L) bounds(offset.toLong(), size.toLong())
            Section(index(u32(p)), kind, u64(p + 8), u64(p + 16), offset, size, index(u64(p + 56)))
        }
        val stringTable = sections[stringIndex]
        require(stringTable.kind == 3L)
        names = sections.map { section ->
            require(section.nameIndex < stringTable.size)
            cstring(stringTable.offset + section.nameIndex, stringTable.offset + stringTable.size) to section
        }.toMap()
    }

    fun find(semanticName: String): Registration {
        require(semanticName.isNotBlank() && semanticName.length <= 256 && semanticName.all { it.code in 32..126 })
        val needle = (semanticName + '\u0000').toByteArray(Charsets.US_ASCII)
        val strings = HashSet<Long>()
        sections.filter { it.kind != 8L && it.flags and 2L != 0L && it.flags and 4L == 0L }.forEach { section ->
            for (at in section.offset..section.offset + section.size - needle.size) {
                if (at != section.offset && bytes[at - 1] != 0.toByte()) continue
                if (needle.indices.all { bytes[at + it] == needle[it] }) {
                    strings += Math.addExact(section.address, (at - section.offset).toLong())
                }
            }
        }
        check(strings.isNotEmpty()) { "Native semantic label not found: $semanticName" }
        val text = required(".text")
        require(text.flags and 4L != 0L && text.size % 4 == 0)
        val references = HashSet<Long>()
        for (at in text.offset until text.offset + text.size step 4) {
            val instruction = u32(at)
            if (instruction and 0x9f000000 != 0x90000000) continue // ADRP
            val pc = text.address + at - text.offset
            val immediate = ((instruction ushr 5) and 0x7ffff) shl 2 or ((instruction ushr 29) and 3)
            val page = Math.addExact(pc and -4096L, signed(immediate, 21) shl 12)
            if (strings.none { it >= page && it - page < 4096 }) continue
            val register = instruction and 31
            if (register == 31L) continue
            for (delta in 4..48 step 4) {
                if (at + delta >= text.offset + text.size) break
                val next = u32(at + delta)
                if (next and 0xffc00000 == 0x91000000L && (next ushr 5) and 31 == register) {
                    val target = page + ((next ushr 10) and 4095)
                    if (target in strings) { references += pc; break }
                }
                // LLVM may outline independent address materialization into a tiny leaf.
                // Prove that exact leaf preserves the tracked register before crossing BL.
                if (next and 0xfc000000 == 0x94000000L) {
                    val target = pc + delta + (signed(next and 0x03ffffff, 26) shl 2)
                    if (preservesPageRegister(target, register, text)) continue
                    break
                }
                // Do not carry a page value over a branch/call or a register overwrite.
                if (next and 0x7c000000 == 0x14000000L || next and 0xfe000000 == 0xd6000000L ||
                    next and 0xff000010 == 0x54000000L || next and 0x7e000000 == 0x34000000L ||
                    next and 0x7e000000 == 0x36000000L) break
                val store = next and 0x0a000000 == 0x08000000L && next and 0x00400000 == 0L
                if (!store && next and 31 == register) break
            }
        }
        check(references.isNotEmpty()) { "Native semantic label has no ARM64 code reference" }
        val header = required(".eh_frame_hdr")
        require(header.size >= 12 && u32(header.offset) == 0x3b031b01L) { "Unsupported ELF unwind index" }
        val count = index(u32(header.offset + 8))
        require(count > 0 && count.toLong() * 8 <= header.size - 12)
        val starts = LongArray(count) { i ->
            Math.addExact(header.address, buffer.getInt(header.offset + 12 + i * 8).toLong())
        }
        require((1 until count).all { starts[it - 1] <= starts[it] }) { "ELF unwind index is not ordered" }
        val functions = references.map { ref ->
            var low = 0; var high = starts.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (starts[mid] <= ref) low = mid + 1 else high = mid
            }
            check(low > 0 && starts[low - 1] >= text.address) { "Native function boundary not found" }
            starts[low - 1]
        }.toSet()
        val sites = HashMap<Long, Long>()
        visitRelocations { location, info, addend ->
            val pointer = pointer(info, addend)
            if (pointer in functions) sites[location] = pointer
        }
        val wanted = sites.keys.flatMap { listOf(it - 16, it - 8) }.toSet()
        val values = HashMap<Long, Long>()
        visitRelocations { location, info, addend ->
            if (location in wanted) {
                val pointer = pointer(info, addend)
                if (pointer != Long.MIN_VALUE) values[location] = pointer
            }
        }
        val registrations = sites.mapNotNull { (location, function) ->
            val nameAddress = values[location - 16] ?: return@mapNotNull null
            val signatureAddress = values[location - 8] ?: return@mapNotNull null
            val nameOffset = offsetOrNull(nameAddress) ?: return@mapNotNull null
            val signatureOffset = offsetOrNull(signatureAddress) ?: return@mapNotNull null
            val name = cstring(nameOffset)
            val signature = cstring(signatureOffset)
            if (!name.matches(Regex("ZIDL_[A-Za-z0-9_]+")) || !signature.startsWith("(")) return@mapNotNull null
            Registration(name, signature, function)
        }
        check(registrations.size == 1) { "Expected one native registration for $semanticName, found ${registrations.size}" }
        return registrations.single()
    }

    private fun preservesPageRegister(address: Long, register: Long, text: Section): Boolean {
        if (register == 30L || address < text.address || address - text.address >= text.size || address % 4 != 0L) return false
        val start = text.offset + (address - text.address).toInt()
        for (at in start until minOf(start + 64, text.offset + text.size) step 4) {
            val instruction = u32(at)
            if (instruction == 0xd65f03c0L) return true // RET X30
            if (instruction == 0xd503201fL) continue // NOP
            // Deliberately narrow: address arithmetic and register moves only. Unknown
            // instructions, nested calls, branches and loads/stores cannot prove preservation.
            val addressOp = instruction and 0x9f000000 == 0x90000000L ||
                instruction and 0xffc00000 == 0x91000000L ||
                instruction and 0x7f800000 == 0x52800000L ||
                instruction and 0x7f800000 == 0x72800000L ||
                instruction and 0xffe0ffe0 == 0xaa0003e0L
            if (!addressOp || instruction and 31 == register || instruction and 31 == 30L) return false
        }
        return false
    }

    private inline fun visitRelocations(visit: (Long, Long, Long) -> Unit) {
        val section = required(".rela.dyn")
        if (section.kind == 4L) {
            require(section.entrySize == 24 && section.size % 24 == 0)
            for (at in section.offset until section.offset + section.size step 24) {
                visit(u64(at), u64(at + 8), buffer.getLong(at + 16))
            }
            return
        }
        require(section.kind == 0x60000002L && section.size >= 4 && u32(section.offset) == 0x32535041L) {
            "Unsupported ELF relocation stream"
        }
        val stream = SignedLeb(section.offset + 4, section.offset + section.size)
        val total = stream.read()
        require(total in 0..2_000_000)
        var current = stream.read()
        var emitted = 0L
        var addend = 0L
        while (emitted < total) {
            val size = stream.read()
            val flags = stream.read()
            require(size in 1..total - emitted && flags in 0..15 && (flags and 4 == 0L || flags and 8 != 0L))
            var delta = if (flags and 2 != 0L) stream.read() else 0
            var info = if (flags and 1 != 0L) stream.read() else 0
            var addDelta = if (flags and 12 == 12L) stream.read() else 0
            repeat(size.toInt()) {
                if (flags and 2 == 0L) delta = stream.read()
                current = Math.addExact(current, delta)
                require(current >= 0)
                if (flags and 1 == 0L) info = stream.read()
                if (flags and 8 != 0L) {
                    if (flags and 4 == 0L) addDelta = stream.read()
                    addend = Math.addExact(addend, addDelta)
                } else addend = 0
                visit(current, info, addend)
            }
            emitted += size
        }
        require(stream.position == section.offset + section.size) { "Trailing ELF relocation data" }
    }

    private fun pointer(info: Long, addend: Long): Long = when (info and 0xffffffffL) {
        1027L -> addend // R_AARCH64_RELATIVE
        257L -> { // R_AARCH64_ABS64; only symbols defined by this ELF are useful here.
            val symbols = required(".dynsym")
            require(symbols.entrySize == 24)
            val index = info ushr 32
            require(index < symbols.size / 24)
            val at = symbols.offset + index.toInt() * 24
            if (u16(at + 6) == 0) Long.MIN_VALUE else Math.addExact(u64(at + 8), addend)
        }
        else -> Long.MIN_VALUE
    }

    private inner class SignedLeb(var position: Int, private val end: Int) {
        fun read(): Long {
            var value = 0L
            for (shift in 0..63 step 7) {
                require(position < end) { "Truncated signed LEB128" }
                val byte = bytes[position++].toInt() and 255
                if (shift == 63) require(byte == 0 || byte == 127) { "Signed LEB128 overflow" }
                value = value or ((byte and 127).toLong() shl shift)
                if (byte and 128 == 0) {
                    return if (shift == 63) value else signed(value, shift + 7)
                }
            }
            error("Signed LEB128 overflow")
        }
    }

    private fun offsetOrNull(address: Long): Int? = sections.firstOrNull {
        it.kind != 8L && address >= it.address && address - it.address < it.size
    }?.let { it.offset + (address - it.address).toInt() }
    private fun required(name: String) = checkNotNull(names[name]) { "Missing ELF section: $name" }
    private fun cstring(at: Int, end: Int = bytes.size): String {
        bounds(at.toLong(), 1)
        val limit = minOf(end, at + 4096)
        var cursor = at
        while (cursor < limit && bytes[cursor] != 0.toByte()) cursor++
        require(cursor < limit) { "Unterminated ELF string" }
        return String(bytes, at, cursor - at, Charsets.US_ASCII)
    }
    private fun signed(value: Long, bits: Int): Long = (value shl (64 - bits)) shr (64 - bits)
    private fun index(value: Long): Int { require(value in 0..Int.MAX_VALUE); return value.toInt() }
    private fun bounds(at: Long, length: Long) {
        require(at >= 0 && length >= 0 && at <= bytes.size && length <= bytes.size - at) { "ELF data outside image" }
    }
    private fun u16(at: Int): Int { bounds(at.toLong(), 2); return buffer.getShort(at).toInt() and 65535 }
    private fun u32(at: Int): Long { bounds(at.toLong(), 4); return buffer.getInt(at).toLong() and 0xffffffffL }
    private fun u64(at: Int): Long { bounds(at.toLong(), 8); return buffer.getLong(at) }
}
