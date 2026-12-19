package dev.ujhhgtg.wekit.features.items.message_tools

import java.io.StringWriter
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ChatExportCodecTest {
    private val record = ChatExportRecord(Long.MAX_VALUE, 42, "群\"\\", "first,\"quoted\"\r\nsecond\t\u0000😀", 1, 1234, 0)
    private fun encode(format: ChatExportCodec.Format, rows: List<ChatExportRecord>) = StringWriter().also { writer ->
        ChatExportCodec(writer, format).apply { begin(); rows.forEach(::append); end() }
    }.toString()

    @Test fun `json round trips controls non ASCII supplementary Unicode and large IDs`() {
        val rows = Json.parseToJsonElement(encode(ChatExportCodec.Format.JSON, listOf(record, record))).jsonArray
        assertEquals(2, rows.size)
        assertEquals(record.content, rows[0].jsonObject.getValue("content").jsonPrimitive.content)
        assertEquals(record.talker, rows[0].jsonObject.getValue("talker").jsonPrimitive.content)
        assertEquals(Long.MAX_VALUE, rows[0].jsonObject.getValue("msgId").jsonPrimitive.long)
    }
    @Test fun `empty json is a valid empty array`() {
        assertTrue(Json.parseToJsonElement(encode(ChatExportCodec.Format.JSON, emptyList())).jsonArray.isEmpty())
    }
    @Test fun `csv retains embedded CRLF and doubles every quote`() {
        val text = encode(ChatExportCodec.Format.CSV, listOf(record))
        assertTrue(text.startsWith("msgId,msgSvrId,talker,content,type,createTime,isSend\r\n"))
        assertTrue(text.contains("\"first,\"\"quoted\"\"\r\nsecond\t\u0000😀\""))
        assertTrue(text.endsWith("\"1\",\"1234\",\"0\"\r\n"))
    }
    @Test fun `txt preserves multiline original content`() {
        assertTrue(encode(ChatExportCodec.Format.TXT, listOf(record)).contains(record.content))
    }
}
