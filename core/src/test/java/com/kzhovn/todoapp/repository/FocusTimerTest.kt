package com.kzhovn.todoapp.repository

import com.kzhovn.todoapp.data.CurrentTask
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.data.buildOutlinerTree
import com.kzhovn.todoapp.quickadd.planQuickAdd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusTimerTest {
    private val task = Task(id = 1, title = "Write")
    private fun read(text: String) = readFocusTimer(text) { planQuickAdd(it, emptyList(), emptyList(), 0, 4) }

    @Test
    fun `a timer is typed with or without a name`() {
        assertEquals(Labels.BREAK to 5, read("5m"))
        assertEquals("Stretch" to 10, read("Stretch 10m"))
        assertEquals("Stretch" to 10, read("Stretch ~10m"))
        assertEquals(Labels.BREAK to 80, read("1h 20m"))
        assertNull(read("Stretch"))
    }

    @Test
    fun `focusing on a timer runs it, asks what's next when it's out, and throws it away after`() {
        var all = planFocusTimer(listOf(task), "Break", 5, now = 0).applyTo(listOf(task))
        val timer = all.single { it.type == TaskType.TIMER }
        assertEquals(timer.id, CurrentTask.focusSession(all)?.id)
        assertEquals(5 * 60_000L, timer.timerEndsAt)
        assertTrue(buildOutlinerTree(all).none { it.task.id == timer.id })

        assertFalse(CurrentTask.sessionOver(timer, now = 4 * 60_000L))
        assertTrue(CurrentTask.sessionOver(timer, now = 5 * 60_000L))
        assertTrue(planPurgeExpired(all, now = 6 * 60_000L).deletes.isEmpty()) // still asking

        all = TaskChanges(updates = CurrentTask.focus(all, task.id, now = 6 * 60_000L)).applyTo(all)
        assertEquals(setOf(timer.id), planPurgeExpired(all, now = 6 * 60_000L).deletes)
    }
}
