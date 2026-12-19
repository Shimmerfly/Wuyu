package dev.ujhhgtg.wekit.features.items.message_tools

/** Edits only direct msgsource/atuserlist nodes; every other source byte is retained. */
object MentionMetadata {
    private data class Node(val start: Int, val end: Int, val content: String)
    private data class Source(val text: String, val closing: Int, val mentions: List<Node>)

    fun members(source: String?): List<String> = parse(source).mentions.flatMap { names(it.content) }.distinct()

    fun merge(source: String?, members: List<String>): String {
        val parsed = parse(source)
        val combined = (parsed.mentions.flatMap { names(it.content) } + members).distinct()
        PendingMention.validateMembers(combined)
        val node = "<atuserlist><![CDATA[${combined.joinToString(",")}]]></atuserlist>"
        return buildString {
            var from = 0
            parsed.mentions.forEach { append(parsed.text, from, it.start); from = it.end }
            append(parsed.text, from, parsed.closing)
            append(node)
            append(parsed.text, parsed.closing, parsed.text.length)
        }
    }

    data class Arguments(val source: String?, val values: HashMap<String, Any?>)

    /** The host adds map entries to source itself. Move existing @ nodes into that one map entry. */
    fun arguments(source: String?, arguments: Any?, members: List<String>): Arguments {
        require(arguments == null || arguments is Map<*, *>) { "当前发送参数不支持附加提醒" }
        val values = HashMap<String, Any?>()
        (arguments as? Map<*, *>)?.forEach { (key, value) ->
            require(key is String) { "当前发送参数包含未知字段" }
            values[key] = value
        }
        val parsed = parse(source)
        val oldValue = values["atuserlist"]
        require(oldValue == null || oldValue is String) { "原提醒名单格式无效" }
        val combined = (parsed.mentions.flatMap { names(it.content) } + names(oldValue as? String ?: "") + members).distinct()
        PendingMention.validateMembers(combined)
        values["atuserlist"] = "<![CDATA[${combined.joinToString(",")}]]>"
        val cleaned = if (parsed.mentions.isEmpty()) {
            if (source.isNullOrBlank()) source else parsed.text
        } else buildString {
            var from = 0
            parsed.mentions.forEach { append(parsed.text, from, it.start); from = it.end }
            append(parsed.text, from, parsed.text.length)
        }
        return Arguments(cleaned, values)
    }

    private fun names(value: String): List<String> {
        val content = value.trim().let {
            if (it.startsWith("<![CDATA[") && it.endsWith("]]>")) it.substring(9, it.length - 3) else it
        }
        return if (content.isBlank()) emptyList() else content.split(',').map(String::trim).also { PendingMention.validateMembers(it) }
    }

    private fun parse(value: String?): Source {
        val original = value?.takeIf { it.isNotBlank() } ?: "<msgsource></msgsource>"
        val text = if (original.trim().matches(Regex("<msgsource\\s*/>")))
            original.replace(Regex("<msgsource\\s*/>"), "<msgsource></msgsource>") else original
        val stack = mutableListOf<String>()
        val mentions = mutableListOf<Node>()
        var cursor = 0
        var closing = -1
        var mentionStart = -1
        var mentionContent = -1
        var seenRoot = false
        while (cursor < text.length) {
            val start = text.indexOf('<', cursor)
            if (start < 0) {
                require(text.substring(cursor).isBlank()) { "消息来源 XML 尾部无效" }
                break
            }
            if (stack.isEmpty()) require(text.substring(cursor, start).isBlank()) { "消息来源 XML 无效" }
            if (text.startsWith("<![CDATA[", start)) {
                require(stack.isNotEmpty()) { "消息来源 XML 无效" }
                val end = text.indexOf("]]>", start + 9)
                require(end >= 0) { "消息来源 CDATA 未结束" }
                cursor = end + 3
                continue
            }
            if (text.startsWith("<!--", start)) {
                val end = text.indexOf("-->", start + 4)
                require(end >= 0) { "消息来源注释未结束" }
                cursor = end + 3
                continue
            }
            require(!text.startsWith("<!", start) && !text.startsWith("<?", start)) { "消息来源包含不支持的 XML 声明" }
            var end = start + 1
            var quote: Char? = null
            while (end < text.length) {
                val ch = text[end]
                if (quote != null) { if (ch == quote) quote = null }
                else if (ch == '\'' || ch == '"') quote = ch
                else if (ch == '>') break
                end++
            }
            require(end < text.length) { "消息来源 XML 标签未结束" }
            val token = text.substring(start + 1, end).trim()
            val isClose = token.startsWith('/')
            val isEmpty = token.endsWith('/')
            val name = token.removePrefix("/").removeSuffix("/").takeWhile { !it.isWhitespace() }
            require(name.matches(Regex("[A-Za-z_][A-Za-z0-9_.:-]*"))) { "消息来源 XML 标签无效" }
            if (isClose) {
                require(token == "/$name") { "消息来源 XML 结束标签无效" }
                require(stack.lastOrNull() == name) { "消息来源 XML 标签不匹配" }
                if (stack.size == 2 && name == "atuserlist") {
                    mentions += Node(mentionStart, end + 1, text.substring(mentionContent, start))
                }
                if (stack.size == 1) closing = start
                stack.removeAt(stack.lastIndex)
            } else {
                if (stack.isEmpty()) {
                    require(!seenRoot && name == "msgsource" && !isEmpty) { "消息来源必须包含 msgsource 根节点" }
                    seenRoot = true
                }
                if (stack.size == 1 && name == "atuserlist") {
                    if (isEmpty) mentions += Node(start, end + 1, "")
                    else { mentionStart = start; mentionContent = end + 1 }
                }
                if (!isEmpty) stack += name
            }
            cursor = end + 1
        }
        require(stack.isEmpty() && closing >= 0) { "消息来源 XML 未结束" }
        return Source(text, closing, mentions)
    }
}
