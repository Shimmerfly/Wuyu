package dev.ujhhgtg.wekit.features.items.message_tools

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A calendar day is one daily slot, including DST overlap days. */
object ScheduledSlots {
    data class Slot(val key: String, val dueAt: Long)
    enum class Decision { FUTURE, DUE, MISSED, ALREADY_CLAIMED }
    fun once(epochMillis: Long) = Slot("once:$epochMillis", epochMillis)
    fun daily(date: LocalDate, time: LocalTime, zone: ZoneId): Slot =
        Slot("daily:$date", date.atTime(time).atZone(zone).toInstant().toEpochMilli())
    fun today(now: Long, time: LocalTime, zone: ZoneId): Slot =
        daily(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), time, zone)

    fun decide(slot: Slot, now: Long, armedAt: Long, claimedKey: String, graceMillis: Long = 60_000,
        effectiveAt: Long = 0): Decision = when {
        slot.key == claimedKey -> Decision.ALREADY_CLAIMED
        slot.dueAt > now -> Decision.FUTURE
        // No catch-up for slots before activation or this task's creation/latest revision.
        slot.dueAt < maxOf(armedAt, effectiveAt) || now - slot.dueAt >= graceMillis -> Decision.MISSED
        else -> Decision.DUE
    }
}
