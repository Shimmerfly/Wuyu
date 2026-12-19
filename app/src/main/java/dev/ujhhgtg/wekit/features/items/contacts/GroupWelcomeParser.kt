package dev.ujhhgtg.wekit.features.items.contacts

/** Extract invitees, never the inviter or the owner of a scanned QR code. */
object GroupWelcomeParser {
    private val quoted = Regex("[“\"「『]([^”\"」』]{1,64})[”\"」』]")
    fun names(content: String?): String? {
        val raw = content?.trim() ?: return null
        if (raw.length !in 1..512 || '<' in raw || '>' in raw) return null
        if (!listOf("加入了群聊", "加入群聊", "加入了该群聊").any(raw::endsWith)) return null
        // Structural verbs inside a quoted nickname are not notification delimiters.
        val structural = raw.toCharArray()
        quoted.findAll(raw).forEach { match -> match.range.forEach { structural[it] = ' ' } }
        val outsideNames = String(structural)
        val invite = outsideNames.indexOf("邀请")
        val via = outsideNames.indexOf("通过")
        val segment = when {
            via >= 0 -> raw.substring(0, via)
            invite >= 0 -> raw.substring(invite + 2)
            else -> raw
        }
        val names = quoted.findAll(segment).map { it.groupValues[1].trim() }.filter(String::isNotBlank).distinct().toList()
        return names.takeIf { it.isNotEmpty() }?.joinToString("、")
    }
}
