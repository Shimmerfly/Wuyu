package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class MentionWirePatchTest {
    private fun varint(number: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var n = number
        while (n >= 128) { out.write((n and 127) or 128); n = n ushr 7 }
        out.write(n); return out.toByteArray()
    }
    private fun field(number: Int, bytes: ByteArray) = varint((number shl 3) or 2) + varint(bytes.size) + bytes
    private fun text(number: Int, value: String) = field(number, value.toByteArray())
    @Test fun patchPreservesUnknownFieldsOrderAndOtherMessages() {
        val unknown = byteArrayOf(0x08, 0x81.toByte(), 0x00, 0x7d, 1, 2, 3, 4)
        val item = text(2, "正文") + text(6, "old") + unknown
        val untouched = text(2, "其他消息") + text(6, "untouched")
        val tail = field(120, byteArrayOf(0, 1, 2, 3))
        val original = byteArrayOf(8, 2) + field(2, item) + field(2, untouched) + tail
        val result = MentionWirePatch.patch(original, 6, mapOf(0 to "<msgsource/>"))
        assertArrayEquals(byteArrayOf(8, 2) + field(2, text(2, "正文") + text(6, "<msgsource/>") + unknown) +
            field(2, untouched) + tail, result)
    }
    @Test fun insertsAbsentQuoteSourceAndRewritesLengthBoundary() {
        val item = text(6, "x".repeat(120))
        val source = "<msgsource><atuserlist><![CDATA[a]]></atuserlist></msgsource>"
        assertArrayEquals(field(2, item + text(12, source)),
            MentionWirePatch.patch(field(2, item), 12, mapOf(0 to source)))
    }
    @Test fun malformedWireAndDuplicateSourceNeverProduceRewrittenRequest() {
        listOf(byteArrayOf(0x12, 127, 1), byteArrayOf(0x12, 0x80.toByte()),
            field(2, text(6, "a") + text(6, "b")), field(2, byteArrayOf(0x30, 1)),
            byteArrayOf(0)).forEach { malformed ->
            assertThrows(IllegalArgumentException::class.java) {
                MentionWirePatch.patch(malformed, 6, mapOf(0 to "new"))
            }
        }
        assertThrows(IllegalStateException::class.java) {
            MentionWirePatch.patch(field(2, byteArrayOf(0x0b)), 6, mapOf(0 to "new"))
        }
    }
    @Test fun absentEditsAreByteIdenticalAndInvalidIndexRejected() {
        val original = field(2, text(2, "正文"))
        assertSame(original, MentionWirePatch.patch(original, 6, emptyMap()))
        assertThrows(IllegalArgumentException::class.java) {
            MentionWirePatch.patch(original, 6, mapOf(1 to "new"))
        }
    }
}
