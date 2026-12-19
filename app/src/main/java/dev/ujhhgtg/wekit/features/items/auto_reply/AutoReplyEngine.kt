package dev.ujhhgtg.wekit.features.items.auto_reply

enum class ReplyMatchMode { EXACT, CONTAINS }
enum class ReplyScope { PRIVATE, GROUP, BOTH }
enum class ReplyTrigger { INCOMING, OUTGOING_MENTION }

data class AutoReplyRule(
    val id: String,
    val keyword: String,
    val reply: String,
    val mode: ReplyMatchMode = ReplyMatchMode.EXACT,
    val scope: ReplyScope = ReplyScope.PRIVATE,
    val conversations: Set<String> = emptySet(),
    val cooldownSeconds: Int = 60,
    val enabled: Boolean = true,
    val additionalKeywords: List<String> = emptyList(),
    val mentionAll: Boolean = false,
    val allowedSenders: Set<String> = emptySet(),
    val trigger: ReplyTrigger = ReplyTrigger.INCOMING,
) {
    val keywords: List<String> get() = listOf(keyword) + additionalKeywords

    init {
        require(!mentionAll || (scope == ReplyScope.GROUP && conversations.isNotEmpty() && conversations.all { it.endsWith("@chatroom") })) {
            "关键词提醒全体必须限定普通群聊"
        }
        require(allowedSenders.size <= 1000 && allowedSenders.all { it.isNotBlank() })
        require(id.isNotBlank()) { "规则 ID 为空" }
        require(keyword.isNotBlank() && keyword.length <= 256) { "关键词须为 1–256 字" }
        require(additionalKeywords.size <= 19 && additionalKeywords.all { it.isNotBlank() && it.length <= 256 }) {
            "每条规则最多 20 个关键词，每个须为 1–256 字"
        }
        require(trigger != ReplyTrigger.OUTGOING_MENTION || mentionAll) { "自己发送模式须开启全体提醒" }
        require((trigger == ReplyTrigger.OUTGOING_MENTION || reply.isNotBlank()) && reply.length <= 4000) { "回复须为 1–4000 字" }
        require(cooldownSeconds in 1..3600) { "冷却须为 1–3600 秒" }
        require(conversations.all { it.isNotBlank() }) { "会话 ID 为空" }
    }

    fun matchesOutgoing(conversation: String, text: String): Boolean = enabled &&
        trigger == ReplyTrigger.OUTGOING_MENTION && mentionAll && conversation in conversations &&
        keywords.any { if (mode == ReplyMatchMode.EXACT) text == it else text.contains(it) }
}

data class AutoReplyMessage(
    val conversationId: String,
    val serverId: Long,
    val createdAtMillis: Long,
    val text: String,
    val isGroup: Boolean = false,
    val isSelf: Boolean = false,
    val isOfficial: Boolean = false,
    val isSystem: Boolean = false,
    val senderId: String = "",
)

data class AutoReplyDecision(val ruleId: String, val conversationId: String, val text: String, val mentionAll: Boolean = false)

/** Pure eligibility, first-match selection, deduplication and monotonic cooldown state. */
class AutoReplyEngine(private val enabledAtMillis: Long, private val capacity: Int = 4096) {
    private data class MessageKey(val conversation: String, val serverId: Long)
    private data class CooldownKey(val conversation: String, val ruleId: String)
    private val seen = LinkedHashMap<MessageKey, Long>()
    private val cooldowns = HashMap<CooldownKey, Long>()

    init { require(capacity > 0) }

    /** Selection reserves an attempt before sending; failed submissions are never auto-replayed. */
    @Synchronized
    fun select(
        message: AutoReplyMessage,
        rules: List<AutoReplyRule>,
        wallTimeMillis: Long,
        elapsedMillis: Long,
    ): AutoReplyDecision? {
        if (message.isSelf || message.isOfficial || message.isSystem || message.serverId == 0L ||
            message.conversationId.isBlank() || message.text.isBlank() ||
            message.createdAtMillis < enabledAtMillis ||
            wallTimeMillis - message.createdAtMillis > 120_000L ||
            message.createdAtMillis - wallTimeMillis > 30_000L
        ) return null

        // Keep IDs longer than the entire accepted message-age window. At capacity we stop
        // accepting new IDs instead of evicting a recent ID and replying twice to a replay.
        seen.entries.removeAll { elapsedMillis - it.value >= 180_000L }
        val key = MessageKey(message.conversationId, message.serverId)
        if (key in seen || seen.size >= capacity) return null
        seen[key] = elapsedMillis

        val rule = rules.firstOrNull { rule ->
            rule.enabled && rule.trigger == ReplyTrigger.INCOMING &&
                (rule.allowedSenders.isEmpty() || message.senderId in rule.allowedSenders) &&
                (rule.scope == ReplyScope.BOTH ||
                    rule.scope == if (message.isGroup) ReplyScope.GROUP else ReplyScope.PRIVATE) &&
                (rule.conversations.isEmpty() || message.conversationId in rule.conversations) &&
                rule.keywords.any { keyword -> when (rule.mode) {
                    ReplyMatchMode.EXACT -> message.text == keyword
                    ReplyMatchMode.CONTAINS -> message.text.contains(keyword)
                }
                }
        } ?: return null
        cooldowns.entries.removeAll { it.value <= elapsedMillis }
        val cooldownKey = CooldownKey(message.conversationId, rule.id)
        if (cooldownKey in cooldowns || cooldowns.size >= capacity) return null
        cooldowns[cooldownKey] = elapsedMillis + rule.cooldownSeconds * 1000L
        return AutoReplyDecision(rule.id, message.conversationId, rule.reply, rule.mentionAll)
    }
}
