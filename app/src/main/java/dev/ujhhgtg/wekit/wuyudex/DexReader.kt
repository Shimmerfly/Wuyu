package dev.ujhhgtg.wekit.wuyudex

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.Adler32

/** Independent standard-DEX reader. All offsets and instruction boundaries are checked. */
class DexReader(
    data: ByteBuffer,
    val origin: String,
    private val headerStart: Int = 0,
    containerSize: Int = data.limit(),
) {
    constructor(bytes: ByteArray, origin: String) : this(ByteBuffer.wrap(bytes), origin)
    private var buffer: ByteBuffer? = data.asReadOnlyBuffer().apply { limit(containerSize) }
    private val byteCount = containerSize
    fun close() { buffer = null; stringCache.clear() }
    fun u8(p: Int): Int = (buffer ?: error("Parser is closed")).get(p).toInt() and 255
    fun u16(p: Int): Int = u8(p) or (u8(p + 1) shl 8)
    fun i32(p: Int): Int = u16(p) or (u16(p + 2) shl 16)
    fun offset(p: Int): Int = i32(p).also { require(it >= 0 && it <= byteCount) { "$origin: invalid offset at $p" } }
    fun range(p: Int, size: Long) {
        require(p >= 0 && size >= 0 && p.toLong() + size <= byteCount) { "$origin: truncated data at $p ($size bytes)" }
    }
    class Cursor(var p: Int)
    fun uleb(c: Cursor): Int {
        var result = 0
        for (shift in 0..28 step 7) {
            val b = u8(c.p++)
            require(shift != 28 || b < 16) { "$origin: invalid ULEB128" }
            result = result or ((b and 127) shl shift)
            if (b < 128) return result
        }
        error("$origin: unterminated ULEB128")
    }
    private fun table(countAt: Int, offsetAt: Int, width: Int, minStart: Int): Pair<Int, Int> {
        val count = i32(countAt)
        val start = offset(offsetAt)
        range(start, count.toLong() * width)
        require(count >= 0 && (count == 0 || start >= minStart))
        return count to start
    }
    // DEX strings are sorted, so exact queries can binary-search without materializing the table.
    private val stringCache = object : LinkedHashMap<Int, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>) = size > 256
    }
    val strings: List<String>
    val types: Array<String>
    val methodCount: Int
    val methodStart: Int
    val fieldCount: Int
    val fieldStart: Int
    val protoStart: Int
    val classCount: Int
    val classStart: Int
    val methodAccess: IntArray
    val methodCode: IntArray
    val fieldAccess: IntArray
    val classByType: IntArray
    val classMethods: Array<IntArray>
    val classFields: Array<IntArray>

    init {
        require(headerStart >= 0 && headerStart <= byteCount && byteCount <= data.limit() && byteCount - headerStart >= 112) {
            "$origin: truncated DEX header"
        }
        fun h8(offset: Int) = u8(headerStart + offset)
        fun h32(offset: Int) = i32(headerStart + offset)
        require(h8(0) == 100 && h8(1) == 101 && h8(2) == 120 && h8(3) == 10 && h8(7) == 0) { "$origin: not standard DEX" }
        val version = String(ByteArray(3) { h8(4 + it).toByte() }, Charsets.US_ASCII)
        require(version in setOf("035", "037", "038", "039", "040", "041")) { "$origin: unsupported DEX $version" }
        val headerSize = if (version == "041") 120 else 112
        require(headerSize <= byteCount - headerStart) { "$origin: truncated DEX header" }
        val fileSize = h32(32)
        require(fileSize >= headerSize && fileSize <= byteCount - headerStart) { "$origin: invalid DEX header" }
        require(h32(36) == headerSize && h32(40) == 0x12345678) { "$origin: invalid DEX header" }
        if (version == "041") {
            require(h32(0x74) == headerStart && h32(0x70) == byteCount) { "$origin: invalid DEX container header" }
        } else {
            require(headerStart == 0 && fileSize == byteCount) { "$origin: invalid DEX header" }
        }
        val fileEnd = headerStart + fileSize
        val adler = Adler32()
        val sha = MessageDigest.getInstance("SHA-1")
        val chunk = ByteArray(32 * 1024)
        val input = data.asReadOnlyBuffer().apply {
            position(headerStart + 12)
            limit(fileEnd)
        }
        while (input.hasRemaining()) {
            val start = input.position()
            val length = minOf(chunk.size, input.remaining())
            input.get(chunk, 0, length)
            adler.update(chunk, 0, length)
            val skip = (headerStart + 32 - start).coerceAtLeast(0).coerceAtMost(length)
            sha.update(chunk, skip, length - skip)
        }
        require(adler.value == (h32(8).toLong() and 0xffffffffL)) { "$origin: checksum mismatch" }
        require(sha.digest().contentEquals(ByteArray(20) { h8(12 + it).toByte() })) { "$origin: signature mismatch" }
        val minSectionStart = headerStart + headerSize
        val (stringCount, stringStart) = table(headerStart + 56, headerStart + 60, 4, minSectionStart)
        strings = object : AbstractList<String>() {
            override val size = stringCount
            override fun get(index: Int): String {
                require(index in 0 until size)
                return synchronized(stringCache) {
                    stringCache.getOrPut(index) { readString(offset(stringStart + index * 4)) }
                }
            }
        }
        val (typeCount, typeStart) = table(headerStart + 64, headerStart + 68, 4, minSectionStart)
        types = Array(typeCount) { strings[i32(typeStart + it * 4)] }
        protoStart = table(headerStart + 72, headerStart + 76, 12, minSectionStart).second
        val fields = table(headerStart + 80, headerStart + 84, 8, minSectionStart)
        fieldCount = fields.first; fieldStart = fields.second
        val methods = table(headerStart + 88, headerStart + 92, 8, minSectionStart)
        methodCount = methods.first; methodStart = methods.second
        val classes = table(headerStart + 96, headerStart + 100, 32, minSectionStart)
        classCount = classes.first; classStart = classes.second
        methodAccess = IntArray(methodCount) { -1 }
        methodCode = IntArray(methodCount)
        fieldAccess = IntArray(fieldCount) { -1 }
        classByType = IntArray(typeCount) { -1 }
        classMethods = Array(classCount) { intArrayOf() }
        classFields = Array(classCount) { intArrayOf() }
        for (i in 0 until classCount) {
            val p = classStart + i * 32
            val type = i32(p)
            require(classByType[type] == -1) { "$origin: duplicate class definition" }
            classByType[type] = i
            val data = offset(p + 24)
            if (data == 0) continue
            val c = Cursor(data)
            val counts = IntArray(4) { uleb(c) }
            require(counts.all { it >= 0 } && counts[0].toLong() + counts[1] <= fieldCount && counts[2].toLong() + counts[3] <= methodCount)
            val fs = ArrayList<Int>(counts[0] + counts[1])
            val ms = ArrayList<Int>(counts[2] + counts[3])
            for (group in 0..3) {
                var id = 0
                repeat(counts[group]) {
                    id = Math.addExact(id, uleb(c))
                    val access = uleb(c)
                    if (group < 2) {
                        require(fieldAccess[id] == -1 && u16(fieldStart + id * 8) == type)
                        fieldAccess[id] = access; fs.add(id)
                    } else {
                        require(methodAccess[id] == -1 && u16(methodStart + id * 8) == type)
                        methodAccess[id] = access; methodCode[id] = uleb(c); ms.add(id)
                        if (methodCode[id] != 0) range(methodCode[id], 16)
                    }
                }
            }
            classFields[i] = fs.toIntArray(); classMethods[i] = ms.toIntArray()
        }
    }

    private fun readString(start: Int): String {
        val c = Cursor(start)
        val length = uleb(c)
        require(length in 0..byteCount)
        val chars = CharArray(length)
        for (i in chars.indices) {
            val b = u8(c.p++)
            val value = when {
                b in 1..127 -> b
                b and 0xe0 == 0xc0 -> {
                    val b2 = u8(c.p++); require(b2 and 0xc0 == 0x80)
                    ((b and 31) shl 6 or (b2 and 63)).also { require(it == 0 || it >= 128) }
                }
                b and 0xf0 == 0xe0 -> {
                    val b2 = u8(c.p++); val b3 = u8(c.p++)
                    require(b2 and 0xc0 == 0x80 && b3 and 0xc0 == 0x80)
                    ((b and 15) shl 12 or ((b2 and 63) shl 6) or (b3 and 63)).also { require(it >= 2048) }
                }
                else -> error("$origin: invalid modified UTF-8")
            }
            chars[i] = value.toChar()
        }
        require(u8(c.p) == 0) { "$origin: invalid string terminator" }
        return String(chars)
    }

    fun typeList(p: Int): List<String> {
        if (p == 0) return emptyList()
        val count = i32(p); range(p + 4, count.toLong() * 2)
        return List(count) { types[u16(p + 4 + it * 2)] }
    }
    fun methodOwner(id: Int) = types[u16(methodStart + id * 8)]
    fun methodName(id: Int) = strings[i32(methodStart + id * 8 + 4)]
    fun methodProto(id: Int) = protoStart + u16(methodStart + id * 8 + 2) * 12
    fun methodParams(id: Int) = typeList(offset(methodProto(id) + 8))
    fun methodReturn(id: Int) = types[i32(methodProto(id) + 4)]
    fun methodDescriptor(id: Int) = methodOwner(id) + "->" + methodName(id) + "(" + methodParams(id).joinToString("") + ")" + methodReturn(id)
    fun fieldOwner(id: Int) = types[u16(fieldStart + id * 8)]
    fun fieldName(id: Int) = strings[i32(fieldStart + id * 8 + 4)]
    fun fieldType(id: Int) = types[u16(fieldStart + id * 8 + 2)]
    fun fieldDescriptor(id: Int) = fieldOwner(id) + "->" + fieldName(id) + ":" + fieldType(id)

    /** Payloads are data, never instructions. The visitor sees real instruction starts only. */
    fun instructions(id: Int, visit: (Int, Int) -> Unit) {
        val code = methodCode[id]
        if (code == 0) return
        val size = i32(code + 12)
        range(code + 16, size.toLong() * 2)
        val end = code + 16 + size * 2
        var p = code + 16
        while (p < end) {
            val unit = u16(p)
            val op = unit and 255
            val width: Long = if (op == 0 && unit != 0) {
                when (unit) {
                    0x100 -> { range(p, 4); 4L + u16(p + 2) * 2L }
                    0x200 -> { range(p, 4); 2L + u16(p + 2) * 4L }
                    0x300 -> {
                        range(p, 8)
                        val n = i32(p + 4).toLong() and 0xffffffffL
                        4L + (u16(p + 2) * n + 1L) / 2L
                    }
                    else -> error("$origin: unknown payload $unit")
                }
            } else WIDTHS[op].toLong()
            require(width > 0 && p.toLong() + width * 2 <= end) { "$origin: invalid opcode/boundary in ${methodDescriptor(id)} at $p" }
            if (op != 0 || unit == 0) visit(p, op)
            p += (width * 2).toInt()
        }
        check(p == end)
    }

    val stringUsers: Map<Int, IntArray> by lazy {
        val users = HashMap<Int, MutableList<Int>>()
        for (id in 0 until methodCount) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("DEX indexing cancelled")
            val seen = HashSet<Int>()
            instructions(id) { p, op ->
                if (op == 0x1a || op == 0x1b) {
                    val index = if (op == 0x1a) u16(p + 2) else i32(p + 2)
                    require(index in strings.indices)
                    if (seen.add(index)) users.getOrPut(index) { ArrayList() }.add(id)
                }
            }
        }
        users.mapValues { it.value.toIntArray() }
    }

    data class Code(val strings: List<String>, val numbers: List<Long>, val invokes: List<Int>,
                    val reads: List<Int>, val writes: List<Int>, val opcodes: List<Int>)
    fun code(id: Int): Code {
        val ss = LinkedHashSet<String>(); val ns = LinkedHashSet<Long>(); val calls = LinkedHashSet<Int>()
        val reads = LinkedHashSet<Int>(); val writes = LinkedHashSet<Int>(); val ops = ArrayList<Int>()
        instructions(id) { p, op ->
            ops.add(op)
            when (op) {
                0x1a -> ss.add(strings[u16(p + 2)])
                0x1b -> ss.add(strings[i32(p + 2)])
                0x12 -> ns.add((u16(p).toShort().toInt() shr 12).toLong())
                0x13, 0x16 -> ns.add(u16(p + 2).toShort().toLong())
                0x14, 0x17 -> ns.add(i32(p + 2).toLong())
                0x15 -> ns.add((u16(p + 2) shl 16).toLong())
                0x18 -> ns.add((i32(p + 2).toLong() and 0xffffffffL) or (i32(p + 6).toLong() shl 32))
                0x19 -> ns.add(u16(p + 2).toLong() shl 48)
                in 0x52..0x58, in 0x60..0x66 -> reads.add(u16(p + 2))
                in 0x59..0x5f, in 0x67..0x6d -> writes.add(u16(p + 2))
                in 0x6e..0x72, in 0x74..0x78, 0xfa, 0xfb -> calls.add(u16(p + 2))
                in 0xd0..0xd7 -> ns.add(u16(p + 2).toShort().toLong())
                in 0xd8..0xe2 -> ns.add(u8(p + 3).toByte().toLong())
            }
        }
        return Code(ss.toList(), ns.toList(), calls.toList(), reads.toList(), writes.toList(), ops)
    }

    data class Relations(val calls: Array<IntArray>, val reads: Array<IntArray>, val writes: Array<IntArray>)
    val relations: Relations by lazy {
        val calls = arrayOfNulls<MutableList<Int>>(methodCount)
        val reads = arrayOfNulls<MutableList<Int>>(fieldCount)
        val writes = arrayOfNulls<MutableList<Int>>(fieldCount)
        fun add(array: Array<MutableList<Int>?>, target: Int, user: Int) {
            val list = array[target] ?: ArrayList<Int>().also { array[target] = it }
            if (list.lastOrNull() != user) list.add(user)
        }
        for (id in 0 until methodCount) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("DEX relation indexing cancelled")
            instructions(id) { p, op -> when (op) {
                in 0x6e..0x72, in 0x74..0x78, 0xfa, 0xfb -> add(calls, u16(p + 2), id)
                in 0x52..0x58, in 0x60..0x66 -> add(reads, u16(p + 2), id)
                in 0x59..0x5f, in 0x67..0x6d -> add(writes, u16(p + 2), id)
            } }
        }
        val empty = intArrayOf()
        Relations(Array(methodCount) { calls[it]?.toIntArray() ?: empty },
            Array(fieldCount) { reads[it]?.toIntArray() ?: empty }, Array(fieldCount) { writes[it]?.toIntArray() ?: empty })
    }

    fun memberIds(owner: String, methods: Boolean): kotlin.ranges.IntRange {
        val type = types.indexOf(owner)
        if (type < 0) return IntRange.EMPTY
        val start = if (methods) methodStart else fieldStart
        val count = if (methods) methodCount else fieldCount
        fun lowerBound(target: Int): Int {
            var lo = 0; var hi = count
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (u16(start + mid * 8) < target) lo = mid + 1 else hi = mid
            }
            return lo
        }
        return lowerBound(type) until lowerBound(type + 1)
    }

    data class Annotation(val type: String, val elements: Map<String, Any?>)
    fun annotations(classIndex: Int): List<Annotation> {
        val directory = offset(classStart + classIndex * 32 + 20)
        if (directory == 0) return emptyList()
        val set = offset(directory)
        if (set == 0) return emptyList()
        val count = i32(set); range(set + 4, count.toLong() * 4)
        return List(count) { encodedAnnotation(Cursor(offset(set + 4 + it * 4) + 1)) }
    }
    private fun encodedAnnotation(c: Cursor, depth: Int = 0): Annotation {
        require(depth <= 32) { "$origin: annotation nesting limit" }
        val type = types[uleb(c)]
        val count = uleb(c); require(count in 0..strings.size)
        val values = LinkedHashMap<String, Any?>()
        repeat(count) { values[strings[uleb(c)]] = encodedValue(c, depth + 1) }
        return Annotation(type, values)
    }
    private fun encodedValue(c: Cursor, depth: Int = 0): Any? {
        require(depth <= 32) { "$origin: annotation nesting limit" }
        val tag = u8(c.p++); val kind = tag and 31; val width = (tag ushr 5) + 1
        if (kind == 0x1c) {
            require(width == 1)
            val size = uleb(c); require(size in 0..byteCount)
            return List(size) { encodedValue(c, depth + 1) }
        }
        if (kind == 0x1d) { require(width == 1); return encodedAnnotation(c, depth + 1) }
        if (kind == 0x1e) { require(width == 1); return null }
        if (kind == 0x1f) { require(width <= 2); return width == 2 }
        var value = 0L
        repeat(width) { value = value or (u8(c.p++).toLong() shl (it * 8)) }
        return when (kind) {
            0x17 -> strings[value.toInt()]
            0x18 -> types[value.toInt()]
            0x00, 0x02, 0x03, 0x04, 0x06, 0x10, 0x11, 0x15, 0x16, 0x19, 0x1a, 0x1b -> value
            else -> error("$origin: unsupported encoded value $kind")
        }
    }

    companion object {
        val WIDTHS = IntArray(256).apply {
            fun widths(a: Int, b: Int, w: Int) { for (i in a..b) this[i] = w }
            widths(0, 1, 1); this[4] = 1; this[7] = 1; widths(10, 18, 1)
            widths(0x1d, 0x1e, 1); widths(0x27, 0x28, 1); widths(0x2d, 0x3d, 2)
            widths(0x44, 0x6d, 2); widths(0x6e, 0x72, 3); widths(0x74, 0x78, 3)
            widths(0x7b, 0x8f, 1); widths(0x90, 0xaf, 2); widths(0xb0, 0xcf, 1)
            widths(0xd0, 0xe2, 2); widths(0xfa, 0xfb, 4); widths(0xfc, 0xfd, 3); widths(0xfe, 0xff, 2)
            mapOf(2 to 2, 3 to 3, 5 to 2, 6 to 3, 8 to 2, 9 to 3, 0x13 to 2, 0x14 to 3, 0x15 to 2,
                0x16 to 2, 0x17 to 3, 0x18 to 5, 0x19 to 2, 0x1a to 2, 0x1b to 3, 0x1c to 2,
                0x1f to 2, 0x20 to 2, 0x21 to 1, 0x22 to 2, 0x23 to 2, 0x24 to 3, 0x25 to 3,
                0x26 to 3, 0x29 to 2, 0x2a to 3, 0x2b to 3, 0x2c to 3).forEach { (op, w) -> this[op] = w }
        }
    }
}
