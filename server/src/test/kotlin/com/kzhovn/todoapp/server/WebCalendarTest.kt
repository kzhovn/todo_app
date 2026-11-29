package com.kzhovn.todoapp.server

import io.ktor.http.HttpStatusCode
import com.kzhovn.todoapp.data.CalendarData
import com.kzhovn.todoapp.data.CalendarEvent
import com.kzhovn.todoapp.data.CalendarInfo
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.startLinkText
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLEncoder

// Google Calendar on the web: Doing's lines, the event sheet's add, linking from Related and the date pills, a cancel.
class WebCalendarTest {
    private val store = Store(File.createTempFile("web", ".db").apply { deleteOnExit() }.path)
    // Noon, so the events a few hours either side stay on today's Doing whenever the tests run.
    private var now = java.time.LocalDate.now().atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val service = TaskService(store) { now }
    private val hour = 3_600_000L
    private val meeting = CalendarEvent("p/m1", "p", "Team meeting", now - hour, now + hour)
    private val party = CalendarEvent("e/p1", "e", "Maya's party", now + 3 * hour, now + 5 * hour)
    private val data = CalendarData(listOf(CalendarInfo("p", "Personal", "#7986CB"), CalendarInfo("e", "Events")), listOf(meeting, party), from = now - 24 * hour, to = now + 240 * hour)
    private fun web(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { api(store, "token", service, webEnabled = true) }
        block()
    }
    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

    @Test
    fun `a task's date dragged to another day moves by whole days, keeping its time, and only its own dates move`() = web {
        val today = java.time.LocalDate.now()
        val due = today.atTime(17, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val task = service.create(Task(title = "Book train", dueDate = due))
        val feed = client.get("/calendar/events?start=$today&end=${today.plusDays(7)}").bodyAsText()
        assertTrue(feed.contains("\"kind\":\"DUE\"") && feed.contains("\"startEditable\":true"))
        val moved = client.post("/calendar/move?task=${task.id}&kind=DUE&day=${today.plusDays(3)}")
        assertEquals(HttpStatusCode.NoContent, moved.status)
        assertEquals(today.plusDays(3).atTime(17, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), service.get(task.id)!!.dueDate)
        // No start of its own: nothing to move.
        assertEquals(HttpStatusCode.BadRequest, client.post("/calendar/move?task=${task.id}&kind=START&day=$today").status)
    }

    @Test
    fun `doing shows what's on, the sheet adds before and after, related links an event, and a row's After links it`() = web {
        service.setCalendar(data)
        val doing = client.get("/doing").bodyAsText()
        assertTrue(doing.contains("Team meeting") && doing.contains("Maya"))

        client.submitForm("/event/add?id=${enc(party.id)}&mode=DOING", parameters { append("text", "Buy a gift"); append("kind", "before") })
        client.submitForm("/event/add?id=${enc(party.id)}&mode=DOING", parameters { append("text", "Thank-you note"); append("kind", "after") })
        val sheet = client.get("/event?id=${enc(party.id)}&mode=DOING").bodyAsText().substringAfter("event-sheet")
        assertTrue(sheet.indexOf("Buy a gift") in sheet.indexOf("Before it")..sheet.indexOf("After it"))
        assertTrue(sheet.indexOf("Thank-you note") > sheet.indexOf("After it"))
        // An existing task, as the editor's field suggests it; already before it, the gift isn't offered after.
        val cake = service.create(Task(title = "Bake a cake"))
        assertTrue(client.get("/event/suggest?id=${enc(party.id)}&kind=before&text=cake").bodyAsText().contains("value=\"${cake.id}\""))
        assertFalse(client.get("/event/suggest?id=${enc(party.id)}&kind=after&text=gift").bodyAsText().contains("Buy a gift"))
        client.submitForm("/event/add?id=${enc(party.id)}&mode=DOING", parameters { append("existing", cake.id.toString()); append("kind", "before") })
        assertEquals(party.start, service.dueDates().at(service.get(cake.id)!!))

        val notes = service.create(Task(title = "Write up notes"))
        assertTrue(client.get("/tasks/${notes.id}/related/suggest?kind=prerequisite&text=team").bodyAsText().contains("value=\"p/m1\""))
        client.submitForm("/tasks/${notes.id}/related?mode=ALL", parameters { append("kind", "prerequisite"); append("event", meeting.id) })
        assertEquals("Team meeting", service.dependsOn(notes.id).single().let(service::get)?.title)
        assertTrue(service.active().none { it.id == notes.id })

        // A row's "After…" links it to the event, rather than copying its end time.
        val dryCleaning = service.create(Task(title = "Dry cleaning"))
        assertTrue(client.get("/tasks/${dryCleaning.id}/snooze-events?mode=DOING").bodyAsText().contains("Maya"))
        client.post("/tasks/${dryCleaning.id}/link-event?event=${enc(party.id)}&mode=DOING")
        assertEquals(Labels.afterLink(party.title), service.dependsOn(dryCleaning.id).mapNotNull(service::get).let(::startLinkText))
        assertNull(service.get(dryCleaning.id)!!.startDate)
    }

    @Test
    fun `start and due link from their pills, a date set by hand unlinks, and the pill's x unlinks`() = web {
        service.setCalendar(data)
        val gift = service.create(Task(title = "Buy a gift", startDate = 1L))
        // Due "Before…" the party: offered as an event still to start, linked, and the pill swapped in.
        assertTrue(client.get("/tasks/${gift.id}/date-link/suggest?side=due&q=maya").bodyAsText().contains("event=${enc(party.id)}"))
        val linked = client.post("/tasks/${gift.id}/date-link?side=due&event=${enc(party.id)}&mode=ALL").bodyAsText()
        assertTrue(linked.contains("id=\"pill-due\"") && linked.contains("Before Maya"))
        assertEquals(party.start, service.dueDates().at(service.get(gift.id)!!))
        // Start "After…" a task: it's a prerequisite, and the start date set before goes.
        val wrap = service.create(Task(title = "Wrap it"))
        client.post("/tasks/${gift.id}/date-link?side=start&existing=${wrap.id}&mode=ALL")
        assertEquals(setOf(wrap.id), service.dependsOn(gift.id))
        assertNull(service.get(gift.id)!!.startDate)
        // A start date by hand replaces the link; the pill's ✕ unlinks Due.
        service.edit(service.get(gift.id)!!.copy(startDate = 2L), emptySet(), service.dependsOn(gift.id))
        assertEquals(emptySet<Long>(), service.dependsOn(gift.id))
        client.post("/tasks/${gift.id}/date-unlink?side=due&mode=ALL")
        assertNull(service.dueDates().at(service.get(gift.id)!!))
    }

    @Test
    fun `a cancelled event shows in doing, and deleting its tasks can be undone`() = web {
        service.setCalendar(data)
        val gift = service.create(Task(title = "Buy a gift"))
        service.linkEvent(gift.id, party.id, before = true)
        service.setCalendar(data.copy(events = listOf(meeting)))
        val item = service.tasks().single { it.type == TaskType.EVENT }
        assertTrue(client.get("/doing").bodyAsText().contains("Cancelled"))
        val response = client.post("/event-item/${item.id}/delete?mode=DOING").bodyAsText()
        assertEquals(emptyList<Task>(), service.tasks())
        val at = Regex("restore\\?at=(\\d+)").find(response)!!.groupValues[1]
        client.post("/event-item/restore?at=$at&mode=DOING")
        assertEquals(setOf("Buy a gift", "Maya's party"), service.tasks().map { it.title }.toSet())
    }
}
