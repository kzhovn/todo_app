package com.kzhovn.todoapp.data

import com.kzhovn.todoapp.quickadd.takeContexts

// Narrowing kept apart from the typed search (SearchQuery): folder mode's folder, and the @ context filter
// (a context, or NO_CONTEXT for tasks without one, their own or inherited).
data class SearchFilters(val folderId: Long? = null, val contextId: Long? = null) {
    companion object { const val NO_CONTEXT = -1L }
}

// Search typed with quick add's "@home": a context's name comes out of the text as that context (the last
// one, if several).
fun parseSearch(text: String, contexts: Collection<TaskContext>): Pair<String, Long?> =
    takeContexts(text, contexts).let { (rest, ids) -> rest.trim().replace(Regex("\\s+"), " ") to ids.lastOrNull() }

// The line of a task's notes a search's words matched, shown under its title in the searched list; null when the
// title has them all (it says enough) or the notes have none.
fun notesMatch(task: Task, words: List<String>): String? {
    val ws = words.map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() } ?: return null
    if (ws.all { task.title.contains(it, ignoreCase = true) }) return null
    val (line, q) = task.notes?.lines()?.firstNotNullOfOrNull { l -> ws.firstOrNull { l.contains(it, ignoreCase = true) }?.let { l.trim() to it } } ?: return null
    // A long line is cut to the part around the match.
    val at = line.indexOf(q, ignoreCase = true)
    val start = (at - 40).coerceAtLeast(0).let { s -> line.lastIndexOf(' ', s).takeIf { it in 1 until at }?.plus(1) ?: s }
    val end = (at + q.length + 60).coerceAtMost(line.length).let { e -> line.indexOf(' ', e).takeIf { it > 0 } ?: line.length }
    return (if (start > 0) "…" else "") + line.substring(start, end) + (if (end < line.length) "…" else "")
}

// Search, shared by the app and the server: the typed query (SearchQuery), then the filters. A folder filter takes
// everything under the folder, subfolders included; a context filter goes by the contexts a task has or inherits,
// as Active does. `activeIds`: the tasks in Active now, worked out only if the query asks.
fun searchMatcher(
    all: Collection<Task>, contextsByTaskId: Map<Long, Set<Long>>, query: SearchQuery, filters: SearchFilters,
    dueOf: (Task) -> Long?, now: Long, activeIds: () -> Set<Long>
): (Task) -> Boolean {
    val byId = all.associateBy { it.id }
    val active by lazy(LazyThreadSafetyMode.NONE, activeIds)
    val env = SearchEnv(byId, contextsByTaskId, dueOf, now) { active }
    return { t ->
        !t.type.isContainer && !t.type.isHidden && query.matches(t, env) &&
            filters.folderId.let { it == null || isUnder(t, it, byId) } &&
            filters.contextId.let { c ->
                c == null || resolveEffective(t, byId, contextsByTaskId).effectiveContextIds.let { if (c == SearchFilters.NO_CONTEXT) it.isEmpty() else c in it }
            }
    }
}

// The All tree cut down to what a search kept (1A): those tasks, and the folders and tasks above them.
fun pruneTree(nodes: List<OutlinerNode>, keep: Set<Long>): List<OutlinerNode> = nodes.mapNotNull { node ->
    val children = pruneTree(node.children, keep)
    if (node.task.id !in keep && children.isEmpty()) null
    else when (node) {
        is OutlinerNode.FolderNode -> node.copy(children = children)
        is OutlinerNode.TaskNode -> node.copy(children = children)
    }
}
