package dev.ujhhgtg.wekit.features.items.message_tools

import java.time.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import dev.ujhhgtg.wekit.features.items.chat.ScheduledMessage
import kotlinx.serialization.json.Json

class ScheduledCalendarTest {
    private val utc = ZoneId.of("UTC")
    private fun epoch(s: String) = Instant.parse(s).toEpochMilli()
    @Test fun parsesSortsAndDeduplicatesMultipleTimes() {
        assertEquals(listOf("09:00","12:30","21:00"), ScheduledCalendar.times("21:00，09:00 12:30;09:00"))
        for (bad in listOf("", "9:00", "24:00", "12:61")) assertThrows(Exception::class.java) { ScheduledCalendar.times(bad) }
    }
    @Test fun validatesWeekdaysAndMonthDays() {
        assertEquals(setOf(1,7), ScheduledCalendar.days("1,7",7))
        assertEquals(setOf(1,15,31), ScheduledCalendar.days("1 15 31",31))
        for (bad in listOf("0", "32", "")) assertThrows(Exception::class.java) { ScheduledCalendar.days(bad,31) }
    }
    @Test fun weeklyUsesIsoMondayToSunday() {
        for (day in 1..7) {
            val date=LocalDate.parse("2026-12-07").plusDays((day-1).toLong())
            val now=date.atTime(9,0).atZone(utc).toInstant().toEpochMilli()
            assertNotNull(ScheduledCalendar.current(now,ScheduledCalendar.Repeat.WEEKLY,listOf("09:00"),utc,date,setOf(day),setOf(1)))
            assertNull(ScheduledCalendar.current(now,ScheduledCalendar.Repeat.WEEKLY,listOf("09:00"),utc,date,setOf(if(day==7) 1 else day+1),setOf(1)))
        }
    }
    @Test fun monthlySkipsNonexistentDaysAndHandlesLeapYears() {
        for (date in listOf("2027-02-28", "2028-02-29", "2026-04-30")) {
            val d=LocalDate.parse(date);val now=d.atTime(9,0).atZone(utc).toInstant().toEpochMilli()
            assertNull(ScheduledCalendar.current(now,ScheduledCalendar.Repeat.MONTHLY,listOf("09:00"),utc,d,setOf(1),setOf(31)))
            assertNotNull(ScheduledCalendar.current(now,ScheduledCalendar.Repeat.MONTHLY,listOf("09:00"),utc,d,setOf(1),setOf(d.dayOfMonth)))
        }
    }
    @Test fun eachTimeHasIndependentClaimAndRestartNeverCatchesUp() {
        val date=LocalDate.parse("2026-12-09");val slots=ScheduledCalendar.slots(date,listOf("09:00","12:30","21:00"),utc)
        assertEquals(3,slots.map { it.key }.toSet().size)
        assertEquals(ScheduledSlots.Decision.DUE,ScheduledSlots.decide(slots[1],slots[1].dueAt+1000,slots[0].dueAt-1000,slots[0].key))
        assertEquals(ScheduledSlots.Decision.ALREADY_CLAIMED,ScheduledSlots.decide(slots[1],slots[1].dueAt+2000,slots[0].dueAt-1000,slots[1].key))
        assertEquals(ScheduledSlots.Decision.MISSED,ScheduledSlots.decide(slots[1],slots[1].dueAt+2000,slots[1].dueAt+1000,""))
    }
    @Test fun latestOccurrenceDoesNotExecuteEarlierMissedTime() {
        val date=LocalDate.parse("2026-12-09")
        val slot=ScheduledCalendar.current(epoch("2026-12-09T12:30:10Z"),ScheduledCalendar.Repeat.DAILY,listOf("09:00","12:30","21:00"),utc,date,setOf(1),setOf(1))!!
        assertEquals(epoch("2026-12-09T12:30:00Z"),slot.dueAt)
    }
    @Test fun dstOverlapRunsOnceAndGapDuplicatesCoalesce() {
        val zone=ZoneId.of("America/New_York")
        val gap=ScheduledCalendar.slots(LocalDate.parse("2026-03-08"),listOf("02:30","03:30"),zone)
        assertEquals(1,gap.size)
        val date=LocalDate.parse("2026-11-01")
        val first=ScheduledCalendar.current(epoch("2026-11-01T05:30:00Z"),ScheduledCalendar.Repeat.DAILY,listOf("01:30"),zone,date,setOf(7),setOf(1))
        val second=ScheduledCalendar.current(epoch("2026-11-01T06:30:00Z"),ScheduledCalendar.Repeat.DAILY,listOf("01:30"),zone,date,setOf(7),setOf(1))
        assertEquals(first,second)
    }
    @Test fun oldSerializedDailyTaskRetainsClaimsAndAccount() {
        val task=Json.decodeFromString<ScheduledMessage.Task>("""{"account":"account-a","talker":"friend-a","dueAt":1000,"daily":true,"dailyTime":"09:00","claimedSlot":"daily:2026-12-08"}""")
        assertEquals("account-a",task.account);assertTrue(task.daily);assertTrue(task.executionTimes.isEmpty())
        assertEquals("daily:2026-12-08",task.claimedSlot)
    }
}
