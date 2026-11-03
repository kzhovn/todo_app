package com.kzhovn.todoapp.repository

import com.kzhovn.todoapp.data.ContextTimeWindow
import com.kzhovn.todoapp.data.ContextType
import com.kzhovn.todoapp.data.TaskContext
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
}
