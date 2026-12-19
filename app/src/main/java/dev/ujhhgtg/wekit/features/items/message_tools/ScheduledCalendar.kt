package dev.ujhhgtg.wekit.features.items.message_tools

import java.time.*

/** One occurrence per local date/time; DST overlaps do not create a second execution. */
object ScheduledCalendar {
    enum class Repeat { ONCE, DAILY, WEEKLY, MONTHLY }
    fun times(text: String): List<String> {
        val values = text.split(Regex("[,，;；\\s]+")).filter { it.isNotBlank() }
        require(values.isNotEmpty() && values.size <= 48) { "填写1至48个时间，使用HH:mm，逗号分隔" }
        return values.map { value ->
            require(value.matches(Regex("\\d{2}:\\d{2}"))) { "时间格式为HH:mm" }
            LocalTime.parse(value).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        }.distinct().sorted()
    }
    fun days(text: String, max: Int): Set<Int> {
        val values = text.split(Regex("[,，;；\\s]+")).filter { it.isNotBlank() }.map(String::toInt).toSet()
        require(values.isNotEmpty() && values.all { it in 1..max }) { "日期须在1至${max}之间" }
        return values
    }
    fun slots(date: LocalDate, times: List<String>, zone: ZoneId): List<ScheduledSlots.Slot> =
        times.map { LocalTime.parse(it) }.distinct().sorted().map { time ->
            ScheduledSlots.Slot("calendar:$date:$time", date.atTime(time).atZone(zone).toInstant().toEpochMilli())
        }.distinctBy { it.dueAt } // Spring-forward gaps may map two wall times to one instant.
    fun current(now: Long, repeat: Repeat, times: List<String>, zone: ZoneId, onceDate: LocalDate,
                weekdays: Set<Int>, monthDays: Set<Int>): ScheduledSlots.Slot? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val date = if (repeat == Repeat.ONCE) onceDate else today
        if (repeat == Repeat.WEEKLY && date.dayOfWeek.value !in weekdays) return null
        if (repeat == Repeat.MONTHLY && date.dayOfMonth !in monthDays) return null
        val candidates = slots(date, times, zone).sortedBy { it.dueAt }
        return candidates.lastOrNull { it.dueAt <= now } ?: candidates.firstOrNull()
    }
}
