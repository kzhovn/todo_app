package com.kzhovn.todoapp.server

import io.ktor.http.encodeURLParameter
import com.kzhovn.todoapp.sync.SyncRequest
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.HeldRange
import com.kzhovn.todoapp.data.rangeText
import com.kzhovn.todoapp.data.TaskContext
import com.kzhovn.todoapp.data.ContextType
import com.kzhovn.todoapp.data.DAY_MS
import com.kzhovn.todoapp.data.RecurrenceType
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.checklistItems
import com.kzhovn.todoapp.data.TaskType
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WebTest {
    private val store = Store(File.createTempFile("web", ".db").apply { deleteOnExit() }.path)
    private val service = TaskService(store)
    private fun web(enabled: Boolean = true, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { api(store, "token", service, webEnabled = enabled) }
        block()
    }

    @Test
    fun `pages exist only when enabled, and every response carries the security headers`() {
        web {
            val doing = client.get("/doing")
            assertEquals(HttpStatusCode.OK, doing.status)
            assertTrue(doing.headers["Content-Security-Policy"]!!.contains("frame-ancestors 'none'"))
            assertEquals(HttpStatusCode.OK, client.get("/static/htmx/htmx.min.js").status)
        }
        web(enabled = false) {
            assertEquals(HttpStatusCode.NotFound, client.get("/doing").status)
            assertEquals(HttpStatusCode.Unauthorized, client.post("/sync").status)
        }
    }

    @Test
    fun `quick add lands in Personal, and completing shows an undo toast`() = web {
        val personal = service.create(Task(type = TaskType.FOLDER, title = "Personal"))

        client.submitForm("/quickadd", parameters { append("text", "buy milk due today"); append("mode", "DOING") })
        val milk = service.tasks().single { it.title == "buy milk" }
        assertEquals(personal.id, milk.parentId)

        val response = client.post("/tasks/${milk.id}/complete?mode=DOING").bodyAsText()
        assertTrue(service.get(milk.id)!!.isComplete)
        assertTrue(response.contains("Undo"))

        client.post("/tasks/${milk.id}/uncomplete?mode=DOING")
        assertFalse(service.get(milk.id)!!.isComplete)
    }

    @Test
    fun `projects render without a checkbox, subtasks with a marker`() = web {
        val project = service.create(Task(type = TaskType.PROJECT, title = "Wool coat"))
        service.create(Task(title = "Cut fabric", parentId = project.id, isStarred = true))
        val all = client.get("/all").bodyAsText()
        val title = all.indexOf("Wool coat")
        val projectRow = all.substring(all.lastIndexOf("class=\"row", title), title)
        assertTrue(projectRow.contains("class=\"project\""))
        assertFalse(projectRow.contains("class=\"check"))
        val doing = client.get("/doing").bodyAsText()
        assertTrue(doing.contains("href=\"/tasks/${project.id}?mode=DOING\" class=\"parent\""))
        assertTrue(doing.contains(">Wool coat: </a>"))
    }

    @Test
    fun `a template stays out of the lists, makes lists, and takes back what's chosen`() = web {
        service.quickAdd("packing [passport, socks]", fromDoing = false)
        val packing = service.tasks().single { it.type == TaskType.CHECKLIST }
        client.post("/tasks/${packing.id}/save-template")
        val template = service.templates().single()
        assertTrue(service.tasks().none { it.isTemplate }) // not in any list
        assertFalse(client.get("/all").bodyAsText().contains("/tasks/${template.id}?"))
        assertTrue(client.get("/templates").bodyAsText().contains(">packing<"))

        client.post("/templates/${template.id}/use")
        val list = service.tasks().single { it.fromTemplateId == template.id }
        service.addItems(list.id, "rain jacket")
        val review = client.get("/tasks/${list.id}/update-template").bodyAsText()
        assertTrue(review.contains("rain jacket") && review.contains("added"))
        val jacket = service.tasks().single { it.title == "rain jacket" }
        client.submitForm("/tasks/${list.id}/update-template", parameters { append("chosen", "add-${jacket.id}") })
        assertEquals(setOf("passport", "socks", "rain jacket"), checklistItems(template.id, service.everything()).map { it.title }.toSet())
        assertTrue(client.get("/tasks/${list.id}/update-template").bodyAsText().contains(Labels.TEMPLATE_UNCHANGED))
    }

    @Test
    fun `use in quick add makes a list from the template`() = web {
        service.quickAdd("packing [passport]", fromDoing = false)
        service.saveAsTemplate(service.tasks().single { it.type == TaskType.CHECKLIST }.id)
        val made = service.quickAdd("use packing: Lisbon", fromDoing = false)!!
        assertEquals("packing: Lisbon", made.title)
        assertEquals(listOf("passport"), checklistItems(made.id, service.tasks()).map { it.title })
    }

    @Test
    fun `the calendar shows due dates, a chip adds starts, and a picked day's quick add is due that day`() = web {
        val today = java.time.LocalDate.now()
        service.create(Task(title = "Renew passport", dueDate = com.kzhovn.todoapp.data.dayStart(today.plusDays(1))))
        // Today: the agenda shows the rest of this month only, so a later day falls out of it near a month's end.
        service.create(Task(title = "Plan trip", startDate = com.kzhovn.todoapp.data.dayStart(today)))
        assertEquals(HttpStatusCode.OK, client.get("/calendar").status)
        assertEquals(HttpStatusCode.OK, client.get("/static/fullcalendar/index.global.min.js").status)
        val range = "start=${today.minusDays(7)}&end=${today.plusDays(30)}"
        val events = client.get("/calendar/events?$range").bodyAsText()
        assertTrue(events.contains("Renew passport"))
        assertFalse(events.contains("Plan trip"))

        val flipped = client.post("/calendar/kind/start?mode=CALENDAR")
        val cookie = flipped.headers[HttpHeaders.SetCookie]!!.substringBefore(';')
        assertTrue(flipped.bodyAsText().let { it.contains(">Plan trip<") && it.contains(" · starts<") })
        assertTrue(client.get("/calendar/events?$range") { header(HttpHeaders.Cookie, cookie) }.bodyAsText().contains("Plan trip"))

        val day = today.plusDays(3)
        val picked = client.get("/list/calendar?day=$day").bodyAsText()
        assertTrue(picked.contains(Labels.NOTHING_THAT_DAY))
        client.submitForm("/calendar/add?day=$day&mode=CALENDAR", parameters { append("text", "Pay deposit") })
        assertEquals(day, com.kzhovn.todoapp.data.localDay(service.tasks().single { it.title == "Pay deposit" }.dueDate!!))
    }

    @Test
    fun `the All tree hides completed tasks as the phone does`() = web {
        val done = service.create(Task(title = "Old milestone"))
        service.create(Task(title = "Next step", parentId = done.id))
        val list = service.create(Task(type = TaskType.CHECKLIST, title = "Packing"))
        service.complete(done.id)
        service.completeChecklist(list.id, moveUncheckedToNewList = false)
        val all = client.get("/list/all").bodyAsText()
        assertFalse(all.contains(">Old milestone<"))
        assertTrue(all.contains(">Next step<")) // its open subtask moves up
        assertFalse(all.contains(">Packing<"))
    }

    @Test
    fun `delete offers undo`() = web {
        val task = service.create(Task(title = "Oops"))
        val noRedirects = createClient { followRedirects = false }
        val location = noRedirects.post("/tasks/${task.id}/delete?mode=ACTIVE").headers["Location"]!!
        assertEquals(null, service.get(task.id))
        assertTrue(client.get(location).bodyAsText().contains("Deleted “Oops”"))
        client.post("/tasks/${task.id}/restore?mode=ACTIVE")
        assertEquals("Oops", service.get(task.id)?.title)
    }

    @Test
    fun `posts from other sites are refused`() = web {
        val task = service.create(Task(title = "Keep me"))
        assertEquals(HttpStatusCode.Forbidden, client.post("/tasks/${task.id}/delete") { header(HttpHeaders.Origin, "https://evil.example") }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/tasks/${task.id}/delete") { header(HttpHeaders.Origin, "null") }.status)
        assertEquals("Keep me", service.get(task.id)?.title)
        client.post("/tasks/${task.id}/star") { header(HttpHeaders.Origin, "http://localhost"); header(HttpHeaders.Host, "localhost") }
        assertTrue(service.get(task.id)!!.isStarred)
    }

    @Test
    fun `snoozing to tomorrow lasts until the day rollover`() = web {
        val task = service.create(Task(title = "Later"))
        client.post("/tasks/${task.id}/snooze?until=tomorrow&mode=ACTIVE")
        val start = service.get(task.id)!!.startDate!!
        assertEquals(com.kzhovn.todoapp.data.nextRollover(service.now(), service.rolloverHour()), start)
    }

    @Test
    fun `a row menu sets the due date from a tile or Pick, clears it, and picks a snooze`() = web {
        val task = service.create(Task(title = "Book train"))
        val menu = client.get("/active").bodyAsText()
        assertTrue(menu.contains("side-switch") && menu.contains(Labels.PICK_DATE) && !menu.contains("<span>${Labels.NO_DUE}</span>"))
        client.post("/tasks/${task.id}/due?on=next_week&mode=ACTIVE")
        assertEquals(com.kzhovn.todoapp.data.DueChoice.NEXT_WEEK.at(service.now()), service.get(task.id)!!.dueDate)
        assertTrue(client.get("/active").bodyAsText().contains("<span>${Labels.NO_DUE}</span>"))
        client.submitForm("/tasks/${task.id}/due?mode=ACTIVE", parameters { append("date", "2026-12-10"); append("time", "") })
        assertEquals(com.kzhovn.todoapp.data.dayStart(java.time.LocalDate.of(2026, 12, 10)), service.get(task.id)!!.dueDate)
        client.post("/tasks/${task.id}/due?on=none&mode=ACTIVE")
        assertNull(service.get(task.id)!!.dueDate)
        client.submitForm("/tasks/${task.id}/snooze?mode=ACTIVE", parameters { append("date", "2026-12-10"); append("time", "18:00") })
        assertEquals(com.kzhovn.todoapp.data.atTime(service.get(task.id)!!.startDate!!, 18, 0), service.get(task.id)!!.startDate)
        assertTrue(client.get("/tasks/${task.id}/pick-date?due=1&mode=ACTIVE").bodyAsText().contains("/tasks/${task.id}/due"))
    }

    @Test
    fun `a note's Markdown is rendered, raw HTML escaped and links opening in a new tab`() = web {
        val task = service.create(Task(title = "Renew passport", notes = "**two photos** https://example.com\n- form\n\n<script>x</script>"))
        val page = client.get("/tasks/${task.id}?mode=ALL").bodyAsText()
        assertTrue(page.contains("<strong>two photos</strong>") && page.contains("<li>form"))
        assertTrue(page.contains("&lt;script&gt;") && !page.contains("<script>x"))
        assertTrue(Regex("<a [^>]*href=\"https://example.com\"[^>]*>").find(page)!!.value.contains("target=\"_blank\""))
        assertTrue(client.submitForm("/notes/render", parameters { append("text", "*old*") }).bodyAsText().contains("<em>old</em>"))
    }

    @Test
    fun `outliner moves tasks like the phone's outliner`() = web {
        val folder = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        val a = service.create(Task(title = "A", parentId = folder.id))
        val b = service.create(Task(title = "B", parentId = folder.id))
        fun order() = service.tasks().filter { it.parentId == folder.id }.sortedWith(com.kzhovn.todoapp.data.TaskOrder).map { it.title }

        client.post("/outline/${b.id}/up")
        assertEquals(listOf("B", "A"), order())
        client.post("/outline/${a.id}/indent") // under B, the sibling above
        assertEquals(b.id, service.get(a.id)!!.parentId)
        client.post("/outline/${a.id}/outdent") // back, right after B
        assertEquals(listOf("B", "A"), order())
        client.submitForm("/outline/${a.id}/move", parameters { append("target", b.id.toString()); append("zone", "before") })
        assertEquals(listOf("A", "B"), order())
        client.submitForm("/outline/${b.id}/move", parameters { append("target", a.id.toString()); append("zone", "into") })
        assertEquals(a.id, service.get(b.id)!!.parentId)
        // A folder can't be moved into its own subtree.
        client.submitForm("/outline/${folder.id}/move", parameters { append("target", a.id.toString()); append("zone", "into") })
        assertEquals(null, service.get(folder.id)!!.parentId)
    }

    @Test
    fun `enter adds a sibling right after the task, and folding is remembered per browser`() = web {
        val folder = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        service.create(Task(title = "B", parentId = folder.id))
        val a = service.create(Task(title = "A", parentId = folder.id)) // new tasks go on top
        val response = client.submitForm("/outline/${a.id}/sibling", parameters { append("text", "A2") })
        val created = service.tasks().single { it.title == "A2" }
        assertEquals(created.id.toString(), response.headers["X-Focus"])
        assertEquals(listOf("A", "A2", "B"), service.tasks().filter { it.parentId == folder.id }.sortedWith(com.kzhovn.todoapp.data.TaskOrder).map { it.title })

        val browser = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        assertFalse(browser.get("/list/all?toggle=${folder.id}").bodyAsText().contains(">A2<"))
        assertFalse(browser.get("/list/all").bodyAsText().contains(">A2<")) // still folded
        assertTrue(client.get("/list/all").bodyAsText().contains(">A2<")) // another browser isn't
        assertTrue(browser.get("/list/all?toggle=${folder.id}").bodyAsText().contains(">A2<"))
    }

    @Test
    fun `a list's search narrows it in place, and the All tree keeps the matches' parents`() = web {
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        service.create(Task(title = "Fix bug", parentId = work.id, isStarred = true))
        service.create(Task(title = "Old bug", isComplete = true, completedAt = 1))
        service.create(Task(title = "Bug next week", startDate = service.now() + 7 * DAY_MS))
        service.create(Task(title = "Buy milk"))

        val all = client.get("/list/all?q=BUG").bodyAsText()
        assertTrue(all.contains(">Fix bug<") && all.contains(">Work<") && all.contains(">Bug next week<"))
        assertFalse(all.contains(">Buy milk<") || all.contains(">Old bug<"))
        assertTrue(client.get("/list/all?q=bug+done").bodyAsText().contains(">Old bug<"))
        val active = client.get("/list/active?q=bug").bodyAsText()
        assertTrue(active.contains(">Fix bug<") && active.contains(Labels.moreInAll(1)))
        assertFalse(active.contains(">Bug next week<"))
        assertFalse(client.get("/list/active?folder=${work.id}").bodyAsText().contains(">Buy milk<"))
        assertFalse(client.get("/list/active?q=*").bodyAsText().contains(">Buy milk<"))
        // Typing keeps the address in step, so a reload keeps the search.
        assertEquals("/active?q=bug", client.get("/list/active?q=bug&search=1").headers["HX-Replace-Url"])
    }

    @Test
    fun `All's filter chips type quick add's marks into the search, which takes OR and brackets`() = web {
        val personal = service.create(Task(type = TaskType.FOLDER, title = "Personal"))
        service.create(Task(title = "Renew passport", parentId = personal.id, isStarred = true))
        service.create(Task(title = "Pay rent", parentId = personal.id, isHighPriority = true))
        service.create(Task(title = "Try pottery", parentId = personal.id, isMaybe = true))
        val all = client.get("/all").bodyAsText()
        // Each chip links to the list with its word added, and holds its "not" for a right-click.
        assertTrue(all.contains("href=\"/all?q=${"*".encodeURLParameter()}\"") && all.contains("data-not=\"/all?q=${"-?".encodeURLParameter()}\""))
        val either = client.get("/list/all?q=" + "* OR !".encodeURLParameter()).bodyAsText()
        assertTrue(either.contains(">Renew passport<") && either.contains(">Pay rent<") && !either.contains(">Try pottery<"))
        assertTrue(either.contains("pill filter-chip set"))
        val notMaybe = client.get("/list/all?q=" + "personal: -?".encodeURLParameter()).bodyAsText()
        assertTrue(notMaybe.contains(">Pay rent<") && !notMaybe.contains(">Try pottery<"))
        // Active leaves out the chips that can't match there.
        assertFalse(client.get("/active").bodyAsText().contains(Labels.DONE_FILTER + "</a>"))
    }

    @Test
    fun `a context filter shows its tasks as if it held, from the sidebar or typed in the search`() = web {
        val errands = service.saveContext(TaskContext(name = "Errands", type = ContextType.LABEL), emptyList())
        service.setContextForced(errands.id, false)
        service.create(Task(title = "Buy stamps"), contextIds = setOf(errands.id))
        service.create(Task(title = "Buy milk"))

        val page = client.get("/active").bodyAsText()
        assertFalse(page.contains(">Buy stamps<"))
        assertTrue(page.contains("href=\"/active?context=${errands.id}\"")) // the sidebar's Errands
        val filtered = client.get("/active?context=${errands.id}").bodyAsText()
        assertTrue(filtered.contains(">Buy stamps<") && filtered.contains(Labels.contextFilter("Errands", holds = false)))
        assertFalse(filtered.contains(">Buy milk<"))
        assertTrue(filtered.contains("href=\"/doing?context=${errands.id}\"")) // kept going to another list
        assertTrue(client.get("/list/active?q=@errands").bodyAsText().contains(">Buy stamps<"))

        // The @ menu: its row says why, and its button (posting a form outside the search's) turns it back On.
        assertTrue(page.contains("id=\"context-pick\"") && page.contains("switched Off"))
        assertTrue(page.contains("form=\"forced-${errands.id}\" value=\"auto\"") && page.contains("id=\"forced-${errands.id}\""))

        // Switched back On from the sidebar's ⋯, back to the page it was on.
        val noRedirects = createClient { followRedirects = false }
        val back = noRedirects.submitForm("/contexts/${errands.id}/forced?back=%2Factive", parameters { append("forced", "auto") })
        assertEquals("/active", back.headers["Location"])
        assertTrue(client.get("/active").bodyAsText().contains(">Buy stamps<"))
    }

    @Test
    fun `a context's ranges are saved from the editor, ended ones dropped, and a filter-only one only goes Off`() = web {
        val noRedirects = createClient { followRedirects = false }
        val day = 24 * 3_600_000L
        val (ahead, ended) = (service.now() + day) to (service.now() - day)
        noRedirects.submitForm("/contexts", parameters {
            append("name", "home"); append("type", "PLACE"); append("ssid", "HomeNet")
            append("range", "$ahead,${ahead + 3 * day},1"); append("range", "${ended - day},$ended,0"); append("range", "junk")
        })
        val home = service.contexts().single()
        assertEquals(listOf(HeldRange(ahead, ahead + 3 * day, on = true)), home.heldRanges)
        assertTrue(client.get("/contexts").bodyAsText().contains(Labels.heldRange(true, rangeText(home.heldRanges.single()))))
        noRedirects.submitForm("/contexts", parameters { append("id", home.id.toString()); append("name", "errands"); append("type", "LABEL"); append("range", "$ahead,${ahead + day},1") })
        assertEquals(false, service.contexts().single().heldRanges.single().on)
    }

    @Test
    fun `contexts are created, edited and deleted from every task`() = web {
        val noRedirects = createClient { followRedirects = false }
        assertTrue(client.submitForm("/contexts", parameters { append("name", "Office"); append("type", "TIME") }).bodyAsText().contains("at least one window"))

        noRedirects.submitForm("/contexts", parameters {
            append("name", "Office"); append("type", "TIME")
            append("start", "09:00"); append("end", "17:30"); append("days0", "1"); append("days0", "5")
            append("start", ""); append("end", "")
        })
        val office = service.contexts().single()
        val window = service.timeWindows(office.id).single()
        assertEquals(listOf(540, 1050, 0b100010), listOf(window.windowStartMinute, window.windowEndMinute, window.daysMask))

        noRedirects.submitForm("/contexts", parameters { append("id", office.id.toString()); append("name", "Home"); append("type", "PLACE"); append("ssid", "HomeNet") })
        assertEquals(listOf("Home" to "HomeNet"), service.contexts().map { it.name to it.wifiSsid })

        // Set by hand, it stays so through an edit, until set back to Auto.
        noRedirects.submitForm("/contexts/${office.id}/forced", parameters { append("forced", "true") })
        noRedirects.submitForm("/contexts", parameters { append("id", office.id.toString()); append("name", "Home"); append("type", "PLACE"); append("ssid", "HomeNet") })
        assertEquals(true, service.contexts().single().forced)
        noRedirects.submitForm("/contexts/${office.id}/forced", parameters { append("forced", "auto") })
        assertEquals(null, service.contexts().single().forced)

        val task = service.create(Task(title = "Water plants"))
        service.edit(task, setOf(office.id), emptySet())
        client.post("/contexts/${office.id}/delete")
        assertEquals(emptyList<Any>(), service.contexts())
        assertEquals(emptySet<Long>(), service.contextIdsByTask()[task.id])
    }

    @Test
    fun `review counts completions by window, steps back, and quick add off a list confirms with a toast`() = web {
        val day = 24L * 60 * 60 * 1000
        val now = service.now() // read once: a ms between two reads makes it 3d - 1ms, "2d late"
        service.create(Task(title = "Done today", isComplete = true, completedAt = now, dueDate = now - 3 * day))
        service.create(Task(title = "Still open"))
        val review = client.get("/review").bodyAsText()
        assertTrue(review.contains("Due dates"))
        assertTrue(review.contains("3d late"))
        assertTrue(review.contains("Done today"))
        assertTrue(review.substringAfter("Waiting now").contains("Still open"))

        val earlier = java.time.LocalDate.now().minusDays(20)
        val week = client.get("/review?zoom=week&end=$earlier").bodyAsText()
        assertTrue(week.contains("Back to today"))
        assertFalse(week.contains(">Done today<"))
        assertTrue(client.get("/review?zoom=year").bodyAsText().contains("By month"))

        assertTrue(client.submitForm("/quickadd", parameters { append("text", "call mom") }).bodyAsText().contains("Added “call mom”"))
    }

    @Test
    fun `quick add's Type chip follows the text until picked, and the pick wins until the text's type changes`() = web {
        // Picked Project over a plain title: kept.
        val made = client.submitForm("/quickadd", parameters { append("text", "Move out"); append("type", "PROJECT"); append("over", "TASK") })
        val move = service.tasks().single { it.title == "Move out" }
        assertEquals(TaskType.PROJECT, move.type)
        // An empty project opens in the editor, on adding its subtasks; one with steps doesn't.
        assertTrue(made.headers["HX-Trigger"]!!.contains("/tasks/${move.id}?mode=ALL&add=1"))
        assertNull(client.submitForm("/quickadd", parameters { append("text", "laundry > wash > dry") }).headers["HX-Trigger"])
        // Picked Project, then "wait " typed: the text's type takes over.
        client.submitForm("/quickadd", parameters { append("text", "wait landlord"); append("type", "PROJECT"); append("over", "TASK") })
        assertEquals(TaskType.WAITING, service.tasks().single { it.title == "landlord" }.type)
        assertTrue(client.get("/quickadd/type?text=wait+landlord&type=TASK&over=TASK").bodyAsText().contains(">Waiting</span>"))
    }

    @Test
    fun `completing a task with open subtasks asks first, then completes or moves them out`() = web {
        val folder = service.create(Task(type = TaskType.FOLDER, title = "Personal"))
        val trip = service.create(Task(title = "Plan trip", parentId = folder.id))
        val hotel = service.create(Task(title = "Book hotel", parentId = trip.id))
        assertTrue(client.post("/tasks/${trip.id}/complete?mode=ALL").bodyAsText().contains("1 active subtask"))
        assertFalse(service.get(trip.id)!!.isComplete)

        client.post("/tasks/${trip.id}/complete?mode=ALL&subtasks=promote")
        assertTrue(service.get(trip.id)!!.isComplete)
        assertEquals(folder.id, service.get(hotel.id)!!.parentId) // moved out to the folder the task is in, like the phone
        assertFalse(service.get(hotel.id)!!.isComplete)

        val pack = service.create(Task(title = "Pack"))
        service.create(Task(title = "Socks", parentId = pack.id)).let { socks ->
            client.post("/tasks/${pack.id}/complete?mode=ALL&subtasks=complete")
            assertTrue(service.get(socks.id)!!.isComplete)
        }
    }

    @Test
    fun `a project with all subtasks done is asked about until completed, extended or put off`() = web {
        val project = service.create(Task(type = TaskType.PROJECT, title = "Wool coat"))
        service.create(Task(title = "Cut fabric", parentId = project.id, isComplete = true))
        assertTrue(client.get("/list/active").bodyAsText().contains("“Wool coat”: all subtasks done"))

        client.submitForm("/tasks/${project.id}/next?mode=ACTIVE", parameters { append("text", "Sew lining") })
        assertFalse(client.get("/list/active").bodyAsText().contains("all subtasks done"))

        service.complete(service.tasks().single { it.title == "Sew lining" }.id)
        val browser = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        assertFalse(browser.get("/list/active?later=${project.id}").bodyAsText().contains("all subtasks done"))
        assertFalse(browser.get("/list/active").bodyAsText().contains("all subtasks done")) // for this session
    }

    @Test
    fun `bulk edit changes only what it's told, and skips folders`() = web {
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        val office = service.saveContext(com.kzhovn.todoapp.data.TaskContext(name = "Office", type = com.kzhovn.todoapp.data.ContextType.PLACE, wifiSsid = "Corp"), emptyList())
        val blocker = service.create(Task(title = "Get keys"))
        val a = service.create(Task(title = "A", isStarred = true, dueDate = 1_000_000))
        val b = service.create(Task(title = "B"))
        val folder = service.create(Task(type = TaskType.FOLDER, title = "Not me"))
        client.submitForm("/bulk?mode=DOING", parameters {
            listOf(a, b, folder).forEach { append("id", it.id.toString()) }
            append("star", "unstar"); append("maybe", "keep"); append("dueClear", "on")
            append("folder", work.id.toString()); append("addCtx", office.id.toString()); append("dependsOn", blocker.id.toString())
        })
        listOf(a, b).map { service.get(it.id)!! }.forEach {
            assertFalse(it.isStarred)
            assertEquals(null, it.dueDate)
            assertEquals(work.id, it.parentId)
            assertEquals(setOf(office.id), service.contextIdsByTask()[it.id])
            assertEquals(setOf(blocker.id), service.dependsOn(it.id))
        }
        assertEquals(null, service.get(folder.id)!!.parentId)
    }

    @Test
    fun `a search for completed tasks reopens them, and quick add in Doing stars`() = web {
        val done = service.create(Task(title = "Old bug", isComplete = true, completedAt = 1))
        assertTrue(client.get("/list/all?q=bug+done").bodyAsText().contains("/tasks/${done.id}/uncomplete"))

        client.submitForm("/quickadd", parameters { append("text", "call mom"); append("mode", "DOING") })
        client.submitForm("/quickadd", parameters { append("text", "call dad"); append("mode", "ACTIVE") })
        assertTrue(service.tasks().single { it.title == "call mom" }.isStarred)
        assertFalse(service.tasks().single { it.title == "call dad" }.isStarred)
    }

    @Test
    fun `a new task goes first in its folder, below the subfolders, but last under a task`() = web {
        val personal = service.create(Task(type = TaskType.FOLDER, title = "Personal"))
        service.create(Task(title = "task 1", parentId = personal.id))
        service.create(Task(type = TaskType.FOLDER, title = "Folder 1", parentId = personal.id))
        service.create(Task(type = TaskType.FOLDER, title = "Folder 2", parentId = personal.id))
        service.create(Task(title = "task 2", parentId = personal.id))
        val project = service.create(Task(title = "task 3", parentId = personal.id))
        service.create(Task(title = "step 1", parentId = project.id))
        service.create(Task(title = "step 2", parentId = project.id))
        fun titles(parent: Long) = service.tasks().filter { it.parentId == parent }.sortedWith(com.kzhovn.todoapp.data.TaskOrder).map { it.title }
        assertEquals(listOf("Folder 1", "Folder 2", "task 3", "task 2", "task 1"), titles(personal.id))
        assertEquals(listOf("step 1", "step 2"), titles(project.id))
    }

    @Test
    fun `a checklist's items are added, kept out of Active, and moved on to a new list when completed`() = web {
        val list = service.create(Task(title = "Groceries", type = TaskType.CHECKLIST))
        client.submitForm("/tasks/${list.id}/items", parameters { append("text", "milk, eggs, bread") })
        val items = service.tasks().filter { it.parentId == list.id }
        assertEquals(setOf("milk", "eggs", "bread"), items.map { it.title }.toSet())
        assertEquals(listOf("Groceries"), service.active().map { it.title })
        service.complete(items.first { it.title == "milk" }.id)
        client.post("/tasks/${list.id}/complete-list?move=1")
        val fresh = service.tasks().single { it.title == "Groceries" && !it.isComplete }
        assertEquals(setOf("eggs", "bread"), service.tasks().filter { it.parentId == fresh.id }.map { it.title }.toSet())
        assertTrue(service.get(list.id)!!.isComplete)
    }

    @Test
    fun `active is sectioned by top-level folder, foldable per browser, no-folder only when needed`() = web {
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        service.create(Task(title = "Fix bug", parentId = work.id))
        val active = client.get("/list/active").bodyAsText()
        assertTrue(active.contains("<b>Work</b> · 1"))
        assertFalse(active.contains("No folder"))

        service.create(Task(title = "Loose end"))
        val browser = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        assertTrue(browser.get("/list/active").bodyAsText().contains("No folder"))
        val folded = browser.get("/list/active?fold=${work.id}").bodyAsText()
        assertFalse(folded.contains("Fix bug"))
        assertTrue(folded.contains("Loose end"))
        assertFalse(browser.get("/list/active").bodyAsText().contains("Fix bug")) // remembered
    }

    @Test
    fun `a folder's view shows just its tasks, quick add lands there, and a task opens beside its list`() = web {
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        val home = service.create(Task(type = TaskType.FOLDER, title = "Home"))
        val report = service.create(Task(title = "Send report", parentId = work.id))
        service.create(Task(title = "Dishes", parentId = home.id))

        val view = client.get("/all?folder=${work.id}").bodyAsText()
        assertTrue(view.contains(">Send report<"))
        assertFalse(view.contains(">Dishes<"))
        assertTrue(view.contains("href=\"/all?folder=${work.id}\" class=\"current\"")) // the folder is highlighted in the sidebar

        client.post("/quickadd?folder=${work.id}") { header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString()); setBody("text=Book+room&mode=ALL") }
        assertEquals(work.id, service.tasks().single { it.title == "Book room" }.parentId)

        // The editor comes with its list, the task's row marked, and closes back to the folder's view.
        val editor = client.get("/tasks/${report.id}?mode=ALL&folder=${work.id}").bodyAsText()
        assertTrue(editor.contains("id=\"list\""))
        assertTrue(Regex("class=\"row[^\"]*current").containsMatchIn(editor))
        assertTrue(editor.contains("class=\"detail-close\"") && editor.contains("href=\"/all?folder=${work.id}\" class=\"detail-close\""))
    }

    @Test
    fun `a focus session takes over every page until it's left, which unpins`() = web {
        val call = service.create(Task(title = "Call mom", isStarred = true))
        client.post("/focus/start?task=${call.id}") { header("HX-Request", "true") }
        assertEquals(call.id, service.focusSession()?.id)
        assertEquals(call.id, service.pinned()?.id) // focusing pins

        val page = client.get("/doing").bodyAsText()
        assertTrue(page.contains("id=\"focus\""))
        assertTrue(page.contains(">Call mom<"))
        // A list refreshing itself on another open page reloads it, into focus.
        assertEquals("true", client.get("/list/doing").headers["HX-Refresh"])

        // Done: the session asks what's next.
        assertTrue(client.post("/focus/done").bodyAsText().contains("Focus on the next task, or finish?"))
        client.post("/focus/leave")
        assertNull(service.focusSession())
        assertNull(service.pinned())
        assertFalse(client.get("/doing").bodyAsText().contains("id=\"focus\""))
    }

    @Test
    fun `a row's menu adds a subtask, or items to a checklist, and Edit all details drafts a quick add`() = web {
        val move = service.create(Task(title = "House move", isStarred = true))
        val groceries = service.create(Task(title = "Groceries", type = TaskType.CHECKLIST, isStarred = true))
        client.submitForm("/tasks/${move.id}/add-subtask?mode=DOING", parameters { append("text", "book van -d fri") })
        assertEquals(move.id, service.tasks().single { it.title == "book van" }.parentId)
        client.submitForm("/tasks/${groceries.id}/add-subtask?mode=DOING", parameters { append("text", "milk, eggs") })
        assertEquals(2, service.tasks().count { it.parentId == groceries.id })

        val draft = client.get("/tasks/new?text=packing+%5Bpassport%2C+charger%5D&due=tomorrow&mode=DOING").bodyAsText()
        assertTrue(draft.contains(">packing</textarea>"))
        assertTrue(draft.contains("passport\ncharger"))
    }

    @Test
    fun `folder mode zooms every list, quick add, search and review into one folder`() = web {
        val personal = service.create(Task(type = TaskType.FOLDER, title = "Personal"))
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        val clients = service.create(Task(type = TaskType.FOLDER, title = "Clients", parentId = work.id))
        service.create(Task(title = "Send the report", parentId = clients.id, isStarred = true))
        service.create(Task(title = "Call the dentist", parentId = personal.id, isStarred = true, dueDate = service.now()))
        service.create(Task(title = "Water the plants", parentId = personal.id, isStarred = true))
        client.post("/mode?folder=${work.id}")
        assertEquals(work.id, service.modeFolderId())

        val doing = client.get("/doing").bodyAsText()
        assertTrue(doing.contains("Work mode"))
        assertTrue(doing.contains("Send the report"))
        assertFalse(doing.contains("Water the plants"))
        assertTrue(doing.contains("1 due today outside Work")) // the dentist, due today, still shows up there
        assertTrue(doing.contains("In Work")) // the sidebar lists Work's own folders
        assertTrue(client.get("/all").bodyAsText().contains("Clients"))
        assertFalse(client.get("/all").bodyAsText().contains("Water the plants"))

        client.submitForm("/quickadd", parameters { append("text", "book the offsite") })
        assertEquals(work.id, service.tasks().single { it.title == "book the offsite" }.parentId)
        assertFalse(client.get("/list/all?q=the").bodyAsText().contains("Water the plants")) // a search keeps to the mode
        assertTrue(client.get("/review").bodyAsText().contains("See all folders"))

        client.post("/mode")
        assertEquals(null, service.modeFolderId())
        assertTrue(client.get("/doing").bodyAsText().contains("Water the plants"))
    }

    @Test
    fun `the sidebar's Folder mode menu enters a top folder, its corner opens the syntax page and Settings`() = web {
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        service.create(Task(type = TaskType.FOLDER, title = "Clients", parentId = work.id))
        val doing = client.get("/doing").bodyAsText()
        val menu = doing.substringAfter("nav-mode-pick").substringBefore("</details>")
        assertTrue(menu.contains("hx-post=\"/mode?folder=${work.id}\""))
        assertFalse(menu.contains("Clients")) // top folders only
        assertTrue(doing.contains("href=\"/syntax\"") && doing.contains("href=\"/settings\""))
        assertFalse(doing.contains(Labels.QUICK_ADD_SYNTAX.first().first)) // the cheat sheet left the sidebar
        assertTrue(client.get("/syntax").bodyAsText().contains(Labels.QUICK_ADD_SYNTAX.first().first))

        client.post("/mode?folder=${work.id}")
        assertTrue(client.get("/doing").bodyAsText().substringAfter("nav-mode\"").contains("Work mode"))
    }

    @Test
    fun `folder mode syncs with the newest setting winning, and deleting the folder ends it`() = web {
        val work = service.create(Task(type = TaskType.FOLDER, title = "Work"))
        service.setMode(work.id)
        val stale = store.sync(SyncRequest(0, emptyList(), modeFolderId = null, modeSetAt = 1))
        assertEquals(work.id, stale.modeFolderId) // an older "no mode" from the phone loses
        store.sync(SyncRequest(0, emptyList(), modeFolderId = null, modeSetAt = stale.modeSetAt + 1))
        assertEquals(null, service.modeFolderId())
        service.setMode(work.id)
        service.delete(work.id)
        assertEquals(null, service.modeFolderId())
    }

    @Test
    fun `a repeating task can be skipped this time, moving to its next time undone`() = web {
        val day = 24L * 60 * 60 * 1000
        val plants = service.create(Task(title = "Water plants", recurrenceType = com.kzhovn.todoapp.data.RecurrenceType.AFTER_COMPLETION, recurrenceRule = "4", startDate = service.now() - day, isStarred = true))
        assertTrue(client.get("/doing").bodyAsText().contains("Skip this time"))
        client.post("/tasks/${plants.id}/skip?mode=DOING")
        val skipped = service.get(plants.id)!!
        assertTrue(kotlin.math.abs(service.now() + 4 * day - skipped.startDate!!) < 1000) // 4 days from now (the clock runs)
        assertFalse(skipped.isComplete || skipped.isStarred)
        assertEquals(1, service.tasks().count { it.title == "Water plants" }) // moved, not copied
    }

    @Test
    fun `every new-task box takes quick add's whole syntax`() = web {
        val home = service.saveContext(com.kzhovn.todoapp.data.TaskContext(name = "home", type = com.kzhovn.todoapp.data.ContextType.PLACE, wifiSsid = "Home"), emptyList())
        val project = service.create(Task(title = "Move house", type = TaskType.PROJECT))
        client.submitForm("/tasks/${project.id}/next", parameters { append("text", "book movers @home // ask about Sundays") })
        val step = service.tasks().single { it.title == "book movers" }
        assertEquals(project.id to "ask about Sundays", step.parentId to step.notes)
        assertEquals(setOf(home.id), service.contextIdsByTask()[step.id])
        client.submitForm("/tasks/${project.id}/related", parameters { append("kind", "subtask"); append("text", "pack books -d tomorrow") })
        assertNotNull(service.tasks().single { it.title == "pack books" }.dueDate)
    }

    @Test
    fun `waiting items - quick add, a quiet section under Doing when a check-in is due, still waiting, resolved, a date`() = web {
        client.submitForm("/quickadd", parameters { append("text", "wait roommate decides") })
        val roommate = service.tasks().single { it.title == "roommate decides" }
        assertEquals(TaskType.WAITING, roommate.type)
        val spare = service.create(Task(title = "Clear the spare room"))
        service.addDependency(spare.id, roommate.id)
        // Never in Active; it blocks its dependent; no section until a check-in is due.
        assertEquals(emptyList<String>(), service.active(null).map { it.title })
        assertFalse(client.get("/doing").bodyAsText().contains("waiting-section"))
        service.update(roommate.id) { it.copy(startDate = service.now() - 1000) }
        val doing = client.get("/doing").bodyAsText()
        assertTrue(doing.contains("waiting-section") && doing.contains("blocks 1"))
        // Still waiting hides it again (three days on, by default).
        client.post("/tasks/${roommate.id}/still-waiting?mode=DOING")
        assertFalse(client.get("/doing").bodyAsText().contains("waiting-section"))
        assertTrue(service.get(roommate.id)!!.startDate!! > service.now() + 2 * 24 * 3600_000L)
        // Resolved: its dependent comes into Active.
        client.post("/tasks/${roommate.id}/complete?mode=DOING")
        assertEquals(listOf("Clear the spare room"), service.active(null).map { it.title })
        // A dated one resolves itself once its day comes.
        val inspection = service.create(Task(title = "Landlord's inspection", type = TaskType.WAITING, dueDate = service.now() - 1000))
        service.purgeExpired()
        assertTrue(service.get(inspection.id)!!.isComplete)
    }

    @Test
    fun `Doing holds repeats and next week's deadlines in sections under the list, and a star moves one up`() = web {
        val day = 24 * 3600_000L
        val ferns = service.create(Task(title = "Water the ferns", recurrenceType = RecurrenceType.AFTER_COMPLETION, recurrenceRule = "2", startDate = service.now() - 3 * day))
        service.create(Task(title = "Book train", dueDate = service.now() + 3 * day))
        service.create(Task(title = "Pay rent", dueDate = service.now() - day))
        val doing = client.get("/doing").bodyAsText()
        val (main, sections) = doing.substringBefore("Repeats · 1") to doing.substringAfter("Repeats · 1")
        assertTrue(main.contains("Pay rent") && !main.contains("Water the ferns") && !main.contains("Book train"))
        assertTrue(sections.contains("Water the ferns") && sections.contains("stale 2 days") && sections.contains("Coming up · 1"))
        assertEquals("+ 1 repeat · 1 coming up", trayState(service, "doing").held)
        client.post("/tasks/${ferns.id}/star?mode=DOING")
        assertFalse(client.get("/doing").bodyAsText().contains("Repeats · "))
    }

    @Test
    fun `the top bar gets a running wait to count down, with its workflow's icon`() = web {
        client.submitForm("/quickadd", parameters { append("text", "Laundry > start wash > wait washing ~50m > switch to dryer"); append("mode", "DOING") })
        assertNull(trayState(service, null).wait)
        service.tasks().single { it.title == "Laundry" }.let { laundry -> service.update(laundry.id) { it.copy(icon = "🧺") } }
        client.post("/tasks/${service.tasks().single { it.title == "start wash" }.id}/complete?mode=DOING")
        val wait = trayState(service, null).wait!!
        assertEquals("washing" to "🧺", wait.title to wait.icon)
        assertTrue(wait.endsAt - service.now() in 49 * 60_000L..50 * 60_000L)
    }

    @Test
    fun `a workflow from quick add runs its wait on Doing's Running line and stars the next step`() = web {
        client.submitForm("/quickadd", parameters { append("text", "Laundry > start wash > wait washing ~50m > switch to dryer"); append("mode", "DOING") })
        val start = service.tasks().single { it.title == "start wash" }
        client.post("/tasks/${start.id}/complete?mode=DOING")
        val doing = client.get("/doing").bodyAsText()
        assertTrue(doing.contains("running-row") && doing.contains("then switch to dryer") && doing.contains("50m left"))
        val washing = service.tasks().single { it.title == "washing" }
        client.post("/tasks/${washing.id}/more-wait?mode=DOING")
        assertTrue(client.get("/doing").bodyAsText().contains("1h left"))
        assertTrue(service.tasks().single { it.title == "switch to dryer" }.isStarred)
        // Over early: it resolves and the next step is in Doing.
        client.post("/tasks/${washing.id}/complete?mode=DOING")
        val after = client.get("/doing").bodyAsText()
        assertFalse(after.contains("running-row"))
        assertTrue(after.contains("switch to dryer"))
    }

    @Test
    fun `the All tree dims a task whose start is still to come`() = web {
        val later = service.create(Task(title = "Later", startDate = service.now() + 86_400_000L))
        val now = service.create(Task(title = "Now"))
        val page = client.get("/all").bodyAsText()
        fun rowOf(id: Long) = Regex("""<div[^>]*class="([^"]*)"[^>]*data-id="$id"|data-id="$id"[^>]*class="([^"]*)"""").find(page)?.groupValues?.drop(1)?.joinToString(" ").orEmpty()
        assertTrue(page.contains("later"))
        assertTrue("later" !in rowOf(now.id))
        assertTrue(later.startsLater(service.now()))
    }

    @Test
    fun `the morning digest is turned off in Settings, and the newest setting wins across devices`() = web {
        assertTrue(service.digestOn())
        assertTrue(client.get("/settings").bodyAsText().contains("name=\"digest\" checked"))
        client.submitForm("/settings", parameters { append("rolloverHour", "4") }) // the box unticked
        assertFalse(service.digestOn())
        val stale = store.sync(SyncRequest(0, emptyList(), digestOn = true, digestSetAt = 1))
        assertFalse(stale.digestOn) // an older "on" from the phone loses
        store.sync(SyncRequest(0, emptyList(), digestOn = true, digestSetAt = stale.digestSetAt + 1))
        assertTrue(service.digestOn())
    }

    @Test
    fun `the web sets the day rollover hour, and beats an older one from the phone`() = web {
        store.sync(SyncRequest(0, emptyList(), rolloverHour = 6, rolloverSetAt = 1))
        assertTrue(client.get("/settings").bodyAsText().contains("<option value=\"6\" selected"))
        client.submitForm("/settings", parameters { append("rolloverHour", "3") })
        assertEquals(3, service.rolloverHour())
        val phone = store.sync(SyncRequest(0, emptyList(), rolloverHour = 6, rolloverSetAt = 1))
        assertEquals(3 to 3, service.rolloverHour() to phone.rolloverHour)
    }

    @Test
    fun `the focus picker starts with Doing, and its search reaches any open task`() = web {
        service.create(Task(title = "Starred one", isStarred = true))
        service.create(Task(title = "Someday thing?", isMaybe = true))
        val picker = client.get("/focus").bodyAsText()
        assertTrue(picker.contains("Starred one"))
        assertFalse(picker.contains("Someday thing"))
        assertTrue(picker.contains("Search all tasks"))
        val found = client.get("/focus/search?q=someday").bodyAsText()
        assertTrue(found.contains("id=\"focus-cands\""))
        assertTrue(found.contains("Someday thing?"))
        assertTrue(client.get("/focus/search?q=").bodyAsText().contains("Starred one"))
    }

    @Test
    fun `focus on a checklist lists its items to tick off`() = web {
        val groceries = service.create(Task(title = "Groceries", type = TaskType.CHECKLIST))
        service.quickAdd("groceries: milk, eggs", fromDoing = false)
        val milk = service.tasks().single { it.title == "milk" }
        service.focus(groceries.id)
        assertTrue(client.get("/doing").bodyAsText().contains("/focus/item?task=${milk.id}"))
        assertTrue(client.post("/focus/item?task=${milk.id}").bodyAsText().contains("focus-item done"))
        assertTrue(service.get(milk.id)!!.isComplete)
    }

    @Test
    fun `the web timer is the current task's, shared, and stopping it unpins`() = web {
        val work = service.create(Task(title = "Ticket work", durationMinutes = 60))
        val started = client.post("/timer/start?task=${work.id}").bodyAsText()
        assertTrue(started.contains("\"id\":\"${work.id}\""))
        assertEquals(work.id, service.pinned()?.id) // starting a timer pins
        assertNotNull(service.get(work.id)!!.timerEndsAt)
        client.post("/timer/pause")
        assertNotNull(service.get(work.id)!!.timerRemaining)
        client.post("/timer/stop")
        assertNull(service.pinned())
        assertTrue(client.get("/timer").bodyAsText().contains("\"timer\":null"))
    }

    @Test
    fun `clear checked offers an undo that brings the items back`() = web {
        val list = service.create(Task(title = "Groceries", type = TaskType.CHECKLIST))
        service.addItems(list.id, "milk, eggs")
        val milk = service.tasks().single { it.title == "milk" }
        service.complete(milk.id)

        val response = client.post("/tasks/${list.id}/items/clear?mode=ALL").bodyAsText()
        assertNull(service.get(milk.id))
        val undo = Regex("/tasks/${list.id}/items/restore\\?at=(\\d+)").find(response)!!
        client.post(undo.value + "&mode=ALL")

        assertTrue(service.get(milk.id)!!.isComplete)
        assertNotNull(service.tasks().single { it.title == "eggs" })
    }
}
