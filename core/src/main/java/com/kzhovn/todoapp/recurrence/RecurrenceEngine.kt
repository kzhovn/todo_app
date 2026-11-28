package com.kzhovn.todoapp.recurrence

import com.kzhovn.todoapp.data.RecurrenceType
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.isTimedWait
import com.kzhovn.todoapp.data.newId
import com.kzhovn.todoapp.data.startOfDay
import com.kzhovn.todoapp.data.zoned
import com.kzhovn.todoapp.repository.createdAt
import org.dmfs.rfc5545.recur.RecurrenceRule
import java.util.TimeZone
import java.util.concurrent.TimeUnit

object RecurrenceEngine {
    private val COUNT = Regex("COUNT=(\\d+)")
    private val COUNT_PART = Regex(";?COUNT=\\d+")

    fun nextInstance(task: Task, completedAt: Long): Task? {
        val type = task.recurrenceType ?: return null
        val rule = task.recurrenceRule ?: return null
        val nextStart = when (type) {
            RecurrenceType.AFTER_COMPLETION -> afterCompletion(rule, completedAt) ?: return null
            // After its own start too, so completing one early doesn't make another on the same day.
            RecurrenceType.RRULE -> nextRRuleOccurrence(task.startDate ?: completedAt, rule, maxOf(completedAt, task.startDate ?: completedAt))
                ?: return null
        }
        // "After N times": each new instance starts the rule afresh from its own date, so the count
        // left is carried down one per instance, and the last instance spawns nothing.
        val count = if (type == RecurrenceType.RRULE) COUNT.find(rule)?.groupValues?.get(1)?.toInt() else null
        if (count != null && count <= 1) return null
        val nextRule = if (count != null) rule.replace("COUNT=$count", "COUNT=${count - 1}") else rule
        // Keep the start-to-due gap constant across recurrences instead of freezing dueDate at its
        // original (now stale) absolute timestamp.
        val startAnchor = task.startDate ?: completedAt
        val nextDueDate = task.dueDate?.plus(nextStart - startAnchor)
        // A reminder at a set time moves along with the task, like the due date.
        val nextRemindAt = task.remindAt?.plus(nextStart - startAnchor)
        // A star was for this time; the next one earns its own place (see staleAt).
        return task.copy(id = newId(), startDate = nextStart, dueDate = nextDueDate, remindAt = nextRemindAt, isComplete = false, completedAt = null, recurrenceRule = nextRule, isStarred = false, pinnedAt = null, timerEndsAt = null, timerRemaining = null, focusedAt = null)
    }

    // The instance that completing `completed` spawned, if it still exists unedited. Un-completing
    // removes it, so undo (e.g. un-reacting in Discord) doesn't leave a duplicate behind; an
    // edited successor is kept because it now holds the user's work.
    fun untouchedSuccessor(completed: Task, candidates: List<Task>): Task? {
        val expected = nextInstance(completed, completed.completedAt ?: return null) ?: return null
        return candidates.firstOrNull { it.id != completed.id && it.copy(id = expected.id) == expected }
    }

    // Fresh, uncompleted copies of a recurring task's subtasks for its next instance (MLO's
    // "uncomplete subtasks"), with their dates shifted as far as the parent's start moved. Returns
    // (original id, copy) pairs so callers can carry contexts over. Recurring subtasks are left out:
    // they already spawn their own next instances.
    fun successorSubtasks(completed: Task, next: Task, descendants: List<Task>): List<Pair<Long, Task>> {
        val shift = (next.startDate ?: return emptyList()) - (completed.startDate ?: completed.completedAt ?: return emptyList())
        val newIds = mutableMapOf(completed.id to next.id)
        // A workflow's steps start the next run afresh: waits not started, nothing starred (see Workflows.kt).
        val workflows = (descendants + completed).filter { p -> p.sequential && descendants.any { it.parentId == p.id && it.isTimedWait } }.map { it.id }.toSet()
        return descendants.sortedBy { it.id }.mapNotNull { sub ->
            val parent = newIds[sub.parentId] ?: return@mapNotNull null
            if (sub.recurrenceType != null) return@mapNotNull null
            val copy = sub.copy(
                id = newId(), parentId = parent, isComplete = false, completedAt = null, pinnedAt = null, timerEndsAt = null, timerRemaining = null, focusedAt = null,
                startDate = sub.startDate?.plus(shift), dueDate = if (sub.isTimedWait) null else sub.dueDate?.plus(shift),
                remindAt = if (sub.isTimedWait) null else sub.remindAt, isStarred = sub.isStarred && sub.parentId !in workflows
            )
            newIds[sub.id] = copy.id
            sub.id to copy
        }
    }

    // The Repeat sheet's preview: the next few dates a schedule lands on, starting from `anchor`, or
    // for "after completion", when the next one would be if finished at `now`.
    fun preview(type: RecurrenceType, rule: String, anchor: Long, now: Long, count: Int = 3): List<Long> = when (type) {
        RecurrenceType.AFTER_COMPLETION -> listOfNotNull(afterCompletion(rule, now))
        RecurrenceType.RRULE -> runCatching {
            val iterator = RecurrenceRule(rule).iterator(anchor, TimeZone.getDefault())
            generateSequence { if (iterator.hasNext()) iterator.next().timestamp else null }
                .dropWhile { it < startOfDay(now) }.take(count).toList()
        }.getOrDefault(emptyList())
    }

    // The calendar's coming times of a repeat, after the one open now, up to `until`: on its due day if it has
    // one (kept the same gap after the start, as nextInstance does), else its start. A schedule shows each time;
    // a repeat counted from completion only the next, as if this one were done on time.
    fun upcoming(task: Task, now: Long, until: Long): List<Long> {
        val type = task.recurrenceType ?: return emptyList()
        val rule = task.recurrenceRule ?: return emptyList()
        val anchor = task.startDate ?: now
        val shift = task.dueDate?.minus(anchor) ?: 0L
        val starts = when (type) {
            RecurrenceType.AFTER_COMPLETION -> listOfNotNull(afterCompletion(rule, maxOf(anchor, now)))
            RecurrenceType.RRULE -> runCatching {
                val iterator = RecurrenceRule(rule).iterator(anchor, TimeZone.getDefault())
                val after = maxOf(anchor, now)
                // ponytail: capped walk, enough for a daily repeat over years of overdue; a rule that never lands stops here too.
                generateSequence { if (iterator.hasNext()) iterator.next().timestamp else null }
                    .take(MAX_WALK).dropWhile { it <= after }.takeWhile { it + shift < until }.toList()
            }.getOrDefault(emptyList())
        }
        return starts.map { it + shift }
    }
    private const val MAX_WALK = 5000

    // "Skip this time": the same task moved on to its next time, as if done now (or at its start, if
    // that's still to come), without being done. Null when there's no next time (the last of "N times").
    fun skip(task: Task, now: Long): Task? = nextInstance(task, maxOf(now, task.startDate ?: now))?.let { next ->
        task.copy(startDate = next.startDate, dueDate = next.dueDate, remindAt = next.remindAt, recurrenceRule = next.recurrenceRule, isStarred = false, pinnedAt = null, timerEndsAt = null, timerRemaining = null, focusedAt = null)
    }

    // A repeat comes back into Active at its start (staleness 1: as long since it was last done as it
    // repeats every), and is promoted to Doing half an interval later (staleness 1.5), sorting as if due
    // then. The interval comes from the rule. A repeat with a due date of its own goes by that instead.
    // Before its first time, a repeat counts from when it was added.
    fun staleAt(task: Task): Long? = round(task)?.let { (start, next) -> start + (next - start) / 2 }

    // Staleness 2: a whole round gone by undone. Doing's Repeats shows it in the overdue colour.
    fun missedAt(task: Task): Long? = round(task)?.second

    // When the repeat came back, and when its next time would be.
    private fun round(task: Task): Pair<Long, Long>? {
        if (task.recurrenceType == null || task.dueDate != null || task.isComplete) return null
        val rule = task.recurrenceRule ?: return null
        val start = task.startDate ?: createdAt(task) ?: return null
        val next = when (task.recurrenceType) {
            RecurrenceType.AFTER_COMPLETION -> afterCompletion(rule, start)
            RecurrenceType.RRULE -> nextRRuleOccurrence(start, rule.replace(COUNT_PART, ""), start)
        } ?: return null
        return start to next
    }

    // "3" days, "2w" weeks, "1m" months (calendar months: Jan 31 + 1m is Feb's last day).
    private fun afterCompletion(rule: String, completedAt: Long): Long? {
        val n = rule.trimEnd('w', 'm').toIntOrNull() ?: return null
        return when (rule.last()) {
            'w' -> completedAt + TimeUnit.DAYS.toMillis(7L * n)
            'm' -> zoned(completedAt).plusMonths(n.toLong()).toInstant().toEpochMilli()
            else -> completedAt + TimeUnit.DAYS.toMillis(n.toLong())
        }
    }

    private fun nextRRuleOccurrence(dtStart: Long, rrule: String, after: Long): Long? {
        val recurrenceRule = RecurrenceRule(rrule)
        val iterator = recurrenceRule.iterator(dtStart, TimeZone.getDefault())
        while (iterator.hasNext()) {
            val next = iterator.next().timestamp
            if (next > after) return next
        }
        return null
    }
}
