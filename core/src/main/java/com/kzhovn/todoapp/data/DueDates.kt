package com.kzhovn.todoapp.data

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// How a due date colours a row's checkbox and its "due …" text, in both apps.
enum class DueStatus { OVERDUE, TODAY, LATER }

fun dueStatus(due: Long, now: Long): DueStatus = when {
    deadline(due) <= now -> DueStatus.OVERDUE
    dayIndex(due) == dayIndex(now) -> DueStatus.TODAY
    else -> DueStatus.LATER
}

// A row's due text: "due today", "due 3:00 PM" (today, with a time), "due tomorrow",
// "due yesterday", "due Fri" (within the week ahead), else "due Oct 3".
fun dueText(due: Long, now: Long): String = "due " + dayText(due, now)

// As a row shows it: one taken from a task waiting on this says which ("due Fri, for “Trip”").
fun dueText(due: ShownDue, now: Long): String = dueText(due.at, now) + due.forTask?.let { Labels.dueFor(it.title) }.orEmpty()

// A date as the editor's chips and pills show it: "Oct 6", or "Oct 6 5:00 PM" with a time.
fun chipDate(millis: Long): String = monthDay(millis) + if (hasTime(millis)) " " + timeText(millis) else ""

// Start and Due tied to a task or event: Start to its open prerequisites, Due to the open task waiting on it that
// it's due for (dueLinkOf: as if it had no date of its own). A chip shows a date or a link, never both, so a date
// set by hand unlinks these, and linking from the chip clears the date.
fun startLinks(prerequisites: List<Task>): List<Task> = prerequisites.filter { !it.isComplete }
fun dueLinkOf(task: Task, all: Collection<Task>, edges: Collection<TaskDependency>): ShownDue? {
    val me = task.copy(dueDate = null)
    return DueDates(all.filter { it.id != me.id } + me, edges).of(me)?.takeIf { it.forTask != null }
}

// The chips' text then: "After Dentist" ("+1" for each prerequisite past the first), "Before Trip · Oct 6".
fun startLinkText(prerequisites: List<Task>): String? = startLinks(prerequisites).takeIf { it.isNotEmpty() }
    ?.let { open -> Labels.afterLink(open.first().title) + if (open.size > 1) " +${open.size - 1}" else "" }
fun dueLinkText(due: ShownDue): String? = due.forTask?.let { Labels.beforeLink(it.title) + " · " + chipDate(due.at) }

// "Oct 6": how every date the apps show reads.
fun monthDay(millis: Long): String = SimpleDateFormat("MMM d", Locale.US).format(Date(millis))

// A time in the device's own short format: "5:00 PM", or "17:00" where the region uses a 24-hour clock
// (the phone's settings; the server's for the web). Every time the apps show goes through this.
fun timeText(millis: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis)).replace('\u202F', ' ')

// "starts Fri": a start date still to come, in the same words.
fun startText(start: Long, now: Long): String = "starts " + dayText(start, now)

private fun dayText(due: Long, now: Long): String {
    val days = dayIndex(due) - dayIndex(now)
    val date = Date(due)
    return when {
        days == 0L -> if (hasTime(due)) timeText(due) else "today"
        days == 1L -> "tomorrow"
        days == -1L -> "yesterday"
        days in 2..6 -> SimpleDateFormat("EEE", Locale.US).format(date)
        else -> monthDay(due)
    }
}

// Days since the epoch in local time, so calendar days compare across DST.
private fun dayIndex(millis: Long): Long = localDay(millis).toEpochDay()
