package dev.ujhhgtg.wekit.features.items.chat

/** No Android types: one observed event only covers already-bound, delivered messages.
 * The result is a typing-based inference, never a server read receipt. */
class TypingReceiptLedger(private val maximum: Int = 1200) {
    data class Key(val account: String, val peer: String, val id: Long, val createdAt: Long)
    data class Evidence(val key: Key, val observedAt: Long)
    private data class Pending(val key: Key, val boundAt: Long)
    private val pending = LinkedHashMap<Key, Pending>()
    private val read = LinkedHashMap<Key, Evidence>()

    fun bind(key: Key, delivered: Boolean, wallNow: Long, elapsedNow: Long) {
        if (key.account.isBlank() || key.peer.isBlank() || key.peer == key.account ||
            '@' in key.peer || key.peer.startsWith("gh_") || key.id <= 0 || !delivered) return
        if (wallNow - key.createdAt !in 0..MAX_MESSAGE_AGE || key in read) return
        pending.putIfAbsent(key, Pending(key, elapsedNow))
        trim(pending)
    }

    fun observe(account: String, peer: String, wallAt: Long, elapsedAt: Long): Boolean {
        var changed = false
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            val key = entry.key
            if (key.account != account || key.peer != peer) continue
            val age = wallAt - key.createdAt
            // Equal timestamps are ambiguous. Events queued before a bind must never
            // bless a newly bound message, even if the UI thread processes them later.
            if (age in 1..MAX_MESSAGE_AGE && elapsedAt > entry.boundAt) {
                read[key] = Evidence(key, wallAt)
                iterator.remove()
                changed = true
            } else if (age > MAX_MESSAGE_AGE) iterator.remove()
        }
        trim(read)
        return changed
    }

    /** Candidates are freshly read acknowledged outgoing rows, bounded by the captured event time.
     * UI binding order has no bearing on whether an already-sent message preceded the peer event. */
    fun observeCandidates(account: String, peer: String, wallAt: Long, candidates: List<Key>): Int {
        var changed = 0
        candidates.forEach { key ->
            if (key.account != account || key.peer != peer || account.isBlank() || peer.isBlank() ||
                peer == account || '@' in peer || peer.startsWith("gh_") || key.id <= 0 ||
                wallAt - key.createdAt !in 1..MAX_MESSAGE_AGE || key in read) return@forEach
            read[key] = Evidence(key, wallAt)
            pending.remove(key)
            changed++
        }
        trim(read)
        return changed
    }

    fun isInferredRead(key: Key) = key in read
    fun restore(values: List<Evidence>, wallNow: Long) {
        values.forEach { value ->
            val key = value.key
            if (key.account.isNotBlank() && key.peer.isNotBlank() && key.id > 0 &&
                key.peer != key.account && '@' !in key.peer && !key.peer.startsWith("gh_") &&
                value.observedAt > key.createdAt && value.observedAt - key.createdAt <= MAX_MESSAGE_AGE &&
                wallNow - value.observedAt in 0..RETENTION) read.putIfAbsent(key, value)
        }
        trim(read)
    }
    fun snapshot(wallNow: Long): List<Evidence> {
        read.entries.removeAll { wallNow - it.value.observedAt !in 0..RETENTION }
        return read.values.toList()
    }
    fun clearPending() = pending.clear()
    fun clear() { pending.clear(); read.clear() }
    private fun <T> trim(map: LinkedHashMap<Key, T>) {
        while (map.size > maximum) map.remove(map.keys.first())
    }
    companion object {
        const val MAX_MESSAGE_AGE = 30 * 60 * 1000L
        const val RETENTION = 7 * 24 * 60 * 60 * 1000L
    }
}
