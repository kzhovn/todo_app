package com.kzhovn.todoapp.repository

import com.kzhovn.todoapp.data.DAY_MS
import com.kzhovn.todoapp.data.DueDates
import com.kzhovn.todoapp.data.DueStatus
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.dueStatus
import com.kzhovn.todoapp.recurrence.RecurrenceEngine

private const val DOING_DUE_SOON_MILLIS = DAY_MS
private const val COMING_UP_MILLIS = 7 * DAY_MS

// Doing, split so repeats and next week's deadlines don't bury the real work. `main` is what counts as
// Doing everywhere (counts, widget, top bar, nudges, Focus); the two sections sit under it, like Waiting.
// Starring anything puts it in `main`: that's putting it there by hand.
class DoingLists(val main: List<Task>, val repeats: List<Task>, val comingUp: List<Task>)

// Shared by the app's lists, the widget, focus mode and the server, so "Doing" means the same
// thing everywhere.
// Callers pass an effectiveDueDate resolver so a subtask that only inherits its due date from an
// ancestor still counts as due soon — matching what the task row actually displays.
fun splitDoing(
    tasks: List<Task>,
    now: Long,
    effectiveDueDate: (Task) -> Long? = { it.dueDate }
): DoingLists {
    val due = tasks.associate { it.id to effectiveDueDate(it) } // looked up once per task
    fun dueWithin(t: Task, ms: Long) = due[t.id]?.let { it - now < ms } == true
    val main = mutableListOf<Task>(); val repeats = mutableListOf<Task>(); val comingUp = mutableListOf<Task>()
    for (t in tasks) when {
        t.isStarred -> main += t
        t.recurrenceType != null -> if (dueWithin(t, DOING_DUE_SOON_MILLIS) || isStale(t, now)) repeats += t
        dueWithin(t, DOING_DUE_SOON_MILLIS) -> main += t
        dueWithin(t, COMING_UP_MILLIS) -> comingUp += t
    }
    val byDue: (Task) -> Long? = { due[it.id] }
    return DoingLists(urgentFirst(main, now, byDue), urgentFirst(repeats, now, byDue), comingUp.sortedBy { due[it.id] })
}

fun filterDoing(tasks: List<Task>, now: Long, effectiveDueDate: (Task) -> Long? = { it.dueDate }): List<Task> =
    splitDoing(tasks, now, effectiveDueDate).main

// What's overdue or due today goes first, soonest first (so overdue leads), with repeats gone stale
// (RecurrenceEngine.staleAt) among them, stalest first; then high priority ("!"); the rest keep their order.
fun urgentFirst(tasks: List<Task>, now: Long, effectiveDueDate: (Task) -> Long?): List<Task> {
    val due = tasks.associate { it.id to effectiveDueDate(it) }
    val (urgent, rest) = tasks.partition { t -> due[t.id]?.let { dueStatus(it, now) != DueStatus.LATER } == true || isStale(t, now) }
    val (high, normal) = rest.partition { it.isHighPriority }
    return urgent.sortedBy { due[it.id] ?: RecurrenceEngine.staleAt(it) } + high + normal
}

private fun isStale(task: Task, now: Long) = RecurrenceEngine.staleAt(task)?.let { now >= it } == true

// A repeat without a due date, shown in Repeats: stale (the "due today" colour), or missed, a whole round gone
// by undone (the overdue colour). `days`: how long it's been stale, for its tail (Labels.stale).
enum class Staleness { STALE, MISSED }
class StaleTail(val level: Staleness, val days: Int)

fun staleTail(task: Task, now: Long): StaleTail? {
    val since = RecurrenceEngine.staleAt(task)?.takeIf { now >= it } ?: return null
    val missed = RecurrenceEngine.missedAt(task)?.let { now >= it } == true
    return StaleTail(if (missed) Staleness.MISSED else Staleness.STALE, ((now - since) / DAY_MS).toInt())
}

// The same, by the due date each task shows (its own, an ancestor's, or a waiting task's).
fun splitDoing(tasks: List<Task>, now: Long, dues: DueDates): DoingLists = splitDoing(tasks, now, dues::at)

fun filterDoing(tasks: List<Task>, now: Long, dues: DueDates): List<Task> = filterDoing(tasks, now, dues::at)

fun urgentFirst(tasks: List<Task>, now: Long, dues: DueDates): List<Task> = urgentFirst(tasks, now, dues::at)
