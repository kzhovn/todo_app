package com.kzhovn.todoapp.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

// The quick date choices offered on every device: snoozing (or a quick start) and a quick due day.

// In 1 or 6 hours, tomorrow at the day rollover (4am by default, not 24 hours from now), or next week's Monday then.
enum class SnoozeChoice(val label: String) {
    HOUR(Labels.SNOOZE_HOUR), SIX_HOURS(Labels.SNOOZE_SIX_HOURS), TOMORROW(Labels.SNOOZE_TOMORROW), NEXT_WEEK(Labels.NEXT_WEEK);

    fun at(now: Long, rolloverHour: Int): Long = when (this) {
        HOUR -> now + 60 * 60 * 1000L
        SIX_HOURS -> now + 6 * 60 * 60 * 1000L
        TOMORROW -> nextRollover(now, rolloverHour)
        NEXT_WEEK -> nextWeek(localDay(now)).atTimeMillis(LocalTime.of(rolloverHour, 0))
    }
}

// Due dates are days: today, tomorrow, next week's Monday (no time).
enum class DueChoice(val label: String) {
    TODAY(Labels.TODAY), TOMORROW(Labels.SNOOZE_TOMORROW), NEXT_WEEK(Labels.NEXT_WEEK);

    fun at(now: Long): Long = localDay(now).let { today ->
        dayStart(when (this) { TODAY -> today; TOMORROW -> today.plusDays(1); NEXT_WEEK -> nextWeek(today) })
    }
}

// "Next week": the coming Monday; from Saturday or Sunday, the Monday after that.
fun nextWeek(today: LocalDate): LocalDate =
    today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).let { if (today.dayOfWeek >= DayOfWeek.SATURDAY) it.plusWeeks(1) else it }

// Under a tile, where it lands: "3:40 PM" later today, else the day ("Wed 25", "Mon 30").
fun tileDate(at: Long, now: Long): String =
    if (hasTime(at) && localDay(at) == localDay(now)) timeText(at) else localDay(at).format(DateTimeFormatter.ofPattern("EEE d", Locale.US))
