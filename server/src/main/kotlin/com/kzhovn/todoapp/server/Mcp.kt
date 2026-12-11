package com.kzhovn.todoapp.server

import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.SearchFilters
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.data.chipDate
import com.kzhovn.todoapp.data.nearestFolder
import com.kzhovn.todoapp.data.parseQuery
import com.kzhovn.todoapp.data.searchMatcher
import com.kzhovn.todoapp.sync.SyncJson
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.host
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// An MCP server for AI assistants (docs/superpowers/specs/2026-12-06-mcp-connector-design.md): Streamable HTTP,
// stateless, plain JSON answers and no SSE stream, so it's one POST per message. Hand-rolled: the subset is small
// and the SDK would pull newer Kotlin/Ktor.
fun Route.mcpRoutes(service: TaskService, hasToken: (RoutingContext) -> Boolean) {
    val adds = AddLimit(service::now)
    post("/mcp") {
        if (!hasToken(this)) return@post call.respond(HttpStatusCode.Unauthorized)
        val message = runCatching { SyncJson.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest)
        val id = message["id"] ?: return@post call.respond(HttpStatusCode.Accepted) // a notification
        val reply = runCatching { Mcp(service, adds, "https://${call.request.host()}").answer(message) }
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            reply.fold({ put("result", it) }, { e ->
                putJsonObject("error") { put("code", (e as? RpcError)?.code ?: -32603); put("message", e.message ?: "error") }
            })
        }
        call.respondText(body.toString(), ContentType.Application.Json)
    }
    // No server-sent stream and no sessions to end.
    get("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
    delete("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
}

class RpcError(val code: Int, message: String) : Exception(message)

// A runaway loop mustn't fill the list: past LIMIT adds an hour, an add needs `confirmed`.
class AddLimit(private val now: () -> Long) {
    private val times = ArrayDeque<Long>()
    @Synchronized fun allow(confirmed: Boolean): Boolean {
        val t = now()
        while (times.isNotEmpty() && times.first() <= t - HOUR) times.removeFirst()
        if (times.size >= LIMIT && !confirmed) return false
        times.addLast(t)
        return true
    }
    companion object { const val LIMIT = 30; private const val HOUR = 3_600_000L }
}

private class Mcp(private val service: TaskService, private val adds: AddLimit, private val site: String) {
    fun answer(message: JsonObject): JsonElement {
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        return when (message["method"]?.jsonPrimitive?.contentOrNull) {
            "initialize" -> buildJsonObject {
                val asked = params["protocolVersion"]?.jsonPrimitive?.contentOrNull
                put("protocolVersion", asked?.takeIf { it in VERSIONS } ?: VERSIONS.first())
                putJsonObject("capabilities") { putJsonObject("tools") {} }
                putJsonObject("serverInfo") { put("name", "raspberry"); put("title", "Raspberry"); put("version", "1") }
                put("instructions", INSTRUCTIONS)
            }
            "ping" -> JsonObject(emptyMap())
            "tools/list" -> buildJsonObject { put("tools", TOOLS) }
            "tools/call" -> call(params)
            else -> throw RpcError(-32601, "Method not found")
        }
    }

    private fun call(params: JsonObject): JsonElement {
        val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        fun arg(name: String) = args[name]?.jsonPrimitive?.contentOrNull.orEmpty()
        val (text, isError) = when (params["name"]?.jsonPrimitive?.contentOrNull) {
            "raspberry_add_task" -> add(arg("text"), args["confirmed"]?.jsonPrimitive?.booleanOrNull == true)
            "raspberry_search_tasks" -> rows(search(arg("query")), "No tasks match.") to false
            "raspberry_list_doing" -> rows(service.doing(), "Doing is empty.") to false
            else -> throw RpcError(-32602, "Unknown tool")
        }
        return buildJsonObject {
            putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", text) }) }
            put("isError", isError)
        }
    }

    private fun add(text: String, confirmed: Boolean): Pair<String, Boolean> {
        if (text.isBlank()) return "Nothing to add: the text is empty." to true
        if (!adds.allow(confirmed)) return ("Not added: that's over ${AddLimit.LIMIT} adds in the last hour. Ask Kira whether " +
            "to go on; if she says yes, call again with confirmed=true.") to true
        val task = service.addTyped(text) ?: return "Added, but not as a single task (quick add read it as checklist items)." to false
        return "Added: ${row(task)}\n$site/tasks/${task.id}" to false
    }

    private fun search(text: String): List<Task> {
        val all = service.tasks()
        val query = parseQuery(text, all.filter { it.type == TaskType.FOLDER || it.type == TaskType.PROJECT }, service.contexts(), service.now())
        val dues = service.dueDates()
        val matches = searchMatcher(all, service.contextIdsByTask(), query, SearchFilters(), dues::at, service.now()) { service.active().map { it.id }.toSet() }
        return all.filter { it.type != TaskType.FOLDER && it.type != TaskType.EVENT && matches(it) }
    }

    private fun rows(tasks: List<Task>, none: String): String {
        if (tasks.isEmpty()) return none
        val shown = tasks.take(MAX_ROWS).joinToString("\n") { row(it) }
        return if (tasks.size > MAX_ROWS) "$shown\n… and ${tasks.size - MAX_ROWS} more; narrow the search." else shown
    }

    private val byId by lazy { service.tasks().associateBy { it.id } }
    private val dues by lazy { service.dueDates() }

    private fun row(task: Task) = buildList {
        add("#${task.id} ${task.title}")
        nearestFolder(task, byId)?.let { add("in ${it.title}") }
        dues.at(task)?.let { add("due ${chipDate(it)}") }
        if (task.isStarred) add("starred")
        if (task.isHighPriority) add("high priority")
        if (task.isMaybe) add("maybe")
        if (task.isComplete) add("done")
    }.joinToString(" · ")

    companion object {
        const val MAX_ROWS = 30
        val VERSIONS = listOf("2025-06-18", "2025-11-25", "2025-03-26")

        private const val INSTRUCTIONS = "Raspberry is Kira's personal todo list. Add to it only when she asks for her " +
            "todo list, her tasks or Raspberry, or asks to be reminded to do something herself. A backlog, BACKLOG.md, an " +
            "issue tracker, a project's TODO file, notes or memory are not Raspberry; if unsure, ask her first."

        private fun syntax(lines: List<Pair<String, String>>) = lines.joinToString("\n") { (mark, meaning) -> "  $mark: $meaning" }

        private fun tool(name: String, title: String, description: String, readOnly: Boolean, props: Map<String, Pair<String, String>>, required: List<String>) =
            buildJsonObject {
                put("name", name); put("title", title); put("description", description)
                putJsonObject("inputSchema") {
                    put("type", "object")
                    putJsonObject("properties") {
                        props.forEach { (p, typeAndDoc) -> putJsonObject(p) { put("type", typeAndDoc.first); put("description", typeAndDoc.second) } }
                    }
                    putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
                }
                putJsonObject("annotations") {
                    put("readOnlyHint", readOnly); put("destructiveHint", false); put("openWorldHint", false)
                }
            }

        val TOOLS = buildJsonArray {
            add(tool(
                "raspberry_add_task", "Add to Raspberry (Kira's personal todo list)",
                "Adds one task to Kira's personal todo list. $INSTRUCTIONS\nThe text is quick add syntax: a title with " +
                    "optional marks. Write dates and folders as marks rather than in words.\n${syntax(Labels.QUICK_ADD_SYNTAX)}",
                readOnly = false,
                mapOf(
                    "text" to ("string" to "The task in quick add syntax, e.g. \"work: send the report -d fri\"."),
                    "confirmed" to ("boolean" to "Only after Kira has said yes to going past the hourly limit."),
                ),
                listOf("text"),
            ))
            add(tool(
                "raspberry_search_tasks", "Search Raspberry",
                "Finds tasks in Kira's personal todo list (open ones, unless the query says done). The query is the app's " +
                    "search syntax:\n${syntax(Labels.SEARCH_SYNTAX)}",
                readOnly = true,
                mapOf("query" to ("string" to "Words and filters, e.g. \"passport\" or \"work: -d week\".")),
                listOf("query"),
            ))
            add(tool(
                "raspberry_list_doing", "Raspberry's Doing list",
                "Kira's Doing list: what she should do now (starred, or due within a day).",
                readOnly = true, emptyMap(), emptyList(),
            ))
        }
    }
}
