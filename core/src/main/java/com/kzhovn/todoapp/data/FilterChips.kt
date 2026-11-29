package com.kzhovn.todoapp.data

// The chips over All and Active: each types its word into the search box (SearchQuery), and a long press (a
// right-click on the web) its "not". Active leaves out what can't be there (active, done, maybes).
enum class ChipState { OFF, ON, NOT }

fun filterMarks(onAll: Boolean): List<FilterMark> =
    if (onAll) FilterMark.entries.toList() else listOf(FilterMark.STARRED, FilterMark.HIGH)

fun markLabel(mark: FilterMark): String = when (mark) {
    FilterMark.ACTIVE -> Labels.ACTIVE
    FilterMark.STARRED -> "★ " + Labels.STARRED
    FilterMark.HIGH -> "! " + Labels.HIGH
    FilterMark.MAYBE -> "? " + Labels.MAYBE
    FilterMark.DONE -> Labels.DONE_FILTER
}

fun chipState(text: String, word: String): ChipState = searchTokens(text).map { it.text.lowercase() }.let { tokens ->
    when { word in tokens -> ChipState.ON; "-$word" in tokens -> ChipState.NOT; else -> ChipState.OFF }
}

// Tapped: its word in or out; held: its "not" in or out. Either takes out the other.
fun toggleChip(text: String, word: String, not: Boolean): String {
    val was = chipState(text, word)
    val cleared = without(text) { it.lowercase() == word || it.lowercase() == "-$word" }
    val wanted = if (not) ChipState.NOT else ChipState.ON
    return if (was == wanted) cleared else join(cleared, if (not) "-$word" else word)
}

// Due ▾'s choices: what "-d …" each types.
val DUE_FILTERS = listOf(Labels.DUE_OVERDUE to "overdue", Labels.TODAY to "today", Labels.THIS_WEEK to "week", Labels.HAS_DUE to "any", Labels.NO_DUE_DATE to "none")

// The Due ▾ choice the box holds (its word), or null.
fun dueFilter(text: String): String? = searchTokens(text).map { it.text.lowercase() }.zipWithNext().firstOrNull { (a, b) -> a == "-d" && DUE_FILTERS.any { it.second == b } }?.second

// A Due ▾ choice in place of any other (null: none).
fun setDueFilter(text: String, word: String?): String {
    val tokens = searchTokens(text)
    val drop = tokens.indices.filter { i -> tokens[i].text == "-d" && DUE_FILTERS.any { it.second == tokens.getOrNull(i + 1)?.text?.lowercase() } }.flatMap { listOf(it, it + 1) }.toSet()
    val cleared = tokens.filterIndexed { i, _ -> i !in drop }.joinToString(" ") { it.text }
    return word?.let { join(cleared, "-d $it") } ?: cleared
}

// Folder ▾: a folder's word ("homerepairs:", as contexts are typed without spaces), and the one the box holds.
fun folderWord(folder: Task): String = folder.title.lowercase().replace(" ", "") + ":"

fun folderFilter(text: String, folders: Collection<Task>): Task? =
    searchTokens(text).firstNotNullOfOrNull { t -> folders.firstOrNull { folderWord(it) == t.text.lowercase() } }

fun setFolderFilter(text: String, folder: Task?, folders: Collection<Task>): String {
    val words = folders.map(::folderWord).toSet()
    val cleared = without(text) { it.lowercase() in words }
    return folder?.let { join(cleared, folderWord(it)) } ?: cleared
}

private fun without(text: String, drop: (String) -> Boolean) = searchTokens(text).filterNot { drop(it.text) }.joinToString(" ") { it.text }
private fun join(text: String, word: String) = listOf(text, word).filter { it.isNotBlank() }.joinToString(" ")
