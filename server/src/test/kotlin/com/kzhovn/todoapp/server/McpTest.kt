package com.kzhovn.todoapp.server

import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.TaskType
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class McpTest {
    private val store = Store(File.createTempFile("todo", ".db").apply { deleteOnExit() }.path)
    private var now = 1_000_000_000_000L
    private val service = TaskService(store) { now }

    private suspend fun ApplicationTestBuilder.rpc(method: String, params: String = "{}", token: String = "mcp") =
        client.post("/mcp") {
            header("Authorization", "Bearer $token"); contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}""")
        }

    private suspend fun ApplicationTestBuilder.result(method: String, params: String = "{}"): JsonObject =
        Json.parseToJsonElement(rpc(method, params).bodyAsText()).jsonObject["result"]!!.jsonObject

    private suspend fun ApplicationTestBuilder.tool(name: String, args: String): Pair<String, Boolean> =
        result("tools/call", """{"name":"$name","arguments":$args}""").let {
            it["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content to it["isError"]!!.jsonPrimitive.boolean
        }

    @Test
    fun `mcp needs its own token and is off without one`() = testApplication {
        application { api(store, "secret", service, mcpToken = "mcp") }
        assertEquals(HttpStatusCode.Unauthorized, rpc("ping", token = "secret").status)
        assertEquals(HttpStatusCode.OK, rpc("ping").status)
        assertEquals(HttpStatusCode.MethodNotAllowed, client.get("/mcp") { header("Authorization", "Bearer mcp") }.status)
        val notification = client.post("/mcp") {
            header("Authorization", "Bearer mcp"); contentType(ContentType.Application.Json)
            setBody("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        }
        assertEquals(HttpStatusCode.Accepted, notification.status)
    }

    @Test
    fun `without a token there's no mcp`() = testApplication {
        application { api(store, "secret", service) }
        assertEquals(HttpStatusCode.NotFound, rpc("ping").status)
    }

    @Test
    fun `initialize, list the tools, add with quick add's marks, search and Doing`() = testApplication {
        application { api(store, "secret", service, mcpToken = "mcp") }
        assertEquals("2025-06-18", result("initialize", """{"protocolVersion":"2025-06-18"}""")["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("raspberry_add_task", "raspberry_search_tasks", "raspberry_list_doing"),
            result("tools/list")["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        )
        service.create(Task(type = TaskType.FOLDER, title = "Work"))

        val (added, failed) = tool("raspberry_add_task", """{"text":"work: send report -d tomorrow"}""")
        assertFalse(failed)
        val task = service.tasks().single { it.title == "send report" }
        assertNotNull(task.dueDate)
        assertTrue(added, "in Work" in added && "/tasks/${task.id}" in added)

        assertTrue(tool("raspberry_search_tasks", """{"query":"report"}""").first.startsWith("#${task.id} send report"))
        assertEquals("No tasks match.", tool("raspberry_search_tasks", """{"query":"passport"}""").first)
        service.toggleStar(task.id)
        assertTrue("send report" in tool("raspberry_list_doing", "{}").first)
    }

    @Test
    fun `past thirty adds in an hour an add needs confirming`() = testApplication {
        application { api(store, "secret", service, mcpToken = "mcp") }
        repeat(AddLimit.LIMIT) { assertFalse(tool("raspberry_add_task", """{"text":"task $it"}""").second) }
        val (refused, failed) = tool("raspberry_add_task", """{"text":"one more"}""")
        assertTrue(failed && "confirmed" in refused)
        assertFalse(tool("raspberry_add_task", """{"text":"one more","confirmed":true}""").second)
        now += 3_600_001L
        assertFalse(tool("raspberry_add_task", """{"text":"next hour"}""").second)
        assertEquals(AddLimit.LIMIT + 2, service.tasks().count { it.type == TaskType.TASK })
    }
}
