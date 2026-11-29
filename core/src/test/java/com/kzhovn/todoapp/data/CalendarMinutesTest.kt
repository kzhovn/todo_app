package com.kzhovn.todoapp.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class CalendarMinutesTest {
    private val day = LocalDate.of(2026, 11, 20)
    private fun at(d: LocalDate, hour: Int) = d.atTimeMillis(LocalTime.of(hour, 0))
    private fun event(id: String, cal: String, from: Long, to: Long, title: String = id, busy: Boolean = true, allDay: Boolean = false) =
        CalendarEvent(id, cal, title, from, to, allDay = allDay, busy = busy)

    @Test
    fun `busy time counts per calendar and day, split at midnight, leaving out Free, all-day and maybe events`() {
        val events = listOf(
            event("a", "p", at(day, 9), at(day, 11)),
            event("b", "p", at(day, 23), at(day.plusDays(1), 1)),
            event("c", "w", at(day, 13), at(day, 14)),
            event("free", "p", at(day, 15), at(day, 18), busy = false),
            event("trip", "p", dayStart(day), dayStart(day.plusDays(1)), allDay = true),
            event("maybe", "p", at(day, 19), at(day, 20), title = "Drinks?")
        )
        assertEquals(mapOf("2026-11-20" to mapOf("p" to 180, "w" to 60), "2026-11-21" to mapOf("p" to 60)), busyMinutesByDay(events))
    }

    @Test
    fun `a window adds the kept daily totals before the events reach, and leaves out hidden calendars`() {
        val data = CalendarData(
            listOf(CalendarInfo("p", "Personal"), CalendarInfo("w", "Work")),
            listOf(event("a", "p", at(day, 9), at(day, 11)), event("c", "w", at(day, 13), at(day, 14))),
            from = at(day.minusDays(1), 12),
            dailyMinutes = mapOf("2026-11-10" to mapOf("p" to 30), "2026-11-20" to mapOf("p" to 999))
        )
        val window = calendarMinutes(data, emptySet(), day.minusDays(10), day)
        assertEquals(listOf("Personal" to 150, "Work" to 60), window.map { (cal, m) -> cal.name to m })
        assertEquals(listOf("Personal"), calendarMinutes(data, setOf("w"), day.minusDays(10), day).map { it.first.name })
    }
}
