package dev.ujhhgtg.wekit.utils.reflection

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ElfJniLookupTest {
    private val semantic = "JniToggleMuteMicroPhoneAsync"

    @Test fun resolvesPlainRelocationsWithDifferentFileAndVirtualAddresses() {
        val result = ElfJniLookup(fixture()).find(semantic)
        assertEquals("ZIDL_BBV", result.name)
        assertEquals("(JLjava/lang/Object;)V", result.signature)
        assertEquals(0x3000L, result.functionAddress)
    }

    @Test fun resolvesPackedRelocationsIncludingNegativeAddendDeltas() {
        for (packing in listOf("grouped", "ungrouped", "addend-groups")) {
            assertEquals("ZIDL_BBV", ElfJniLookup(fixture(packing)).find(semantic).name)
        }
    }

    @Test fun rejectsTruncatedAndUnsupportedImages() {
        val image = fixture()
        for (size in listOf(0, 5, 63, 512, image.size - 1)) {
            assertThrows(IllegalArgumentException::class.java) { ElfJniLookup(image.copyOf(size)).find(semantic) }
        }
        val wrongMachine = fixture()
        wrongMachine[18] = 62
        assertThrows(IllegalArgumentException::class.java) { ElfJniLookup(wrongMachine) }
        val oversizedSection = fixture()
        ByteBuffer.wrap(oversizedSection).order(ByteOrder.LITTLE_ENDIAN).putLong(1024 + 2 * 64 + 32, Long.MAX_VALUE)
        assertThrows(IllegalArgumentException::class.java) { ElfJniLookup(oversizedSection) }
    }

    @Test fun doesNotCarryAdrpAcrossRegisterWritesOrCalls() {
        for (intervening in listOf(0xaa0303e2.toInt(), 0x94000000.toInt())) {
            val image = fixture()
            val b = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(520, b.getInt(516))
            b.putInt(516, intervening)
            b.putInt(524, 0xd65f03c0.toInt())
            assertThrows(IllegalStateException::class.java) { ElfJniLookup(image).find(semantic) }
        }
    }

    @Test fun refusesAmbiguousRegistrationsInsteadOfChoosingFirst() {
        assertThrows(IllegalStateException::class.java) { ElfJniLookup(fixture(duplicate = true)).find(semantic) }
    }

    @Test fun followsOnlyProvenRegisterPreservingOutlinedLeaves() {
        val image = fixture()
        val b = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(520, b.getInt(516))
        b.putInt(516, 0x94000007.toInt()) // BL +28 to leaf at 544
        b.putInt(524, 0xd65f03c0.toInt())
        b.putInt(544, 0x90000001.toInt()) // ADRP X1 (preserves X2)
        b.putInt(548, 0x91000023.toInt()) // ADD X3, X1, #0
        b.putInt(552, 0xd65f03c0.toInt())
        assertEquals("ZIDL_BBV", ElfJniLookup(image).find(semantic).name)
        for (invalid in listOf(0x90000002.toInt(), 0x9000001e.toInt(), 0x94000000.toInt(), 0xf9400002.toInt())) {
            b.putInt(544, invalid)
            assertThrows(IllegalStateException::class.java) { ElfJniLookup(image).find(semantic) }
        }
    }

    @Test fun rejectsMalformedPackedGroupsAndMissingMetadata() {
        val image = fixture("grouped")
        // Header(4), relocation count(1), initial address(3), group size(1), flags(1).
        val broken = image.copyOf()
        broken[617] = 4 // GROUPED_BY_ADDEND without HAS_ADDEND
        assertThrows(IllegalArgumentException::class.java) { ElfJniLookup(broken).find(semantic) }
        val missingLabel = fixture()
        missingLabel[160] = 'X'.code.toByte()
        assertThrows(IllegalStateException::class.java) { ElfJniLookup(missingLabel).find(semantic) }
        val invalidHeader = fixture()
        invalidHeader[579] = 0 // unsupported unwind table encoding
        assertThrows(IllegalArgumentException::class.java) { ElfJniLookup(invalidHeader).find(semantic) }
    }

    private fun fixture(packing: String = "plain", duplicate: Boolean = false): ByteArray {
        val bytes = ByteArray(1472)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun string(at: Int, value: String) { value.toByteArray(Charsets.US_ASCII).copyInto(bytes, at) }
        byteArrayOf(127, 69, 76, 70, 2, 1).copyInto(bytes)
        b.putShort(18, 183); b.putLong(40, 1024); b.putShort(58, 64); b.putShort(60, 7); b.putShort(62, 1)
        val names = "\u0000.shstrtab\u0000.rodata\u0000.text\u0000.eh_frame_hdr\u0000.rela.dyn\u0000.data\u0000"
        string(64, names)
        fun section(i: Int, name: String, kind: Int, flags: Long, address: Long, offset: Int, size: Int, stride: Long = 0) {
            val at = 1024 + i * 64
            b.putInt(at, names.indexOf(name)); b.putInt(at + 4, kind); b.putLong(at + 8, flags)
            b.putLong(at + 16, address); b.putLong(at + 24, offset.toLong()); b.putLong(at + 32, size.toLong())
            b.putLong(at + 56, stride)
        }
        section(0, "", 0, 0, 0, 0, 0)
        section(1, ".shstrtab", 3, 0, 0, 64, names.length)
        section(2, ".rodata", 1, 2, 0x5000, 160, 160)
        section(3, ".text", 1, 6, 0x3000, 512, 64)
        section(4, ".eh_frame_hdr", 1, 2, 0x6000, 576, 20)
        section(6, ".data", 1, 3, 0x7000, 800, 64)
        string(160, semantic); string(208, "ZIDL_BBV"); string(240, "(JLjava/lang/Object;)V")
        string(272, "ZIDL_CCV")
        for (at in 512 until 576 step 4) b.putInt(at, 0xd503201f.toInt())
        b.putInt(512, 0xd0000002.toInt()) // ADRP X2, PC + 2 pages
        b.putInt(516, 0x91000042.toInt()) // ADD X2, X2, #0
        b.putInt(520, 0xd65f03c0.toInt()) // RET
        b.putInt(576, 0x3b031b01); b.putInt(584, 1)
        b.putInt(588, -0x3000); b.putInt(592, 0)
        val pointers = mutableListOf(0x5030L, 0x5050L, 0x3000L)
        if (duplicate) pointers += listOf(0x5070L, 0x5050L, 0x3000L)
        if (packing == "plain") {
            section(5, ".rela.dyn", 4, 2, 0x6500, 608, pointers.size * 24, 24)
            pointers.forEachIndexed { i, address ->
                b.putLong(608 + i * 24, 0x7000L + i * 8)
                b.putLong(616 + i * 24, 1027)
                b.putLong(624 + i * 24, address)
            }
        } else {
            val stream = ByteArrayOutputStream()
            stream.write("APS2".toByteArray())
            fun leb(value: Long) {
                var rest = value
                while (true) {
                    val low = (rest and 127).toInt()
                    rest = rest shr 7
                    val done = rest == 0L && low and 64 == 0 || rest == -1L && low and 64 != 0
                    stream.write(if (done) low else low or 128)
                    if (done) return
                }
            }
            leb(pointers.size.toLong()); leb(0x6ff8)
            var previous = 0L
            if (packing == "addend-groups") {
                for (value in pointers) {
                    leb(1); leb(15); leb(8); leb(1027); leb(value - previous); previous = value
                }
            } else {
                val grouped = packing == "grouped"
                leb(pointers.size.toLong()); leb(if (grouped) 11 else 8)
                if (grouped) { leb(8); leb(1027) }
                for (value in pointers) {
                    if (!grouped) { leb(8); leb(1027) }
                    leb(value - previous); previous = value
                }
            }
            val packed = stream.toByteArray()
            packed.copyInto(bytes, 608)
            section(5, ".rela.dyn", 0x60000002, 2, 0x6500, 608, packed.size)
        }
        return bytes
    }
}
