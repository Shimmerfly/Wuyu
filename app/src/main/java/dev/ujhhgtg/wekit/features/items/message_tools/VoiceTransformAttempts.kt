package dev.ujhhgtg.wekit.features.items.message_tools

/** Bounds attempts per account/message without treating submission as transcription success. */
class VoiceTransformAttempts(private val capacity: Int = 512) {
    init { require(capacity > 0) }
    private data class Key(val account: String, val message: Long)
    private data class State(val started: Long, val next: Long, val attempts: Int, val complete: Boolean)
    private val states = LinkedHashMap<Key, State>()

    @Synchronized fun acquire(account: String, message: Long, now: Long): Boolean {
        if (account.isBlank() || message <= 0) return false
        states.entries.removeAll { now - it.value.started >= 600_000L }
        val key = Key(account, message)
        val previous = states[key]
        if (previous != null && (previous.complete || previous.attempts >= 3 || now < previous.next)) return false
        if (previous == null && states.size >= capacity) return false
        states[key] = State(previous?.started ?: now, now + 30_000L, (previous?.attempts ?: 0) + 1, false)
        return true
    }

    @Synchronized fun complete(account: String, message: Long, now: Long) {
        if (account.isBlank() || message <= 0) return
        val key = Key(account, message)
        if (key in states || states.size < capacity) states[key] = State(now, Long.MAX_VALUE, 0, true)
    }

    @Synchronized fun clear() = states.clear()
}
