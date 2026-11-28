package com.kzhovn.todoapp.quickadd

import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.repository.templateRoots
import com.kzhovn.todoapp.data.TaskContext
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.data.nextRollover
import com.kzhovn.todoapp.data.splitItems

private val prefixRegex = Regex("^\\s*([^:]+?)\\s*:\\s*(.*)$", RegexOption.DOT_MATCHES_ALL)
private val contextRegex = Regex("(?<!\\S)@(\\S+)(?!\\S)")
// `d:` (or rusabot's `daily:`): gone at the next day rollover.
private val TODAY_ONLY_PREFIXES = setOf("d", "daily")
// When a folder, checklist and project share a name, the first of these wins.
private val TARGETS = listOf(TaskType.FOLDER, TaskType.CHECKLIST, TaskType.PROJECT)
// "laundry > start wash > 50m > switch to dryer": two or more spaced arrows make an in-order project of the steps
// (one alone stays in the title: "Compare A > B"). A step after "&>" doesn't hold up the next one.
private val STEP_ARROW = Regex("\\s+(&?)>\\s+")

// Quick add with the names in it matched, the same on every device: "work: x" into the folder
// (or project) Work, "groceries: milk, eggs" as items into the checklist Groceries, "d: x" today
// only, "@home" a context. A name that matches nothing stays in the title ("Re: invoice").
// The task's parentId is set only by a prefix; callers fill in their default folder. "use packing" makes a list
// from the template Packing (`tasks` must hold the templates for that); after a colon, the rest is its title's
// end and dates, as quick add reads a task: "use packing: Lisbon -d fri" is "Packing: Lisbon", due Friday.
fun planQuickAdd(input: String, tasks: Collection<Task>, contexts: Collection<TaskContext>, now: Long, rolloverHour: Int): QuickAdd {
    fromTemplate(input.trim(), tasks, now)?.let { return it }
    val prefix = prefixRegex.matchEntire(input)
    val name = prefix?.groupValues?.get(1)
    val todayOnly = name?.lowercase() in TODAY_ONLY_PREFIXES
    val target = name?.takeUnless { todayOnly }?.let { n ->
        tasks.filter { it.type in TARGETS && !it.isComplete && !it.isTemplate && it.title.trim().equals(n, ignoreCase = true) }.minByOrNull { TARGETS.indexOf(it.type) }
    }
    val body = if (todayOnly || target != null) prefix!!.groupValues[2] else input
    if (target?.type == TaskType.CHECKLIST) return QuickAdd(task = null, items = splitItems(body), intoChecklist = target.id)

    val parts = body.split(STEP_ARROW)
    val alongside = STEP_ARROW.findAll(body).map { it.groupValues[1].isNotEmpty() }.toList()
    val steps = if (parts.size >= 3) parts.drop(1).zip(alongside) else emptyList()
    // Contexts only come from the title's part, not the note's.
    val (titlePart, notes) = QuickAddParser.splitNotes(if (steps.isEmpty()) body else parts[0])
    val (text, contextIds) = takeContexts(titlePart, contexts)
    val parsed = QuickAddParser.read(text, now)
    val task = parsed.task!!.copy(parentId = target?.id, expiresAt = if (todayOnly) nextRollover(now, rolloverHour) else null, notes = notes)
        .let { if (steps.isEmpty()) it else it.copy(type = TaskType.PROJECT, sequential = true) }
    return parsed.copy(task = task, contextIds = contextIds, steps = steps)
}

// "@home" naming a context comes out of the text as that context; any other "@word" stays ("Re: @Sam").
// Quick add's, and search's (parseSearch).
fun takeContexts(text: String, contexts: Collection<TaskContext>): Pair<String, Set<Long>> {
    val byName = contexts.associateBy { it.name.lowercase().replace(" ", "") }
    val ids = linkedSetOf<Long>()
    return contextRegex.replace(text) { m -> byName[m.groupValues[1].lowercase()]?.let { ids += it.id; "" } ?: m.value } to ids
}

private fun fromTemplate(input: String, tasks: Collection<Task>, now: Long): QuickAdd? {
    if (!input.startsWith("use ", ignoreCase = true)) return null
    val rest = input.substring(4).trim()
    // The longest template title it starts with, followed by its end or a colon.
    val template = templateRoots(tasks).sortedByDescending { it.title.length }.firstOrNull { t ->
        rest.startsWith(t.title.trim(), ignoreCase = true) && rest.substring(t.title.trim().length).let { it.isBlank() || it.trimStart().startsWith(":") }
    } ?: return null
    val after = rest.substring(template.title.trim().length).trimStart().removePrefix(":").trim()
    val parsed = after.takeIf { it.isNotEmpty() }?.let { QuickAddParser.read(it, now) }
    val title = parsed?.task?.title?.takeIf { it.isNotBlank() }?.let { "${template.title}: $it" } ?: template.title
    return QuickAdd(task = Task(title = title, startDate = parsed?.task?.startDate, dueDate = parsed?.task?.dueDate), fromTemplate = template.id, pin = parsed?.pin == true, focus = parsed?.focus == true)
}

// What quick add's Folder chip offers: folders, open projects (the task becomes a step) and open checklists
// (whose items the text then is).
fun quickAddTargets(tasks: Collection<Task>): List<Task> = tasks.filter {
    it.type == TaskType.FOLDER || (it.type in CHIP_LISTS && !it.isComplete && !it.isTemplate)
}
private val CHIP_LISTS = setOf(TaskType.PROJECT, TaskType.CHECKLIST)

// A checklist on the Folder chip: the text is its new items.
fun chipItems(text: String, chip: Task?): QuickAdd? =
    chip?.takeIf { it.type == TaskType.CHECKLIST }?.let { QuickAdd(task = null, items = splitItems(text), intoChecklist = it.id) }

// The type the text asks for ("wait …", "[a, b]", "a > b > c"), which quick add's Type chip shows until
// picked by hand. Also after a "work:" prefix, as planQuickAdd reads one.
fun typedType(text: String, now: Long): TaskType {
    val bodies = listOfNotNull(text, prefixRegex.matchEntire(text)?.groupValues?.get(2))
    return bodies.firstNotNullOfOrNull { body ->
        if (STEP_ARROW.findAll(body).count() >= 2) TaskType.PROJECT
        else QuickAddParser.read(body, now).task!!.type.takeIf { it != TaskType.TASK }
    } ?: TaskType.TASK
}

// Quick add's chips (the phone's, the top bar's, the web's Type) over what the text says: they win, except that
// a folder named in the text beats the Folder chip. `remind`: the Remind chip's reminder fields.
fun QuickAdd.withChips(star: Boolean, start: Long?, due: Long?, todayOnly: Boolean, folder: Task?, now: Long, rolloverHour: Int, type: TaskType? = null, remind: Task? = null): QuickAdd {
    val task = task ?: return this
    return copy(task = task.copy(
        type = type ?: task.type,
        isStarred = task.isStarred || star,
        startDate = start ?: task.startDate,
        dueDate = due ?: task.dueDate,
        remindAtStart = task.remindAtStart || (remind?.remindAtStart == true && (start ?: task.startDate) != null),
        reminderOffsetMinutes = remind?.reminderOffsetMinutes ?: task.reminderOffsetMinutes,
        remindAt = remind?.remindAt ?: task.remindAt,
        parentId = task.parentId ?: folder?.takeIf { it.type == TaskType.FOLDER || it.type == TaskType.PROJECT }?.id,
        expiresAt = if (todayOnly) nextRollover(now, rolloverHour) else task.expiresAt
    ))
}
