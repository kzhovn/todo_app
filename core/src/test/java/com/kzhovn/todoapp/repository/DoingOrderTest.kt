package com.kzhovn.todoapp.repository

import com.kzhovn.todoapp.data.Task
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class DoingOrderTest {
    private fun at(day: Int, hour: Int = 0) = Calendar.getInstance().apply { set(2026, Calendar.SEPTEMBER, day, hour, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    @Test
    fun `overdue and due-today tasks lead, soonest first, and the rest keep their order`() {
        val now = at(25, 10)
        val tasks = listOf(
            Task(id = 1, title = "starred, no date", isStarred = true),
            Task(id = 2, title = "due today", isStarred = true, dueDate = at(25)),
            Task(id = 3, title = "due tomorrow", isStarred = true, dueDate = at(26)),
            Task(id = 4, title = "overdue", isStarred = true, dueDate = at(23)),
            Task(id = 5, title = "starred too", isStarred = true)
        )
        assertEquals(listOf("overdue", "due today", "starred, no date", "due tomorrow", "starred too"), filterDoing(tasks, now).map { it.title })
    }

    @Test
    fun `main has what's due within a day, Coming up the week after, repeats their own, and a star moves anything up`() {
        val now = at(25, 10)
        val repeat = Task(id = 6, title = "recycling", recurrenceType = com.kzhovn.todoapp.data.RecurrenceType.RRULE, recurrenceRule = "FREQ=WEEKLY", dueDate = at(25))
        val tasks = listOf(
            Task(id = 1, title = "rent", dueDate = at(24)),
            Task(id = 2, title = "passport", dueDate = at(26)),
            Task(id = 3, title = "train", dueDate = at(29)),
            Task(id = 4, title = "dentist", dueDate = at(27)),
            Task(id = 5, title = "next month", dueDate = at(30) + 7 * 86_400_000L),
            repeat,
            repeat.copy(id = 7, title = "starred repeat", isStarred = true),
            Task(id = 8, title = "starred later", isStarred = true, dueDate = at(29))
        )
        val doing = splitDoing(tasks, now)
        assertEquals(listOf("rent", "starred repeat", "passport", "starred later"), doing.main.map { it.title })
        assertEquals(listOf("recycling"), doing.repeats.map { it.title })
        assertEquals(listOf("dentist", "train"), doing.comingUp.map { it.title })
        assertEquals(doing.main, filterDoing(tasks, now))
    }
}
