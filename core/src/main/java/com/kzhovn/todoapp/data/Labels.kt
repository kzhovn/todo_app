package com.kzhovn.todoapp.data

import com.kzhovn.todoapp.recurrence.WEEKDAY_NAMES
import com.kzhovn.todoapp.recurrence.NTH_NAMES
import com.kzhovn.todoapp.recurrence.WEEKDAYS_MASK
import com.kzhovn.todoapp.recurrence.RecurrencePreset
import com.kzhovn.todoapp.recurrence.RecurrenceSelection
import com.kzhovn.todoapp.recurrence.RecurrenceUnit
import com.kzhovn.todoapp.recurrence.ordinal

// The editor's user-facing names, shared by the phone app and the web app so they always match.
object Labels {
    // Shared buttons and pages
    const val CANCEL = "Cancel"
    const val CREATE = "Create"
    const val UNDO = "Undo"
    const val SEARCH = "Search"
    const val SETTINGS = "Settings"
    const val CONTEXTS = "Contexts"
    const val ALL_FOLDERS = "All folders"
    const val FOLDER_MODE = "Folder mode"
    fun deleted(title: String, more: Int = 0) = "Deleted “$title”" + if (more > 0) " and $more more" else ""

    // Review (the phone's and the web's)
    const val REVIEW = "Review"
    const val SEE_ALL_FOLDERS = "See all folders"
    fun justFolder(title: String) = "Just $title"
    const val BACK_TO_TODAY = "Back to today"
    const val TIME_TO_DONE = "Time to done"
    fun timeToDoneCaption(count: Int) = "from start or creation · $count tasks, repeats left out"
    const val TOOK_LONGEST = "Took longest"
    const val WAITING_NOW = "Waiting now"
    const val WAITING_NOW_CAPTION = "Active tasks, plus those only held back by a context, by how long they've waited"
    const val WAITED_LONGEST = "Waited longest"
    const val DUE_DATES = "Due dates"
    const val LATEST = "Latest"
    fun doneIn(window: String) = "Done $window"
    const val BY_MONTH = "By month"
    fun nothingDoneIn(window: String) = "Nothing completed in $window."
    fun late(ms: Long) = "${com.kzhovn.todoapp.repository.shortAge(ms, "under a day")} late"

    // Calendar (see CalendarDates.kt)
    const val CALENDAR = "Calendar"
    const val TODAY = "Today"
    const val OVERDUE = "Overdue"
    const val ALL_UPCOMING = "All upcoming"
    const val NOTHING_THAT_DAY = "Nothing that day."
    const val MONTH = "Month"
    const val WEEK = "Week"
    // A week's title: "Oct 19–25", or "Oct 26 – Nov 1" across two months.
    fun weekTitle(week: ClosedRange<java.time.LocalDate>): String =
        if (week.start.month == week.endInclusive.month) "${dayName(week.start, "MMM d")}–${week.endInclusive.dayOfMonth}"
        else "${dayName(week.start, "MMM d")} – ${dayName(week.endInclusive, "MMM d")}"
    fun dateKind(kind: DateKind) = when (kind) {
        DateKind.DUE -> "Due"; DateKind.START -> "Starts"; DateKind.REPEAT -> "Repeats"
        DateKind.WAITING -> WAITING; DateKind.REMINDER -> "Reminders"; DateKind.DONE -> "Done"; DateKind.EVENT -> EVENTS
    }
    fun addTo(day: java.time.LocalDate) = "Add to ${dayName(day, "MMM d")}…"
    // An agenda heading: "Overdue", "Today · Oct 16", "Tomorrow · Oct 17", "Mon · Oct 19".
    fun agendaHeading(day: java.time.LocalDate?, today: java.time.LocalDate): String = when (day) {
        null -> OVERDUE
        today -> "$TODAY · ${dayName(day, "MMM d")}"
        today.plusDays(1) -> "$SNOOZE_TOMORROW · ${dayName(day, "MMM d")}"
        else -> dayName(day, if (day.year == today.year) "EEE · MMM d" else "EEE · MMM d, yyyy")
    }
    private fun dayName(day: java.time.LocalDate, pattern: String) = day.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.US))
    // What put a row on its day, after its title; null for a due date, which the row already shows.
    fun dateTag(entry: CalendarEntry): String? = when (entry.kind) {
        DateKind.DUE -> null
        DateKind.START -> "starts" + if (hasTime(entry.at)) " " + timeText(entry.at) else ""
        DateKind.REPEAT -> "repeats"
        DateKind.WAITING -> if (entry.task.dueDate != null) "resolves" else "check in"
        DateKind.REMINDER -> "reminder " + timeText(entry.at)
        DateKind.DONE -> "done"
        DateKind.EVENT -> null
    }

    // Focus mode
    const val FOCUS = "Focus"
    const val FOCUS_DONE = "Done!"
    const val FOCUS_ON = "Focus on"
    // A focus timer: what it's called with no name, its picker row, and how to type one.
    const val BREAK = "Break"
    const val NEW_TIMER = "+ Timer"
    const val TIMER_HINT = "Break 5m"
    const val FOCUS_NEXT_OR_FINISH = "Focus on the next task, or finish?"
    const val IM_DONE = "I'm done"
    const val LEAVE_FOCUS = "Leave focus"

    // Contexts
    const val NEW_CONTEXT = "New context"
    const val PLACE_CONTEXT = "Place (wifi)"
    const val TIME_CONTEXT = "Time window"
    const val LABEL_CONTEXT = "Filter only"
    const val EVENTS_CONTEXT = "Events"
    const val DURING_EVENTS_ON = "During events on"
    const val TITLED_WITH = "Titled with (any of, comma-separated)"
    const val ONLY_BUSY_EVENTS = "Only busy events"
    const val OFF_WHILE = "Off while"
    fun offWhile(names: List<String>) = "Off while ${names.joinToString(", ")}"
    fun untilEvent(on: Boolean, until: String, title: String) = "${if (on) "On" else "Off"} until $until ($title)"
    // An Events context, as the contexts lists show it: "“oncall for” on Work", "Busy events on Personal, Work".
    fun eventsContext(words: String?, calendars: List<String>, busyOnly: Boolean): String {
        val on = calendars.joinToString(", ").ifEmpty { "no calendar" }
        return words?.takeIf { it.isNotBlank() }?.let { "“${it.trim()}” on $on" } ?: ((if (busyOnly) "Busy events" else "Events") + " on $on")
    }
    // TaskContext.forced's choices: on its own (wifi, the clock), or held on or off by hand.
    val CONTEXT_FORCED = listOf(null to "Auto", true to "On", false to "Off")
    // Why a context holds or not now, under its name in the @ menu (ContextStates.why).
    fun switchedByHand(on: Boolean) = "switched ${if (on) "On" else "Off"}"
    // A context's scheduled ranges (TaskContext.heldRanges), in its editor and the contexts lists.
    fun heldUntil(on: Boolean, until: String) = "${if (on) "On" else "Off"} until $until (scheduled)"
    fun heldRange(on: Boolean, range: String) = "${if (on) "On" else "Off"} $range"
    const val OFF_FOR_DATES = "Off for dates"
    const val ADD_DATES = "+ Off for dates…"
    const val ADD_RANGE = "Add"
    // The widget's header while its ◎ waits for a row to focus on.
    const val TAP_TO_FOCUS = "Tap a task to focus"
    // The filter chips over All and Active (FilterChips.kt).
    const val HIGH = "High"
    const val DONE_FILTER = "Done"
    const val DUE_OVERDUE = "Overdue"
    const val THIS_WEEK = "This week"
    const val HAS_DUE = "Has a due date"
    const val NO_DUE_DATE = "No due date"
    const val ANY_FOLDER = "Any folder"
    const val ANY_DUE = "Any due date"
    // Review's hours in the shown calendars (calendarMinutes).
    const val CALENDAR_TIME = "Calendar time"
    const val CALENDAR_TIME_CAPTION = "hours of events · Free, all-day and maybe ones left out"
    const val STARTS = "Starts"
    const val ENDS = "Ends"
    const val START_OF_DAY = "start of day"
    const val END_OF_DAY = "end of day"
    fun onWifi(ssid: String, on: Boolean) = (if (on) "on " else "not on ") + ssid
    fun windowUntil(time: String) = "until $time"
    fun windowFrom(time: String, day: String?) = "from $time" + (day?.let { " $it" } ?: "")
    const val TOMORROW = "tomorrow"
    // The @ menu's key to its dots.
    val CONTEXT_DOTS = listOf("now", "not now", LABEL_CONTEXT.lowercase())

    // Repeat
    const val DONT_REPEAT = "Don't repeat"
    const val ON_A_SCHEDULE = "On a schedule"
    const val AFTER_COMPLETION_SUFFIX = "after completion"

    const val HAS_NOTES = "Has notes"
    const val NOTHING_HERE = "Nothing here"
    const val QUICK_ADD = "Quick add"
    const val START_TIMER = "Start timer"
    const val TIMES_UP = "Time's up"
    const val DIGEST_CAPTION = "Doing, posted each morning. Off, the bot still nudges about tasks stuck in Doing."

    // Bulk edit (the phone's and the web's): every choice starts at Keep.
    fun editTasks(count: Int) = "Edit $count task${if (count == 1) "" else "s"}"
    fun applyToTasks(count: Int) = "Apply to $count task${if (count == 1) "" else "s"}"
    const val KEEP = "Keep"
    const val UNSTAR = "Unstar"
    const val MAYBE_CHOICE = "Maybe (?)"
    const val NOT_MAYBE = "Not maybe"
    const val START_DATE = "Start date"
    const val DUE_DATE = "Due date"
    const val CLEAR = "Clear"
    const val TOP_LEVEL = "Top level"
    const val ADD_CONTEXTS = "Add contexts"
    const val REMOVE_CONTEXTS = "Remove contexts"
    const val DEPENDS_ON = "Depends on"
    const val NOTHING_NEW = "Nothing new"

    // Saving a change subtasks override: the editor's question (the phone's dialog, the web's banner).
    const val UPDATE_SUBTASKS_TOO = "Update subtasks too?"
    fun subtasksOverride(count: Int, fields: String) = if (count == 1) "1 subtask has its own $fields. Clear it so it follows this task?"
        else "$count subtasks have their own $fields. Clear them so they follow this task?"
    const val UPDATE_SUBTASKS = "Update subtasks"
    const val ONLY_THIS_TASK = "Only this task"

    const val TITLE = "Title"
    const val STAR = "Star"
    const val MAYBE = "Maybe"
    const val PIN = "Pin"
    const val UNPIN = "Unpin"

    const val TYPE = "Type"
    const val TASK = "Task"
    const val PROJECT = "Project"
    const val FOLDER = "Folder"
    const val CHECKLIST = "Checklist"
    const val WAITING = "Waiting"
    // Doing's sections under the main list (DoingLists).
    const val REPEATS = "Repeats"
    const val COMING_UP = "Coming up"
    // A stale repeat's tail in Repeats: "stale", "stale 3 days".
    fun stale(days: Int) = if (days < 1) "stale" else "stale $days ${if (days == 1) "day" else "days"}"
    // Under the widget's and top bar's Doing, which only show the main list: "+ 4 repeats · 3 coming up".
    fun doingHeld(repeats: Int, comingUp: Int): String? = listOfNotNull(
        repeats.takeIf { it > 0 }?.let { "$it ${if (it == 1) "repeat" else "repeats"}" }, comingUp.takeIf { it > 0 }?.let { "$it coming up" }
    ).takeIf { it.isNotEmpty() }?.joinToString(" · ", prefix = "+ ")
    // A waiting item's section in the editor, and its actions.
    const val CHECK_IN = "Check in"
    const val NEXT_CHECK_IN = "Next check-in"
    const val RESOLVES_ON = "Resolves on"
    const val STILL_WAITING = "Still waiting"
    const val RESOLVED = "Resolved"
    const val FOLLOW_UP = "Follow up"
    // Workflows: a wait's default title, the Running line over Doing, and the wait's notification.
    const val WAIT = "Wait"
    const val RUNNING = "Running"
    const val MORE_WAIT = "+10 min"
    const val MORE_WAIT_MINUTES = 10
    const val REMIND_WHEN_DONE = "Remind when it's done"
    fun thenStep(title: String) = "then $title"
    fun waitDone(title: String) = "$title's done"
    fun nextStep(title: String) = "next: $title"
    // A step that doesn't hold up the next one (Task.alongsideNext): its switch, the row menu's line, its mark.
    const val ALONGSIDE_NEXT = "Doesn't hold up the next step"
    const val DONT_HOLD_UP = "Don't hold up the next step"
    const val HOLD_UP = "Hold up the next step"
    const val ALONGSIDE_MARK = "↷"
    fun comesUpWith(title: String) = "Comes up with $title, which won't wait for it."
    const val NOTHING_AFTER = "Nothing comes after it yet, so this does nothing."
    fun followUp(title: String) = "Ask about: $title"

    const val START = "Start"
    const val DUE = "Due"
    const val REMIND = "Remind"
    const val REPEAT = "Repeat"
    const val TIMER = "Timer"
    const val TODAY_ONLY = "Today only"
    const val AFTER_COMPLETION = "After completion"

    // The Repeat builder's preview: "Next: Sat Oct 3 · Sat Nov 7", or for after completion, when the
    // next one would be if finished today.
    fun repeatPreviewLabel(afterCompletion: Boolean) = if (afterCompletion) "If done today" else "Next"
    fun repeatPreview(dates: List<Long>): String =
        dates.joinToString(" · ") { java.text.SimpleDateFormat("EEE MMM d", java.util.Locale.US).format(java.util.Date(it)) }.ifEmpty { "No more" }

    const val TIMING = "Timing"
    const val PROPERTIES = "Properties"
    const val NO_FOLDER = "No folder"
    const val CONTEXT = "Context"
    const val MANAGE_CONTEXTS = "Manage contexts…"
    // The context filter (the lists' @ menu, the side menu's Contexts).
    const val ANY_CONTEXT = "Any context"
    const val NO_CONTEXT = "No context"
    const val OFF = "off"
    fun editContext(name: String) = "Edit $name…"
    // The bar under the tabs while filtering: a context that doesn't hold now is shown as if it did.
    fun contextFilter(name: String, holds: Boolean) = "@$name" + if (holds) "" else " · off now, shown as if on"
    // Under a searched Doing or Active: matches that list doesn't show (not doable yet, or done).
    fun moreInAll(count: Int) = "$count more in All →"

    const val RELATED = "Related"
    const val SUBTASK = "Subtask"
    const val PREREQUISITE = "Prerequisite"
    const val DEPENDENT = "Dependent"
    // A subtask's ✕ menu.
    fun moveOutTo(folder: String?) = if (folder == null) "Move out (no folder)" else "Move out to $folder"
    const val NOT_PREREQUISITE = "Not a prerequisite"
    const val NOT_DEPENDENT = "Not a dependent"
    const val MOVE_OUT_AND_UNLINK = "Both"
    const val DELETE_TASK = "Delete task…"
    const val ADD_SUBTASK = "+ Subtask"
    fun subtasksOf(title: String) = "Subtasks of “$title”"
    const val ADD_PREREQUISITE = "+ Prerequisite"
    const val ADD_DEPENDENT = "+ Dependent task"

    // Search filters
    const val STARRED = "Starred"

    // Quick add's cheat sheet, its own screen on the phone and page on the web
    const val SYNTAX = "Quick add syntax"
    // Search's filters (SearchQuery), in quick add's own marks; the chips over All and Active type them.
    const val SEARCH_SYNTAX_HEAD = "Search (the chips over All and Active type these)"
    val SEARCH_SYNTAX = listOf(
        "* · ! · ?" to "starred · high priority · maybe",
        "active · done" to "in Active now · completed (only shown when asked for)",
        "-d today · -d fri · -d <fri" to "due that day · due by then",
        "-d overdue · -d week · -d any · -d none" to "overdue · due this week · has a due date · has none",
        "work: · @home" to "in a folder or project · a context (names without spaces)",
        "-?  -@home  -(…)" to "not",
        "* OR !  ·  (* OR !) -d week" to "either · brackets group; words side by side all have to match",
        "passport" to "anything else is found in titles and notes",
    )
    const val DISCORD_SYNTAX_HEAD = "Discord (.help for more)"
    val DISCORD_SYNTAX = listOf(
        "-- …" to "any quick add above",
        "reply to a todo" to "it depends on the new one",
        "✅ ❌ ⭐" to "complete / delete / star",
    )
    val QUICK_ADD_SYNTAX = listOf(
        "-d fri · due 3pm" to "due date (and time)",
        "-s tomorrow · start mon 9am" to "start date",
        "today, mon, next fri, +3d, in 2 weeks, +2h, oct 12, next week, weekend, 2026-10-01" to "dates",
        "5pm, 9:30am, 14:00" to "times",
        "work: …" to "into a folder or project (else the mode's folder, or Personal)",
        "groceries: milk, eggs" to "items into a checklist",
        "packing [passport, charger]" to "a new checklist",
        "d: …" to "today only",
        "@home, @workinghours" to "a context (its name without spaces)",
        "every day, every mon, thu, every 2 weeks, every 1st sat" to "repeat on a schedule",
        "every 4 days after done" to "repeat after completion",
        "1 hour of …, ~30m" to "timed task",
        "ends with * · ? · !" to "starred · maybe · high priority",
        "wait …" to "a waiting item (blocks, but isn't yours to do)",
        "-p · -f" to "pin it · focus on it",
        "remind start · remind 30m before" to "a reminder when it starts · before it's due",
        "remind fri 5pm · remind 30m" to "a reminder at a time · in 30 minutes",
        "call bank // ask about fees" to "everything after // is the note",
    )

    const val SAVE = "Save"
    const val DELETE = "Delete"

    // Lists and screens
    const val DOING = "Doing"
    const val ACTIVE = "Active"
    const val ALL = "All"

    // A row's ⋯ menu: "Snooze" over its tiles
    const val SNOOZE = "Snooze"
    // The quick dates' last tiles: any date (the date picker), and clearing a due date.
    const val PICK_DATE = "Pick…"
    const val NO_DUE = "No due"
    const val SET = "Set"
    const val SNOOZE_HOUR = "1 hour"
    const val SNOOZE_SIX_HOURS = "6 hours"
    const val SNOOZE_TOMORROW = "Tomorrow"
    const val SKIP = "Skip this time"
    const val PRIORITY = "Priority"
    // The priority picker, high to low: (high, maybe) flags and the label.
    val PRIORITIES = listOf(Triple(true, false, "High !"), Triple(false, false, "Normal"), Triple(false, true, "Maybe ?"))
    const val NEXT_WEEK = "Next week"

    // Completing a task that still has open subtasks
    const val COMPLETE_SUBTASKS_TOO = "Complete subtasks too"
    const val MOVE_SUBTASKS_OUT = "Move subtasks out"
    fun activeSubtasks(count: Int) = "It has $count active subtask${if (count == 1) "" else "s"}."

    // A project whose subtasks are all done
    fun allSubtasksDone(project: String) = "“$project”: all subtasks done"
    // The task pickers' sections (nearbyFirst) and their search field.
    const val BESIDE_THIS = "Beside this"
    fun inFolder(folder: String) = "In $folder"
    const val ADDED_RECENTLY = "Added recently"
    const val EVERYTHING_ELSE = "Everything else"
    const val SEARCH_ALL_TASKS = "Search all tasks"
    // A due date a prerequisite takes from the task waiting on it ("due Fri, for “Trip”"), and the editor's line saying so.
    fun dueFor(title: String) = ", for “${if (title.length > 30) title.take(29).trimEnd() + "…" else title}”"
    fun dueFromWaiting(due: String, title: String) = "${due.replaceFirstChar { it.uppercase() }}: “$title” waits on this"
    const val IS_PROJECT_COMPLETE = "Is the project complete?"
    const val COMPLETE_PROJECT = "Complete project"
    const val ADD_NEXT = "Add next"
    const val LATER = "Later"

    val TYPES = listOf(TaskType.TASK to TASK, TaskType.PROJECT to PROJECT, TaskType.CHECKLIST to CHECKLIST, TaskType.FOLDER to FOLDER, TaskType.WAITING to WAITING)
    fun typeName(type: TaskType) = if (type == TaskType.EVENT) EVENT else TYPES.firstOrNull { it.first == type }?.second ?: TASK

    // Google Calendar (see CalendarEvents.kt). An event isn't a type you pick; it comes from linking one.
    const val EVENT = "Event"
    const val EVENTS = "Events"
    const val CALENDARS = "Calendars"
    const val ALL_DAY = "All day"
    const val BEFORE_IT = "Before it"
    const val AFTER_IT = "After it"
    const val ADD_BEFORE_EVENT = "+ Before it"
    const val ADD_AFTER_EVENT = "+ After it"
    const val OPEN_IN_GOOGLE = "Open in Google Calendar"
    const val TODAY_EVENTS = "Today"
    const val SNOOZE_AFTER = "After…"
    const val DUE_BEFORE_LINK = "Before…"
    const val DATE = "Date"
    const val TIME = "Time"
    const val ADD_TIME = "+ Time"
    const val OK = "OK"
    const val SEARCH_TASKS_AND_EVENTS = "Search tasks and events…"
    fun afterLink(title: String) = "After $title"
    fun beforeLink(title: String) = "Before $title"
    const val AN_EVENT = "an event"
    const val CANCELLED = "Cancelled"
    const val NOW_ON = "now"
    const val KEEP_THEM = "Keep them"
    const val LINK_TO_ANOTHER_EVENT = "Link to another event…"
    const val DELETE_THEM = "Delete them"
    const val NO_CALENDAR = "Not connected to Google Calendar."
    const val SHOW_CALENDARS = "Shown on the calendar, in Doing and when linking."
    const val EVENT_RENAMES = "Shorter event titles"
    const val EVENT_RENAMES_HINT = "An event whose title contains the words shows as the new title. Its full title stays in its details, and Events contexts still match it."
    const val TITLE_CONTAINS = "Title contains"
    const val SHOW_AS = "Show as"
    fun eventLinks(count: Int) = if (count == 1) "1 task" else "$count tasks"
    fun inMinutes(minutes: Int) = "in " + formatDuration(minutes.coerceAtLeast(1))

    // A checklist's items
    const val ITEMS = "Items"
    const val ADD_ITEM = "Add item"
    const val CLEAR_CHECKED = "Clear checked"
    const val UNCHECK_ALL = "Uncheck all"
    const val COMPLETE_LIST = "Complete list"
    const val COMPLETE = "Complete"
    const val MOVE_TO_NEW_LIST = "Move them to a new list"
    const val COMPLETE_THEM_TOO = "Complete them too"
    // Templates (see Templates.kt)
    const val TEMPLATES = "Templates"
    const val NEW_TEMPLATE = "+ New template"
    const val USE = "Use"
    const val FROM_TEMPLATE = "From template…"
    const val SAVE_AS_TEMPLATE = "Save as template"
    const val TEMPLATE_BANNER = "Template: not in your lists"
    const val UPDATE_TEMPLATE = "Update template…"
    const val UPDATE_TEMPLATE_HINT = "What's different in this list. Ticked ones go into the template."
    const val TEMPLATE_UNCHANGED = "This list matches its template."
    const val UPDATE_TEMPLATE_GO = "Update template"
    const val JUST_THIS_TIME = "just this time"
    const val NO_TEMPLATES = "No templates yet. Save one from a list's editor, or make one with + New template."
    fun fromTemplate(title: String) = "From template $title"
    fun updateTemplateTitle(title: String) = "Update “$title”"
    fun savedAsTemplate(title: String) = "Saved “$title” as a template"
    // "Checklist · 24 items · Personal": a template on the Templates screen and in the picker.
    fun templateSummary(type: TaskType, count: Int, folder: String?) = listOfNotNull(
        typeName(type),
        count.takeIf { it > 0 }?.let { n -> "$n " + (if (type == TaskType.CHECKLIST) "item" else if (type == TaskType.PROJECT) "step" else if (type == TaskType.FOLDER) "task" else "subtask") + if (n == 1) "" else "s" },
        folder
    ).joinToString(" · ")

    // A checklist's sections (Clothes, Winter)
    const val ADD_SECTION = "+ Add section"
    const val SECTION_NAME = "Section name"
    const val RENAME = "Rename"
    const val DELETE_SECTION = "Delete section"
    fun addTo(section: String) = "+ Add to $section"
    fun checkAllIn(section: String) = "Check all in $section"
    fun uncheckAllIn(section: String) = "Uncheck all in $section"
    // A section heading's tail while its checked items are hidden (SectionFold.CHECKED_HIDDEN).
    fun checkedHidden(count: Int) = "$count checked hidden"
    fun uncheckedItems(count: Int) = "$count item${if (count == 1) " isn't" else "s aren't"} checked."
    fun clearChecked(count: Int) = "Delete $count checked item${if (count == 1) "" else "s"}?"

    // Minutes before the due date; null is no reminder.
    val REMINDERS: List<Pair<Int?, String>> = listOf(
        null to "No reminder", 0 to "At due time", 5 to "5 min before", 30 to "30 min before", 60 to "1 hour before", 1440 to "1 day before"
    )

    val TIMER_PRESETS = listOf(15, 30, 45, 60, 90)

    // Subtask options: a folder's or task's children done one at a time; a task that stays active
    // while its subtasks are open.
    const val SEQUENTIAL = "Sequential"
    const val ACTIVE_WITH_SUBTASKS = "Active with subtasks"

    // Monday first, like both apps' day pickers; bits are Su=0..Sa=6.
    val WEEKDAYS = listOf(1 to "Mo", 2 to "Tu", 3 to "We", 4 to "Th", 5 to "Fr", 6 to "Sa", 0 to "Su")

    const val LAST_DAY = "last day"

    // The Repeat pill's text:"Every weekday", "Every 2 weeks · Mo Th", "Every month · first Sat",
    // "3 days after completion", with any end: "· until Dec 31", "· 10 times".
    fun repeat(selection: RecurrenceSelection): String? = when (selection.preset) {
        RecurrencePreset.NONE -> null
        RecurrencePreset.AFTER_COMPLETION_N_DAYS -> "${plural(selection.n, unitName(selection.unit))} after completion"
        RecurrencePreset.CALENDAR -> {
            val unit = unitName(selection.unit)
            val every = if (selection.n == 1) "Every $unit" else "Every ${selection.n} ${unit}s"
            val days = WEEKDAYS.filter { (bit, _) -> selection.weekdaysMask and (1 shl bit) != 0 }.joinToString(" ") { it.second }
            val rule = when {
                selection.unit == RecurrenceUnit.WEEK && selection.n == 1 && selection.weekdaysMask == WEEKDAYS_MASK -> "Every weekday"
                selection.unit == RecurrenceUnit.WEEK && days.isNotEmpty() -> "$every · $days"
                selection.unit == RecurrenceUnit.MONTH && selection.monthlyNth != null ->
                    "$every · ${NTH_NAMES.first { it.first == selection.monthlyNth }.second} ${WEEKDAY_NAMES[selection.monthlyWeekday]}"
                selection.unit == RecurrenceUnit.MONTH && selection.monthDay != null ->
                    "$every · " + if (selection.monthDay == -1) LAST_DAY else "the ${ordinal(selection.monthDay)}"
                else -> every
            }
            val ends = selection.until?.let { " · until " + monthDay(it) }
                ?: selection.count?.let { " · ${plural(it, "time")}" }.orEmpty()
            rule + ends
        }
    }

    // The Check in pill: "Every 3 days", "Weekly", "Every 2 weeks" (whole weeks read as weeks). app.js's
    // checkInLabel says the same while the popover is open.
    fun checkIn(days: Int): String = when {
        days == 1 -> "Every day"
        days == 7 -> "Weekly"
        days % 7 == 0 -> "Every ${days / 7} weeks"
        else -> "Every $days days"
    }
    // A waiting row's Still waiting button: "+3d", "+1w".
    fun deferBy(days: Int): String = if (days % 7 == 0) "+${days / 7}w" else "+${days}d"

    fun unitName(unit: RecurrenceUnit) = when (unit) { RecurrenceUnit.DAY -> "day"; RecurrenceUnit.WEEK -> "week"; RecurrenceUnit.MONTH -> "month" }
    private fun plural(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"
}
