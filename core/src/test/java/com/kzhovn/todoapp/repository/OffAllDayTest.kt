package com.kzhovn.todoapp.repository

import com.kzhovn.todoapp.data.ContextTimeWindow
import com.kzhovn.todoapp.data.ContextType
import com.kzhovn.todoapp.data.TaskContext
import com.kzhovn.todoapp.data.HeldRange
import com.kzhovn.todoapp.data.dayStart
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class OffAllDayTest {
    private val nights = TaskContext(id = 1, name = "nights", type = ContextType.TIME)
    private val home = TaskContext(id = 2, name = "home", type = ContextType.PLACE)
    // Friday 22:00 to Saturday 06:00 only.
    private val window = ContextTimeWindow(contextId = 1, windowStartMinute = 22 * 60, windowEndMinute = 6 * 60, daysMask = 1 shl 5)

    @Test fun `a window spanning midnight touches the next day too, and only time contexts are ever off`() {
        val contexts = mapOf(1L to nights, 2L to home)
        val windows = mapOf(1L to listOf(window))
        fun off(day: Int, ids: Set<Long> = setOf(1L)) = offAllDay(ids, contexts, windows, LocalDate.of(2026, 11, day))
        assertEquals(listOf(true, false, false, true), listOf(5, 6, 7, 8).map { off(it) }) // Thu, Fri, Sat, Sun
        assertEquals(false, off(5, setOf(2L)))
        assertEquals(true, offAllDay(setOf(1L), mapOf(1L to nights), emptyMap(), LocalDate.of(2026, 11, 6)))
        assertEquals(false, offAllDay(setOf(1L), mapOf(1L to nights.copy(forced = true)), emptyMap(), LocalDate.of(2026, 11, 6)))
    }

    @Test fun `a context switched Off by hand, or held Off by a range covering the day, is off all day`() {
        fun off(ctx: TaskContext, day: Int) = offAllDay(setOf(ctx.id), mapOf(ctx.id to ctx), emptyMap(), LocalDate.of(2026, 12, day))
        assertEquals(true, off(home.copy(forced = false), 1))
        val trip = HeldRange(dayStart(LocalDate.of(2026, 12, 4)), dayStart(LocalDate.of(2026, 12, 7)))
        assertEquals(listOf(false, true, true, true, false), (3..7).map { off(home.copy(heldRanges = listOf(trip)), it) })
        // Part of a day (from 5 PM) isn't all of it; switched On by hand, the range doesn't count.
        assertEquals(false, off(home.copy(heldRanges = listOf(trip.copy(from = trip.from + 17 * 3_600_000L))), 4))
        assertEquals(false, off(home.copy(heldRanges = listOf(trip), forced = true), 5))
    }
}
