package com.kzhovn.todoapp.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class DueDatesTest {
    private fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0) =
        Calendar.getInstance().apply { set(year, month, day, hour, minute, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    private val now = at(2026, Calendar.SEPTEMBER, 25, 10) // a Friday

    @Test
    fun `status is today until the day ends, then overdue, and a time makes it overdue at that time`() {
        assertEquals(DueStatus.TODAY, dueStatus(at(2026, Calendar.SEPTEMBER, 25), now))
        assertEquals(DueStatus.TODAY, dueStatus(at(2026, Calendar.SEPTEMBER, 25, 15), now))
        assertEquals(DueStatus.OVERDUE, dueStatus(at(2026, Calendar.SEPTEMBER, 25, 9), now))
        assertEquals(DueStatus.OVERDUE, dueStatus(at(2026, Calendar.SEPTEMBER, 24), now))
        assertEquals(DueStatus.LATER, dueStatus(at(2026, Calendar.SEPTEMBER, 26), now))
    }

    @Test
    fun `due text reads naturally`() {
        assertEquals("due today", dueText(at(2026, Calendar.SEPTEMBER, 25), now))
        assertEquals("due 3:00 PM", dueText(at(2026, Calendar.SEPTEMBER, 25, 15), now))
        assertEquals("due tomorrow", dueText(at(2026, Calendar.SEPTEMBER, 26), now))
        assertEquals("due yesterday", dueText(at(2026, Calendar.SEPTEMBER, 24), now))
        assertEquals("due Wed", dueText(at(2026, Calendar.SEPTEMBER, 30), now))
        assertEquals("due Oct 3", dueText(at(2026, Calendar.OCTOBER, 3), now))
        assertEquals("due Sep 20", dueText(at(2026, Calendar.SEPTEMBER, 20), now))
    }

    @Test
    fun `a link stands in for a date the editor's chips don't have`() {
        val dentist = Task(id = 1, title = "Dentist")
        assertEquals("After Dentist", startLinkText(listOf(dentist, Task(id = 2, title = "Old", isComplete = true))))
        assertEquals("After Dentist +1", startLinkText(listOf(dentist, Task(id = 3, title = "Call"))))
        assertEquals(null, startLinkText(emptyList()))
        assertEquals("Before Trip · Oct 3", dueLinkText(ShownDue(at(2026, Calendar.OCTOBER, 3), Task(id = 4, title = "Trip"))))
        assertEquals(null, dueLinkText(ShownDue(at(2026, Calendar.OCTOBER, 3))))
    }

    @Test
    fun `due's link is the open task waiting on it, as if it had no date of its own`() {
        val gift = Task(id = 1, title = "Gift", dueDate = at(2026, Calendar.OCTOBER, 9))
        val party = Task(id = 2, title = "Party", dueDate = at(2026, Calendar.OCTOBER, 5))
        val edges = listOf(TaskDependency(party.id, gift.id))
        assertEquals(party, dueLinkOf(gift, listOf(gift, party), edges)?.forTask)
        assertEquals(null, dueLinkOf(gift, listOf(gift, party.copy(isComplete = true)), edges))
        assertEquals(null, dueLinkOf(gift, listOf(gift, party), emptyList()))
    }

    @Test
    fun `days compare by calendar day, across a year boundary`() {
        val newYearsEve = at(2025, Calendar.DECEMBER, 31, 23)
        assertEquals("due tomorrow", dueText(at(2026, Calendar.JANUARY, 1), newYearsEve))
    }
}
