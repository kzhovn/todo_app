package com.kzhovn.todoapp.data

import com.kzhovn.todoapp.quickadd.QuickAddParser
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

// Search's filters, typed in quick add's own marks (and what the filter chips type): `*` starred, `!` high, `?` maybe,
// `active`, `done`, `-d today` / `-d fri` (due that day), `-d <fri` (due by it), `-d overdue`, `-d week`, `-d any`,
// `-d none`, `work:` (in that folder or project, names without spaces as contexts are typed), `-@work` (not in that
// context). Words are AND'ed; `OR`, `AND` and brackets group; `-` before any of them is "not". Anything else is
// searched for in titles and notes. A plain "@home" is the context filter (parseSearch takes it out first).
sealed interface SearchTerm {
    data class Word(val text: String) : SearchTerm
    data class Mark(val mark: FilterMark) : SearchTerm
    data class Due(val kind: DueKind, val day: LocalDate? = null) : SearchTerm
    data class InFolder(val id: Long) : SearchTerm
    data class InContext(val id: Long) : SearchTerm
    data class Not(val term: SearchTerm) : SearchTerm
    data class All(val terms: List<SearchTerm>) : SearchTerm
    data class AnyOf(val terms: List<SearchTerm>) : SearchTerm
}

enum class FilterMark(val token: String) { ACTIVE("active"), STARRED("*"), HIGH("!"), MAYBE("?"), DONE("done") }
enum class DueKind { ON, BY, AFTER, ANY, NONE, OVERDUE, WEEK }

// What a search needs to know beyond the task: the tasks in Active now (only asked for when a search says
// "active"), and the due date a row shows (its own, an ancestor's, or a waiting task's).
class SearchEnv(val byId: Map<Long, Task>, val contextsByTaskId: Map<Long, Set<Long>>, val dueOf: (Task) -> Long?, val now: Long, val activeIds: () -> Set<Long>)

class SearchQuery(val term: SearchTerm) {
    // Its plain words, for showing the line of a note that matched.
    val words: List<String> = collect(term) { (it as? SearchTerm.Word)?.text }
    // Completed tasks only show when it asks about them.
    val includesDone: Boolean = collect(term) { (it as? SearchTerm.Mark)?.takeIf { m -> m.mark == FilterMark.DONE } }.isNotEmpty()
    // Whether it says "active", so a client works out Active only then.
    val needsActive: Boolean = collect(term) { (it as? SearchTerm.Mark)?.takeIf { m -> m.mark == FilterMark.ACTIVE } }.isNotEmpty()

    fun matches(task: Task, env: SearchEnv): Boolean = (includesDone || !task.isComplete) && test(term, task, env)

    private fun test(term: SearchTerm, t: Task, env: SearchEnv): Boolean = when (term) {
        is SearchTerm.All -> term.terms.all { test(it, t, env) }
        is SearchTerm.AnyOf -> term.terms.any { test(it, t, env) }
        is SearchTerm.Not -> !test(term.term, t, env)
        is SearchTerm.Word -> t.title.contains(term.text, ignoreCase = true) || t.notes?.contains(term.text, ignoreCase = true) == true
        is SearchTerm.Mark -> when (term.mark) {
            FilterMark.ACTIVE -> t.id in env.activeIds()
            FilterMark.STARRED -> t.isStarred
            FilterMark.HIGH -> t.isHighPriority
            FilterMark.MAYBE -> t.isMaybe
            FilterMark.DONE -> t.isComplete
        }
        is SearchTerm.InFolder -> isUnder(t, term.id, env.byId)
        is SearchTerm.InContext -> term.id in resolveEffective(t, env.byId, env.contextsByTaskId).effectiveContextIds
        is SearchTerm.Due -> dueMatches(term, env.dueOf(t), env.now)
    }

    private fun dueMatches(term: SearchTerm.Due, due: Long?, now: Long): Boolean {
        if (term.kind == DueKind.NONE) return due == null
        due ?: return false
        val today = localDay(now)
        return when (term.kind) {
            DueKind.ANY -> true
            DueKind.OVERDUE -> dueStatus(due, now) == DueStatus.OVERDUE
            DueKind.WEEK -> due < dayStart(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusDays(1))
            DueKind.ON -> localDay(due) == term.day
            DueKind.BY -> due < dayStart(term.day!!.plusDays(1))
            DueKind.AFTER -> due >= dayStart(term.day!!.plusDays(1))
            DueKind.NONE -> false
        }
    }

    private fun <T> collect(term: SearchTerm, pick: (SearchTerm) -> T?): List<T> = when (term) {
        is SearchTerm.All -> term.terms.flatMap { collect(it, pick) }
        is SearchTerm.AnyOf -> term.terms.flatMap { collect(it, pick) }
        is SearchTerm.Not -> collect(term.term, pick)
        else -> listOfNotNull(pick(term))
    }
}

// A search's tokens with where each sits in the text, so a chip can take out exactly what it typed.
data class SearchToken(val text: String, val range: IntRange)

private val TOKEN = Regex("\"[^\"]*\"?|[()]|[^\\s()]+")
private val DUE_WORDS = mapOf("any" to DueKind.ANY, "none" to DueKind.NONE, "overdue" to DueKind.OVERDUE, "week" to DueKind.WEEK)

fun searchTokens(text: String): List<SearchToken> = TOKEN.findAll(text).map { SearchToken(it.value, it.range) }.toList()

// `folders`: what "name:" can mean (folders and projects); `contexts`: what "@name" can.
fun parseQuery(text: String, folders: Collection<Task>, contexts: Collection<TaskContext>, now: Long): SearchQuery =
    SearchQuery(QueryParser(searchTokens(text).map { it.text }, folders, contexts, now).all())

private class QueryParser(val tokens: List<String>, folders: Collection<Task>, contexts: Collection<TaskContext>, val now: Long) {
    var at = 0
    val folderByName = folders.associateBy { it.title.lowercase().replace(" ", "") }
    val contextByName = contexts.associateBy { it.name.lowercase().replace(" ", "") }

    // The whole search; a stray ")" is skipped rather than ending it early.
    fun all(): SearchTerm {
        val parts = mutableListOf<SearchTerm>()
        while (at < tokens.size) expr().let { if (it is SearchTerm.All) parts += it.terms else parts += it }
        return SearchTerm.All(parts)
    }

    // Up to a closing ")": AND'ed runs, split by OR.
    fun expr(): SearchTerm {
        val alternatives = mutableListOf<SearchTerm>()
        var run = mutableListOf<SearchTerm>()
        while (at < tokens.size) {
            when (tokens[at]) {
                ")" -> { at++; break }
                "OR" -> { at++; alternatives += SearchTerm.All(run); run = mutableListOf() }
                "AND" -> at++
                else -> run += unary()
            }
        }
        alternatives += SearchTerm.All(run)
        return alternatives.singleOrNull() ?: SearchTerm.AnyOf(alternatives)
    }

    fun unary(): SearchTerm {
        val t = tokens[at++]
        return when {
            t == "(" -> expr()
            t == "-" && tokens.getOrNull(at) == "(" -> { at++; SearchTerm.Not(expr()) }
            t.length > 1 && t.startsWith("-") && t != "-d" -> SearchTerm.Not(atom(t.drop(1)))
            else -> atom(t)
        }
    }

    fun atom(token: String): SearchTerm {
        FilterMark.entries.firstOrNull { it.token == token.lowercase() }?.let { return SearchTerm.Mark(it) }
        if (token == "-d") return due()
        if (token.length > 1 && token.endsWith(":")) folderByName[token.dropLast(1).lowercase()]?.let { return SearchTerm.InFolder(it.id) }
        if (token.startsWith("@")) contextByName[token.drop(1).lowercase()]?.let { return SearchTerm.InContext(it.id) }
        return SearchTerm.Word(token.trim('"'))
    }

    // "-d" then a date of up to three words ("next week"), with "<" (by) or ">" (after) before it.
    fun due(): SearchTerm {
        val first = tokens.getOrNull(at) ?: return SearchTerm.Word("-d")
        DUE_WORDS[first.lowercase()]?.let { at++; return SearchTerm.Due(it) }
        val (kind, lead) = when (first.firstOrNull()) { '<' -> DueKind.BY to 1; '>' -> DueKind.AFTER to 1; else -> DueKind.ON to 0 }
        for (n in 3 downTo 1) {
            if (at + n > tokens.size) continue
            val phrase = tokens.subList(at, at + n).joinToString(" ").substring(lead)
            QuickAddParser.dateOf(phrase, now)?.let { at += n; return SearchTerm.Due(kind, localDay(it)) }
        }
        return SearchTerm.Word("-d")
    }
}
