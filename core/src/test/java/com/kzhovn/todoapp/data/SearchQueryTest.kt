package com.kzhovn.todoapp.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class SearchQueryTest {
    private val today = LocalDate.of(2026, 11, 25) // a Wednesday
    private val now = today.atTimeMillis(LocalTime.of(10, 0))
    private val personal = Task(id = 1, title = "Personal", type = TaskType.FOLDER)
    private val repairs = Task(id = 2, title = "Home repairs", type = TaskType.FOLDER)
    private val home = TaskContext(id = 9, name = "home", type = ContextType.LABEL)
    private val tasks = listOf(
        personal, repairs,
        Task(id = 10, title = "Renew passport", parentId = 1, isStarred = true, dueDate = dayStart(today.plusDays(2))),
        Task(id = 11, title = "Pay rent", parentId = 1, isHighPriority = true, dueDate = dayStart(today.minusDays(1))),
        Task(id = 12, title = "Fix the fan", parentId = 2, notes = "buy a new fan first"),
        Task(id = 13, title = "Try pottery", parentId = 1, isMaybe = true),
        Task(id = 14, title = "Old chore", parentId = 2, isComplete = true, completedAt = now)
    )
    private val byId = tasks.associateBy { it.id }
    private val contexts = mapOf(12L to setOf(9L))

    private fun search(text: String, active: Set<Long> = setOf(10, 11, 12)): List<String> {
        val q = parseQuery(text, listOf(personal, repairs), listOf(home), now)
        val env = SearchEnv(byId, contexts, { it.dueDate }, now) { active }
        return tasks.filter { !it.type.isContainer && q.matches(it, env) }.map { it.title }
    }

    @Test
    fun `quick add's marks filter, words search titles and notes, done tasks only when asked`() {
        assertEquals(listOf("Renew passport"), search("*"))
        assertEquals(listOf("Pay rent"), search("!"))
        assertEquals(listOf("Try pottery"), search("?"))
        assertEquals(listOf("Renew passport", "Pay rent", "Fix the fan"), search("-?"))
        assertEquals(listOf("Fix the fan"), search("new fan"))
        assertEquals(listOf("Old chore"), search("done"))
        assertEquals(listOf("Renew passport", "Pay rent", "Fix the fan"), search("active"))
    }

    @Test
    fun `due dates, folders and contexts`() {
        assertEquals(listOf("Pay rent"), search("-d overdue"))
        assertEquals(listOf("Renew passport"), search("-d fri"))
        assertEquals(listOf("Renew passport", "Pay rent"), search("-d <fri"))
        assertEquals(listOf("Renew passport", "Pay rent"), search("-d week"))
        assertEquals(listOf("Fix the fan", "Try pottery"), search("-d none"))
        assertEquals(listOf("Fix the fan"), search("homerepairs:"))
        assertEquals(listOf("Renew passport", "Pay rent", "Try pottery"), search("-@home"))
    }

    @Test
    fun `OR, AND, brackets and not`() {
        assertEquals(listOf("Renew passport", "Pay rent"), search("* OR !"))
        assertEquals(listOf("Pay rent"), search("(* OR !) AND -d overdue"))
        assertEquals(listOf("Renew passport", "Pay rent", "Try pottery"), search("personal: -(-d none) OR ?"))
        assertEquals(listOf("Fix the fan", "Try pottery"), search("-(* OR !)"))
        // A stray bracket doesn't end the search.
        assertEquals(listOf("Renew passport"), search(") *"))
    }

    @Test
    fun `chips type their words and read them back`() {
        assertEquals("passport *", toggleChip("passport", "*", not = false))
        assertEquals("passport", toggleChip("passport *", "*", not = false))
        assertEquals("passport -?", toggleChip("passport ?", "?", not = true))
        assertEquals(ChipState.NOT, chipState("passport -?", "?"))
        assertEquals("* -d week", setDueFilter("* -d today", "week"))
        assertEquals("week", dueFilter("* -d week"))
        assertEquals("* homerepairs:", setFolderFilter("* personal:", repairs, listOf(personal, repairs)))
        assertEquals(repairs, folderFilter("homerepairs: *", listOf(personal, repairs)))
    }
}
