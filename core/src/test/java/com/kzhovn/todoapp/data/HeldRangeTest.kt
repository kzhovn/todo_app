package com.kzhovn.todoapp.data

import com.kzhovn.todoapp.repository.ContextStates
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class HeldRangeTest {
    private fun day(d: Int) = dayStart(LocalDate.of(2026, 12, d))
    private fun at(d: Int, hour: Int) = LocalDate.of(2026, 12, d).atTimeMillis(LocalTime.of(hour, 0))
    private val home = TaskContext(id = 1, name = "home", type = ContextType.PLACE, isCurrentlySatisfied = true)
    private val holiday = HeldRange(day(21), dayStart(LocalDate.of(2027, 1, 3)))

    @Test
    fun `a range holds it Off from its first day to the end of its last, a hand switch wins, the latest start wins`() {
        val ctx = home.copy(heldRanges = listOf(holiday))
        assertEquals(listOf(null, false, null), listOf(day(20), day(21), dayStart(LocalDate.of(2027, 1, 3))).map { ctx.heldAt(it) })
        assertEquals(true, ctx.copy(forced = true).heldAt(day(22)))
        val inside = HeldRange(day(24), day(26), on = true)
        assertEquals(listOf(false, true), listOf(day(23), day(25)).map { ctx.copy(heldRanges = listOf(holiday, inside)).heldAt(it) })
        val states = ContextStates(listOf(ctx), emptyList(), emptyList(), day(22))
        assertEquals(false, states.holds(1))
        assertEquals("Off until Jan 2 (scheduled)", states.why(1))
    }

    @Test
    fun `a range reads with times only where set, and the lists show the one running or the next`() {
        assertEquals("Dec 21 – Jan 2", rangeText(holiday))
        assertEquals("Dec 4, ${timeText(at(4, 17))} – Dec 7, ${timeText(at(7, 9))}", rangeText(HeldRange(at(4, 17), at(7, 9))))
        assertEquals("Dec 4, ${timeText(at(4, 13))} – ${timeText(at(4, 17))}", rangeText(HeldRange(at(4, 13), at(4, 17))))
        assertEquals("Dec 4", rangeText(HeldRange(day(4), day(5))))
        val ctx = home.copy(heldRanges = listOf(holiday, HeldRange(day(4), day(5), on = true)))
        assertEquals("On Dec 4", scheduleText(ctx, day(1)))
        assertEquals("Off Dec 21 – Jan 2", scheduleText(ctx, day(10)))
    }
}
