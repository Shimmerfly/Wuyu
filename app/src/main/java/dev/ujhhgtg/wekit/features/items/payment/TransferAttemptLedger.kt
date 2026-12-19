package dev.ujhhgtg.wekit.features.items.payment

/** Persisted attempt reservation, including requests with unknown outcomes. Never auto-replay money operations. */
object TransferAttemptLedger {
    private const val RETAIN_MILLIS = 172_800_000L
    private val digestPattern = Regex("[0-9a-f]{64}")

    fun reserve(entries: Set<String>, digest: String, now: Long, capacity: Int = 4096): Set<String>? {
        require(digestPattern.matches(digest) && capacity > 0 && now >= 0)
        val retained = entries.filter { entry ->
            val time = entry.substringBefore(':').toLongOrNull()
            time != null && time >= 0 && digestPattern.matches(entry.substringAfter(':')) &&
                (time > now || now - time < RETAIN_MILLIS)
        }.toMutableSet()
        if (retained.size >= capacity || retained.any { it.substringAfter(':') == digest }) return null
        retained += "$now:$digest"
        return retained
    }
}
