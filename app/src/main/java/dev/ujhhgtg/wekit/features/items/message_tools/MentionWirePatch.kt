package dev.ujhhgtg.wekit.features.items.message_tools

import java.io.ByteArrayOutputStream

/** Lossless protobuf field editing: preserve every unknown field and untouched original byte. */
object MentionWirePatch {
    private data class Field(val number: Int, val type: Int, val start: Int, val value: Int, val end: Int)

    fun patch(request: ByteArray, sourceField: Int, replacements: Map<Int, String>): ByteArray {
        require(request.size <= 1_048_576 && sourceField in setOf(6, 12))
        if (replacements.isEmpty()) return request
        val outer = fields(request)
        val items = outer.filter { it.number == 2 }
        require(items.all { it.type == 2 } && items.size <= 100)
        require(replacements.keys.all { it in items.indices })
        val output = ByteArrayOutputStream(request.size)
        var index = 0
        outer.forEach { field ->
            val replacement = if (field.number == 2) replacements[index++] else null
            if (replacement == null) output.write(request, field.start, field.end - field.start)
            else {
                val nested = request.copyOfRange(field.value, field.end)
                val patched = replaceString(nested, sourceField, replacement.toByteArray(Charsets.UTF_8))
                output.write(request, field.start, tagEnd(request, field.start) - field.start)
                writeVarint(output, patched.size.toLong())
                output.write(patched)
            }
        }
        require(output.size() <= 1_048_576) { "提醒请求超过处理上限" }
        return output.toByteArray()
    }

    private fun replaceString(input: ByteArray, number: Int, value: ByteArray): ByteArray {
        require(value.size <= 128 * 1024)
        val fields = fields(input)
        val existing = fields.filter { it.number == number }
        require(existing.size <= 1 && existing.all { it.type == 2 }) { "提醒来源字段重复或类型错误" }
        val output = ByteArrayOutputStream(input.size + value.size)
        fields.forEach { field ->
            if (field.number == number) {
                output.write(input, field.start, tagEnd(input, field.start) - field.start)
                writeVarint(output, value.size.toLong()); output.write(value)
            } else output.write(input, field.start, field.end - field.start)
        }
        if (existing.isEmpty()) {
            writeVarint(output, ((number shl 3) or 2).toLong())
            writeVarint(output, value.size.toLong()); output.write(value)
        }
        return output.toByteArray()
    }

    private fun tagEnd(bytes: ByteArray, offset: Int) = readVarint(bytes, offset).second

    private fun readVarint(bytes: ByteArray, offset: Int): Pair<Long, Int> {
        var position = offset
        var value = 0L
        for (i in 0..9) {
            require(position < bytes.size) { "protobuf varint 截断" }
            val byte = bytes[position++].toInt() and 255
            require(i < 9 || byte <= 1) { "protobuf varint 溢出" }
            value = value or ((byte and 127).toLong() shl (i * 7))
            if (byte and 128 == 0) return value to position
        }
        error("protobuf varint 过长")
    }

    private fun fields(bytes: ByteArray): List<Field> {
        val fields = ArrayList<Field>()
        var position = 0
        while (position < bytes.size) {
            require(fields.size < 8192) { "protobuf 字段过多" }
            val start = position
            val (tag, afterTag) = readVarint(bytes, position)
            require(tag in 8..0xffffffffL)
            val number = (tag ushr 3).toInt()
            val type = (tag and 7).toInt()
            position = afterTag
            var value = position
            val end = when (type) {
                0 -> readVarint(bytes, position).second.toLong()
                1 -> position.toLong() + 8
                2 -> {
                    val (size, afterSize) = readVarint(bytes, position)
                    require(size >= 0 && size <= bytes.size)
                    value = afterSize
                    afterSize.toLong() + size
                }
                5 -> position.toLong() + 4
                else -> error("不支持的 protobuf wire type $type")
            }
            require(end <= bytes.size) { "protobuf 字段截断" }
            position = end.toInt()
            fields += Field(number, type, start, value, position)
        }
        return fields
    }

    private fun writeVarint(output: ByteArrayOutputStream, input: Long) {
        var value = input
        while (value >= 128) { output.write(((value and 127) or 128).toInt()); value = value ushr 7 }
        output.write(value.toInt())
    }
}
