package com.kzhovn.todoapp.repository

import com.kzhovn.todoapp.data.RecurrenceType
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.recurrence.RecurrenceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StaleRepeatsTest {
    private val day = 24L * 60 * 60 * 1000
    private val start = 1_790_000_000_000L
    private val plants = Task(id = 1, title = "Water plants", recurrenceType = RecurrenceType.AFTER_COMPLETION, recurrenceRule = "4", startDate = start)

    @Test
    fun `a repeat goes into Doing's Repeats half an interval past its start, stalest first`() {
        assertEquals(start + 2 * day, RecurrenceEngine.staleAt(plants))
        assertEquals(emptyList<Task>(), splitDoing(listOf(plants), start + day).repeats)
        assertEquals(listOf(plants), splitDoing(listOf(plants), start + 2 * day).repeats)
        val sheets = Task(id = 2, title = "Wash sheets", recurrenceType = RecurrenceType.AFTER_COMPLETION, recurrenceRule = "2w", startDate = start - 10 * day)
        // Sheets went stale (day 7 of 14) three days before the plants did: they lead.
        val doing = splitDoing(listOf(plants, sheets), start + 3 * day)
        assertEquals(listOf("Wash sheets", "Water plants"), doing.repeats.map { it.title })
        assertEquals(emptyList<Task>(), doing.main)
    }

    @Test
    fun `a stale repeat says how long, and turns missed once a whole round has gone by`() {
        assertNull(staleTail(plants, start + day))
        staleTail(plants, start + 3 * day)!!.let { assertEquals(Staleness.STALE to 1, it.level to it.days) }
        staleTail(plants, start + 4 * day)!!.let { assertEquals(Staleness.MISSED to 2, it.level to it.days) }
        assertEquals("stale" to "stale 3 days", com.kzhovn.todoapp.data.Labels.stale(0) to com.kzhovn.todoapp.data.Labels.stale(3))
    }

    @Test
    fun `a repeat with a due date goes by it, and a calendar repeat's interval comes from its rule`() {
        assertNull(RecurrenceEngine.staleAt(plants.copy(dueDate = start + day)))
        val weekly = plants.copy(recurrenceType = RecurrenceType.RRULE, recurrenceRule = "FREQ=WEEKLY")
        assertEquals(start + 7 * day / 2, RecurrenceEngine.staleAt(weekly))
    }

    @Test
    fun `the next time drops the star, and skipping moves to the next time without completing`() {
        assertFalse(RecurrenceEngine.nextInstance(plants.copy(isStarred = true), start)!!.isStarred)
        val skipped = RecurrenceEngine.skip(plants.copy(isStarred = true), start + day)!!
        assertEquals(start + 5 * day to false, skipped.startDate to skipped.isComplete)
        assertEquals(plants.id, skipped.id)
        assertFalse(skipped.isStarred)
        // Skipped before its start: it moves a whole interval on from that start.
        assertEquals(start + 4 * day, RecurrenceEngine.skip(plants, start - day)!!.startDate)
    }

    @Test
    fun `high priority sorts below what's due today, above the rest, and quick add's "!" sets it`() {
        val urgent = Task(id = 10, title = "Due today", isStarred = true, dueDate = start)
        val high = Task(id = 11, title = "Important", isStarred = true, isHighPriority = true)
        val plain = Task(id = 12, title = "Plain", isStarred = true)
        assertEquals(listOf("Due today", "Important", "Plain"), filterDoing(listOf(plain, high, urgent), start).map { it.title })
        val parsed = com.kzhovn.todoapp.quickadd.QuickAddParser.parse("call the bank!")
        assertEquals("call the bank" to true, parsed.title to parsed.isHighPriority)
        assertFalse(com.kzhovn.todoapp.quickadd.QuickAddParser.parse("maybe this!?").isHighPriority) // a maybe never is
    }
}
