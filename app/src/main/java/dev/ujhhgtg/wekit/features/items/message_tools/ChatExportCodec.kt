package dev.ujhhgtg.wekit.features.items.message_tools

import java.io.Writer

data class ChatExportRecord(val msgId: Long, val msgSvrId: Long, val talker: String,
    val content: String, val type: Int, val createTime: Long, val isSend: Int)

/** Streaming encoder: a large conversation never needs a second in-memory copy. */
class ChatExportCodec(private val writer: Writer, val format: Format) {
    enum class Format(val mime: String) { TXT("text/plain"), CSV("text/csv"), JSON("application/json") }
    private var first = true
    fun begin() { when (format) {
        Format.CSV -> writer.write("msgId,msgSvrId,talker,content,type,createTime,isSend\r\n")
        Format.JSON -> writer.write("[\n")
        Format.TXT -> writer.write("Wuyu chat history (message text and metadata; media files are not included)\n")
    } }
    fun append(row: ChatExportRecord) {
        when (format) {
            Format.CSV -> writer.write(listOf(row.msgId.toString(), row.msgSvrId.toString(), row.talker,
                row.content, row.type.toString(), row.createTime.toString(), row.isSend.toString())
                .joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" } + "\r\n")
            Format.TXT -> writer.write("[${row.createTime}] ${row.talker} (${row.isSend}, type=${row.type}, id=${row.msgId})\n${row.content}\n\n")
            Format.JSON -> {
                if (!first) writer.write(",\n")
                writer.write("{\"msgId\":${row.msgId},\"msgSvrId\":${row.msgSvrId},\"talker\":${quote(row.talker)},\"content\":${quote(row.content)},\"type\":${row.type},\"createTime\":${row.createTime},\"isSend\":${row.isSend}}")
            }
        }
        first = false
    }
    fun end() { if (format == Format.JSON) writer.write("\n]\n"); writer.flush() }
    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { ch -> when (ch) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r")
            '\t' -> append("\\t"); '\b' -> append("\\b"); '\u000c' -> append("\\f")
            else -> if (ch.code < 32 || ch.isSurrogate()) append("\\u" + ch.code.toString(16).padStart(4, '0')) else append(ch)
        } }
        append('"')
    }
}
