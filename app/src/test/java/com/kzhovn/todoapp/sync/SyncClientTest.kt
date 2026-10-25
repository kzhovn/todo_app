package com.kzhovn.todoapp.sync

import android.app.AlarmManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kzhovn.todoapp.data.ContextTimeWindow
import com.kzhovn.todoapp.data.ContextType
import com.kzhovn.todoapp.data.EventRename
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.TaskContext
import com.kzhovn.todoapp.data.TodoDatabase
import com.kzhovn.todoapp.notifications.ReminderScheduler
import com.kzhovn.todoapp.repository.ContextRepository
import com.kzhovn.todoapp.repository.TaskRepository
import com.kzhovn.todoapp.server.Store
import com.kzhovn.todoapp.server.TaskService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

// End to end: the real app sync client against the real server Store, minus HTTP.
@RunWith(RobolectricTestRunner::class)
class SyncClientTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val config = SyncConfig("https://unused", "t")
    private val store = Store(File.createTempFile("server", ".db").apply { deleteOnExit() }.path)
    private val server = TaskService(store)
    private var duringRequest: () -> Unit = {}

    private lateinit var db: TodoDatabase
    private lateinit var repository: TaskRepository
    private lateinit var contexts: ContextRepository
    private lateinit var client: SyncClient

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, TodoDatabase::class.java)
            .addCallback(SyncTracking).allowMainThreadQueries().build()
        val reminders = ReminderScheduler(context, context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        repository = TaskRepository(db.taskDao(), reminders, db.taskContextDao())
        contexts = ContextRepository(db.taskContextDao())
        client = SyncClient(context, db, reminders) { _, request ->
            duringRequest().also { duringRequest = {} }
            store.sync(request)
        }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `the calendar comes down once per change, an events context and links work on the phone, and hidden calendars sync`() = runBlocking {
        val cache = com.kzhovn.todoapp.CalendarCache
        val now = System.currentTimeMillis()
        val party = com.kzhovn.todoapp.data.CalendarEvent("e/party", "e", "Party", now - 60_000, now + 3_600_000)
        server.setCalendar(com.kzhovn.todoapp.data.CalendarData(listOf(com.kzhovn.todoapp.data.CalendarInfo("e", "Events")), listOf(party), from = now - 86_400_000, to = now + 86_400_000))
        val gift = server.create(Task(title = "Thank-you note"))
        server.linkEvent(gift.id, "e/party", before = false)
        val busy = server.saveContext(TaskContext(name = "busy", type = ContextType.EVENTS, calendarIds = listOf("e")), emptyList())
        val calls = server.create(Task(title = "Call mom"), setOf(server.saveContext(TaskContext(name = "calls", type = ContextType.LABEL, offWhile = listOf(busy.id)), emptyList()).id))
        client.sync(config)
        assertEquals(listOf("Party"), cache.events(context).map { it.title })
        val phone = TaskRepository(db.taskDao(), ReminderScheduler(context, context.getSystemService(Context.ALARM_SERVICE) as AlarmManager), db.taskContextDao(), calendarEvents = { cache.events(context) })
        // On during the party: the note waits for its end, and calls are off while busy.
        assertEquals(emptyList<String>(), phone.getActiveTasks(now).map { it.title })
        assertEquals(listOf("Call mom", "Thank-you note"), phone.getActiveTasks(now + 3_700_000).map { it.title }.sorted())
        assertEquals(calls.id, db.taskDao().getById(calls.id)?.id)

        val version = cache.data(context).version
        val again = store.sync(SyncRequest(0, emptyList(), calendarVersion = version))
        assertNull(again.calendar)

        cache.setHidden(context, setOf("e"), setAt = now + 5)
        client.sync(config.copy(hiddenCalendars = setOf("e"), hiddenCalendarsSetAt = now + 5, calendarVersion = version))
        assertEquals(setOf("e"), server.hiddenCalendars())
        assertEquals(emptyList<String>(), cache.shownEvents(context).map { it.title })

        // Rename rules set on the web come down and rename the phone's events.
        server.setEventRenames(listOf(EventRename(" party ", "Do")))
        client.sync(config.copy(hiddenCalendars = setOf("e"), hiddenCalendarsSetAt = now + 5, calendarVersion = version))
        assertEquals(listOf(EventRename("party", "Do")), cache.renames(context))
        assertEquals(listOf("Do" to "Party"), cache.events(context).map { it.title to it.fullTitle })
    }

    @Test
    fun `the day rollover hour set more recently wins, the phone's or the web's`() = runBlocking {
        com.kzhovn.todoapp.AppSettings.setRolloverHour(context, 5, setAt = 100)
        client.sync(config.copy(rolloverHour = 5, rolloverSetAt = 100))
        assertEquals(5, server.rolloverHour())

        store.setRolloverHour(2, setAt = 200) // set on the web since
        client.sync(config.copy(rolloverHour = 5, rolloverSetAt = 100))
        assertEquals(2, server.rolloverHour())
        assertEquals(2, com.kzhovn.todoapp.AppSettings.rolloverHour(context))
        assertEquals(200, com.kzhovn.todoapp.AppSettings.rolloverSetAt(context))
    }

    @Test
    fun `folder mode set more recently wins, the phone's or the web's`() = runBlocking {
        val work = repository.createTask(Task(title = "Work", type = com.kzhovn.todoapp.data.TaskType.FOLDER))
        client.sync(config)
        client.sync(config.copy(modeFolderId = work, modeSetAt = 100))
        assertEquals(work, server.modeFolderId())

        store.setMode(null, setAt = 200) // left on the web since
        com.kzhovn.todoapp.AppSettings.setMode(context, work, setAt = 100)
        client.sync(config.copy(modeFolderId = work, modeSetAt = 100))
        assertEquals(null, server.modeFolderId())
        assertEquals(null, com.kzhovn.todoapp.AppSettings.modeFolderId(context))
        assertEquals(200, com.kzhovn.todoapp.AppSettings.modeSetAt(context))
    }

    @Test
    fun `the digest setting reaches the server, and a newer one from the web comes back`() = runBlocking {
        client.sync(config.copy(digestOn = false, digestSetAt = 100))
        assertEquals(false, server.digestOn())
        store.setDigestOn(true, setAt = 200)
        client.sync(config.copy(digestOn = false, digestSetAt = 100))
        assertEquals(true, com.kzhovn.todoapp.AppSettings.digestOn(context))
    }

    @Test
    fun `local tasks, contexts, and assignments reach the server`() = runBlocking {
        val ctxId = contexts.createContext(TaskContext(name = "Work", type = ContextType.TIME))
        contexts.addTimeWindow(ContextTimeWindow(contextId = ctxId, windowStartMinute = 540, windowEndMinute = 1020))
        val taskId = repository.createTask(Task(title = "Report"))
        contexts.setTaskContexts(taskId, setOf(ctxId))

        assertEquals("pushing only echoes our own rows back", 0, client.sync(config))

        assertEquals("Report", server.get(taskId)!!.title)
        assertEquals(setOf(ctxId), store.get(TASKS, taskId)!!.contextIds())
        assertEquals(1, store.get(CONTEXTS, ctxId)!!.timeWindows().size)
        assertFalse(client.hasDirty())
    }

    @Test
    fun `offline phone rename and bot star on the same task both survive on both sides`() = runBlocking {
        val id = repository.createTask(Task(title = "Taxes"))
        client.sync(config)

        repository.updateTask(repository.getTask(id)!!.copy(title = "File taxes"))
        server.setStarred(id, true)
        client.sync(config)

        val local = repository.getTask(id)!!
        assertEquals("File taxes", local.title)
        assertTrue(local.isStarred)
        assertEquals(local, server.get(id))
    }

    @Test
    fun `deletes propagate both ways and server restore brings the task back`() = runBlocking {
        val kept = repository.createTask(Task(title = "Deleted from Discord"))
        val gone = repository.createTask(Task(title = "Deleted on phone"))
        client.sync(config)

        repository.deleteTask(repository.getTask(gone)!!)
        server.delete(kept)
        client.sync(config)
        assertNull(repository.getTask(kept))
        assertNull(server.get(gone))

        server.restore(kept)
        client.sync(config)
        assertEquals("Deleted from Discord", repository.getTask(kept)!!.title)
    }

    @Test
    fun `server-created tasks arrive and a second sync with no changes applies nothing`() = runBlocking {
        val created = server.create(Task(title = "From Discord"))

        assertEquals(1, client.sync(config))
        assertEquals("From Discord", repository.getTask(created.id)!!.title)
        assertEquals(0, client.sync(config))
    }

    @Test
    fun `an edit made while a sync is in flight is kept and pushed next time`() = runBlocking {
        val id = repository.createTask(Task(title = "Draft"))
        client.sync(config)

        repository.updateTask(repository.getTask(id)!!.copy(title = "Pushed"))
        server.setStarred(id, true)
        duringRequest = { runBlocking { repository.updateTask(repository.getTask(id)!!.copy(title = "Edited mid-flight")) } }
        client.sync(config)
        assertEquals("Edited mid-flight", repository.getTask(id)!!.title)

        client.sync(config)
        assertEquals("Edited mid-flight", server.get(id)!!.title)
        assertTrue(repository.getTask(id)!!.isStarred)
        assertFalse(client.hasDirty())
    }
}
