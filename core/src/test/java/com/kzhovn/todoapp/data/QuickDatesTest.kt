package com.kzhovn.todoapp.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class QuickDatesTest {
    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTimeMillis(LocalTime.of(hour, minute))

    @Test
    fun `next week is the coming Monday, or the one after from a weekend`() {
        val wednesday = LocalDate.of(2026, 11, 25)
        assertEquals(LocalDate.of(2026, 11, 30), nextWeek(wednesday))
        assertEquals(LocalDate.of(2026, 11, 30), nextWeek(LocalDate.of(2026, 11, 23))) // a Monday: the next one
        assertEquals(LocalDate.of(2026, 12, 7), nextWeek(LocalDate.of(2026, 11, 28)))
        assertEquals(LocalDate.of(2026, 12, 7), nextWeek(LocalDate.of(2026, 11, 29)))
    }

    @Test
    fun `snoozing to next week lands at the rollover hour, a due date on the day`() {
        val now = at(LocalDate.of(2026, 11, 25), 14, 40)
        val monday = LocalDate.of(2026, 11, 30)
        assertEquals(at(monday, 4), SnoozeChoice.NEXT_WEEK.at(now, rolloverHour = 4))
        assertEquals(dayStart(monday), DueChoice.NEXT_WEEK.at(now))
        assertEquals(dayStart(LocalDate.of(2026, 11, 26)), DueChoice.TOMORROW.at(now))
        assertEquals("Mon 30" to "Wed 25", tileDate(DueChoice.NEXT_WEEK.at(now), now) to tileDate(DueChoice.TODAY.at(now), now))
        assertEquals(timeText(now + 3_600_000), tileDate(SnoozeChoice.HOUR.at(now, 4), now))
    }
}
