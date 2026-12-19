package dev.ujhhgtg.wekit.features.items.message_tools

import java.time.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ScheduledSlotsTest {
    private val zone = ZoneId.of("UTC")
    private val noon = LocalTime.NOON
    private fun epoch(time: String) = Instant.parse(time).toEpochMilli()

    @Test fun `new daily task excludes elapsed slot even within grace`() {
        val savedAt = epoch("2026-10-17T12:00:20Z")
        val slot = ScheduledSlots.today(savedAt, noon, zone)
        assertEquals(ScheduledSlots.Decision.MISSED, ScheduledSlots.decide(slot, savedAt + 5_000,
            epoch("2026-10-17T11:00:00Z"), "", effectiveAt = savedAt))
    }
    @Test fun `revision excludes elapsed slot on an existing unclaimed task`() {
        val revisedAt = epoch("2026-10-17T12:00:20Z")
        val slot = ScheduledSlots.today(revisedAt, noon, zone)
        assertEquals(ScheduledSlots.Decision.MISSED, ScheduledSlots.decide(slot, revisedAt + 5_000,
            epoch("2026-10-17T11:00:00Z"), "daily:2026-10-16", effectiveAt = revisedAt))
    }
    @Test fun `future slot becomes due after the revision boundary`() {
        val savedAt = epoch("2026-10-17T11:59:20Z")
        val slot = ScheduledSlots.today(savedAt, noon, zone)
        assertEquals(ScheduledSlots.Decision.FUTURE, ScheduledSlots.decide(slot, savedAt,
            savedAt - 60_000, "", effectiveAt = savedAt))
        assertEquals(ScheduledSlots.Decision.DUE, ScheduledSlots.decide(slot, slot.dueAt,
            savedAt - 60_000, "", effectiveAt = savedAt))
    }
    @Test fun `subsequent day is not suppressed by creation boundary`() {
        val savedAt = epoch("2026-10-17T12:00:20Z")
        val slot = ScheduledSlots.today(epoch("2026-10-18T12:00:00Z"), noon, zone)
        assertEquals(ScheduledSlots.Decision.DUE, ScheduledSlots.decide(slot, slot.dueAt,
            savedAt - 60_000, "daily:2026-10-17", effectiveAt = savedAt))
    }
    @Test fun `editing claimed daily slot preserves claim before cutoff decision`() {
        val revisedAt = epoch("2026-10-17T12:00:20Z")
        val slot = ScheduledSlots.today(revisedAt, noon, zone)
        assertEquals(ScheduledSlots.Decision.ALREADY_CLAIMED, ScheduledSlots.decide(slot, revisedAt,
            revisedAt - 60_000, slot.key, effectiveAt = revisedAt))
        // Moving the time later within the same day still keeps the calendar-day claim.
        val later = ScheduledSlots.today(revisedAt, LocalTime.of(13, 0), zone)
        assertEquals(ScheduledSlots.Decision.ALREADY_CLAIMED, ScheduledSlots.decide(later, later.dueAt,
            revisedAt - 60_000, slot.key, effectiveAt = revisedAt))
    }
    @Test fun `restart boundary remains stronger than an old revision`() {
        val slot = ScheduledSlots.once(5_000)
        assertEquals(ScheduledSlots.Decision.MISSED, ScheduledSlots.decide(slot, 5_100, 5_050,
            "", effectiveAt = 1_000))
    }
    @Test fun `missed one time tasks do not replay after restart`() {
        val slot = ScheduledSlots.once(1_000)
        assertEquals(ScheduledSlots.Decision.MISSED, ScheduledSlots.decide(slot, 5_000, 4_000, ""))
    }
    @Test fun `live due task can be claimed exactly once`() {
        val slot = ScheduledSlots.once(5_000)
        assertEquals(ScheduledSlots.Decision.FUTURE, ScheduledSlots.decide(slot, 4_999, 1_000, ""))
        assertEquals(ScheduledSlots.Decision.DUE, ScheduledSlots.decide(slot, 5_000, 1_000, ""))
        assertEquals(ScheduledSlots.Decision.ALREADY_CLAIMED, ScheduledSlots.decide(slot, 5_001, 1_000, slot.key))
    }
    @Test fun `sleep beyond grace is missed instead of catch up`() {
        assertEquals(ScheduledSlots.Decision.MISSED, ScheduledSlots.decide(ScheduledSlots.once(5_000), 65_000, 1_000, ""))
    }
    @Test fun `daily key repeats once per local calendar day across DST overlap`() {
        val zone = ZoneId.of("America/New_York")
        val before = Instant.parse("2026-11-01T05:35:00Z").toEpochMilli()
        val after = Instant.parse("2026-11-01T06:35:00Z").toEpochMilli()
        val first = ScheduledSlots.today(before, LocalTime.of(1, 30), zone)
        val repeated = ScheduledSlots.today(after, LocalTime.of(1, 30), zone)
        assertEquals(first, repeated)
        assertEquals(ScheduledSlots.Decision.ALREADY_CLAIMED, ScheduledSlots.decide(repeated, after, before, first.key))
    }
    @Test fun `daily next day gets new slot and DST gap moves to next valid time`() {
        val zone = ZoneId.of("America/New_York")
        val gap = ScheduledSlots.daily(LocalDate.parse("2026-03-08"), LocalTime.of(2, 30), zone)
        assertEquals(Instant.parse("2026-03-08T07:30:00Z").toEpochMilli(), gap.dueAt)
        assertNotEquals(gap.key, ScheduledSlots.daily(LocalDate.parse("2026-03-09"), LocalTime.of(2, 30), zone).key)
    }
}
