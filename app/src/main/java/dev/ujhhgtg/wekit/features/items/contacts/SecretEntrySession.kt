package dev.ujhhgtg.wekit.features.items.contacts

class SecretEntrySession {
    private var account = ""
    private var deadline = 0L
    private var lastAccepted = 0L
    fun reveal(enabled: Boolean, current: String, talker: String, sent: Boolean, type: Int,
               content: String, createdAt: Long, startedAt: Long, now: Long): Boolean {
        if (!enabled || current.isBlank() || talker != current || !sent || type != 1 ||
            content != "无语0417" || createdAt < startedAt || createdAt <= lastAccepted ||
            createdAt > now + 5_000 || now - createdAt > 60_000) return false
        account = current; deadline = now + 10 * 60_000L; lastAccepted = createdAt
        return true
    }
    fun visible(enabled: Boolean, current: String, now: Long): Boolean = !enabled ||
        (current.isNotBlank() && account == current && now < deadline && deadline - now <= 10 * 60_000L)
    fun close() { account = ""; deadline = 0L }
}
