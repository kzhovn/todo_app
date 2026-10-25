package com.kzhovn.todoapp.server

import com.kzhovn.todoapp.data.CalendarData
import com.kzhovn.todoapp.data.DEFAULT_REMINDER_HOUR
import com.kzhovn.todoapp.data.EventRename
import com.kzhovn.todoapp.sync.SyncJson
import com.kzhovn.todoapp.sync.SyncRequest
import com.kzhovn.todoapp.sync.SyncResponse
import com.kzhovn.todoapp.sync.SyncRow
import com.kzhovn.todoapp.sync.diff
import com.kzhovn.todoapp.sync.merge
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

// Schema-agnostic: rows are stored as JSON field bags, so adding a column to Task needs no server
// migration. Every write bumps a global version; clients pull "everything since version N".
// ponytail: one connection behind a lock; plenty for a single user.
class Store(path: String) {
    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:$path").apply {
        createStatement().use {
            it.executeUpdate(
                """CREATE TABLE IF NOT EXISTS rows(
                    tbl TEXT NOT NULL, id INTEGER NOT NULL, fields TEXT NOT NULL, clocks TEXT NOT NULL,
                    version INTEGER NOT NULL, PRIMARY KEY(tbl, id))"""
            )
            it.executeUpdate("CREATE INDEX IF NOT EXISTS rows_version ON rows(version)")
            it.executeUpdate("CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        }
    }

    // Every row change, whether synced from a client or a server-side edit (web, bot), so the bot can
    // mirror changes back into Discord.
    @Volatile
    var onChange: ((before: SyncRow?, after: SyncRow) -> Unit)? = null

    // A synced setting (see SyncRequest): the newer one wins. 0 is "never set", so a device that hasn't
    // set it changes nothing. The rollover hour lets a tie through too, so a phone that never set it
    // still counts until the web sets it.
    private fun setNewer(key: String, setAtKey: String, value: String?, setAt: Long, tieWins: Boolean = false) = transaction {
        val current = getValue(setAtKey)?.toLongOrNull() ?: 0
        if (setAt > current || (tieWins && setAt == current)) {
            setValue(key, value)
            setValue(setAtKey, setAt.toString())
        }
    }

    fun setRolloverHour(hour: Int, setAt: Long) = setNewer(ROLLOVER_HOUR_KEY, ROLLOVER_SET_AT_KEY, hour.toString(), setAt, tieWins = true)
    private fun rolloverSetAt() = getValue(ROLLOVER_SET_AT_KEY)?.toLongOrNull() ?: 0

    // Folder mode (null: none).
    fun setMode(folderId: Long?, setAt: Long) = setNewer(MODE_FOLDER_KEY, MODE_SET_AT_KEY, folderId?.toString(), setAt)
    fun modeFolderId(): Long? = getValue(MODE_FOLDER_KEY)?.toLongOrNull()

    // Whether Discord posts the morning digest (on unless turned off).
    fun setDigestOn(on: Boolean, setAt: Long) = setNewer(DIGEST_ON_KEY, DIGEST_SET_AT_KEY, on.toString(), setAt)

    // The hour a date-only reminder goes off (see reminderTimes).
    fun setReminderHour(hour: Int, setAt: Long) = setNewer(REMINDER_HOUR_KEY, REMINDER_HOUR_SET_AT_KEY, hour.toString(), setAt)

    fun reminderHour(): Int = getValue(REMINDER_HOUR_KEY)?.toIntOrNull() ?: DEFAULT_REMINDER_HOUR
    fun reminderHourSetAt() = getValue(REMINDER_HOUR_SET_AT_KEY)?.toLongOrNull() ?: 0

    // Google Calendar: what was last read (see TaskService.setCalendar), and the calendars hidden from view.
    fun setHiddenCalendars(ids: List<String>, setAt: Long) = setNewer(HIDDEN_CALENDARS_KEY, HIDDEN_CALENDARS_SET_AT_KEY, SyncJson.encodeToString(ids), setAt)
    fun hiddenCalendars(): List<String> = getValue(HIDDEN_CALENDARS_KEY)?.let { SyncJson.decodeFromString<List<String>>(it) }.orEmpty()
    fun hiddenCalendarsSetAt() = getValue(HIDDEN_CALENDARS_SET_AT_KEY)?.toLongOrNull() ?: 0
    fun setEventRenames(rules: List<EventRename>, setAt: Long) = setNewer(EVENT_RENAMES_KEY, EVENT_RENAMES_SET_AT_KEY, SyncJson.encodeToString(rules), setAt)
    fun eventRenames(): List<EventRename> = getValue(EVENT_RENAMES_KEY)?.let { SyncJson.decodeFromString<List<EventRename>>(it) }.orEmpty()
    fun eventRenamesSetAt() = getValue(EVENT_RENAMES_SET_AT_KEY)?.toLongOrNull() ?: 0

    private var calendarCache: CalendarData? = null
    @Synchronized
    fun calendar(): CalendarData = calendarCache ?: (getValue(CALENDAR_KEY)?.let { SyncJson.decodeFromString<CalendarData>(it) } ?: CalendarData()).also { calendarCache = it }
    @Synchronized
    fun setCalendar(data: CalendarData) {
        setValue(CALENDAR_KEY, SyncJson.encodeToString(data))
        calendarCache = data
    }

    fun digestOn(): Boolean = getValue(DIGEST_ON_KEY)?.toBooleanStrictOrNull() ?: true
    fun digestSetAt() = getValue(DIGEST_SET_AT_KEY)?.toLongOrNull() ?: 0
    fun modeSetAt() = getValue(MODE_SET_AT_KEY)?.toLongOrNull() ?: 0

    // Merged rows get fresh versions, so they come back in the response too — the client needs the
    // merged result, not just what it sent.
    @Synchronized
    fun sync(request: SyncRequest): SyncResponse {
        val changed = mutableListOf<Pair<SyncRow?, SyncRow>>()
        val response = transaction {
            request.rolloverHour?.let { setRolloverHour(it, request.rolloverSetAt) }
            setMode(request.modeFolderId, request.modeSetAt)
            setDigestOn(request.digestOn, request.digestSetAt)
            request.reminderHour?.let { setReminderHour(it, request.reminderHourSetAt) }
            setHiddenCalendars(request.hiddenCalendars, request.hiddenCalendarsSetAt)
            setEventRenames(request.eventRenames, request.eventRenamesSetAt)
            request.changes.forEach { incoming ->
                val before = get(incoming.table, incoming.id)
                val after = merge(before, incoming)
                put(after)
                changed += before to after
            }
            SyncResponse(
                maxVersion(), since(request.cursor), getValue(ROLLOVER_HOUR_KEY)?.toIntOrNull(), rolloverSetAt(), modeFolderId(), modeSetAt(), digestOn(), digestSetAt(),
                reminderHour(), reminderHourSetAt(), hiddenCalendars(), hiddenCalendarsSetAt(),
                calendar().takeIf { it.version > request.calendarVersion }, eventRenames(), eventRenamesSetAt()
            )
        }
        changed.forEach { (before, after) ->
            onChange?.invoke(before, after)
        }
        return response
    }

    // A server-side edit (web, bot): stamps whichever fields changed.
    @Synchronized
    fun write(table: String, id: Long, fields: JsonObject, now: Long) {
        val current = get(table, id)
        val merged = current?.fields?.let { JsonObject(it + fields) } ?: fields
        diff(table, id, current, merged, now)?.let {
            val after = merge(current, it)
            put(after)
            onChange?.invoke(current, after)
        }
    }

    @Synchronized
    fun get(table: String, id: Long): SyncRow? =
        query("SELECT * FROM rows WHERE tbl = ? AND id = ?", table, id).firstOrNull()

    // Decoding every row's JSON is the costly part of most reads, and one page or tray refresh asks
    // for all rows several times, so they're kept (in id order). A write swaps its row into a new list
    // and a rollback drops them: the same list comes back until a write, and a row that wasn't written
    // stays the same object, which TaskService relies on to decode only what changed.
    private val allCache = mutableMapOf<String, List<SyncRow>>()

    @Synchronized
    fun all(table: String): List<SyncRow> = allCache.getOrPut(table) { query("SELECT * FROM rows WHERE tbl = ? ORDER BY id", table) }

    @Synchronized
    fun getValue(key: String): String? =
        conn.prepareStatement("SELECT v FROM kv WHERE k = ?").use { st ->
            st.setString(1, key)
            st.executeQuery().use { if (it.next()) it.getString(1) else null }
        }

    @Synchronized
    fun setValue(key: String, value: String?) {
        conn.prepareStatement(if (value == null) "DELETE FROM kv WHERE k = ?" else "INSERT OR REPLACE INTO kv VALUES(?, ?)").use {
            it.setString(1, key)
            if (value != null) it.setString(2, value)
            it.executeUpdate()
        }
    }

    @Synchronized
    fun valuesWithPrefix(prefix: String): Map<String, String> =
        conn.prepareStatement("SELECT k, v FROM kv WHERE k >= ? AND k < ?").use { st ->
            st.setString(1, prefix)
            st.setString(2, prefix + Char.MAX_VALUE)
            st.executeQuery().use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getString(2)) } }
        }

    @Synchronized
    fun <T> transaction(block: () -> T): T {
        if (!conn.autoCommit) return block() // already inside one
        conn.autoCommit = false
        try {
            return block().also { conn.commit() }
        } catch (e: Throwable) {
            conn.rollback()
            allCache.clear()
            calendarCache = null
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    private fun since(cursor: Long) = query("SELECT * FROM rows WHERE version > ? ORDER BY version", cursor)

    private fun maxVersion(): Long =
        conn.createStatement().use { st -> st.executeQuery("SELECT COALESCE(MAX(version), 0) FROM rows").use { it.next(); it.getLong(1) } }

    private fun put(row: SyncRow) {
        allCache[row.table]?.let { rows ->
            val at = rows.binarySearchBy(row.id) { it.id }
            allCache[row.table] = rows.toMutableList().apply { if (at >= 0) set(at, row) else add(-at - 1, row) }
        }
        conn.prepareStatement("INSERT OR REPLACE INTO rows VALUES(?, ?, ?, ?, ?)").use {
            it.setString(1, row.table)
            it.setLong(2, row.id)
            it.setString(3, SyncJson.encodeToString(JsonObject.serializer(), row.fields))
            it.setString(4, SyncJson.encodeToString(clockSerializer, row.clocks))
            it.setLong(5, maxVersion() + 1)
            it.executeUpdate()
        }
    }

    private fun query(sql: String, vararg args: Any): List<SyncRow> = conn.prepareStatement(sql).use { st ->
        args.forEachIndexed { i, arg -> st.setObject(i + 1, arg) }
        st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.toRow()) } }
    }

    private fun ResultSet.toRow() = SyncRow(
        table = getString("tbl"),
        id = getLong("id"),
        fields = SyncJson.decodeFromString(JsonObject.serializer(), getString("fields")),
        clocks = SyncJson.decodeFromString(clockSerializer, getString("clocks"))
    )

    companion object {
        const val ROLLOVER_HOUR_KEY = "rolloverHour"
        const val ROLLOVER_SET_AT_KEY = "rolloverSetAt"
        const val MODE_FOLDER_KEY = "modeFolderId"
        const val MODE_SET_AT_KEY = "modeSetAt"
        const val DIGEST_ON_KEY = "digestOn"
        const val DIGEST_SET_AT_KEY = "digestSetAt"
        const val REMINDER_HOUR_KEY = "reminderHour"
        const val REMINDER_HOUR_SET_AT_KEY = "reminderHourSetAt"
        const val HIDDEN_CALENDARS_KEY = "hiddenCalendars"
        const val HIDDEN_CALENDARS_SET_AT_KEY = "hiddenCalendarsSetAt"
        const val EVENT_RENAMES_KEY = "eventRenames"
        const val EVENT_RENAMES_SET_AT_KEY = "eventRenamesSetAt"
        const val CALENDAR_KEY = "calendar"
        private val clockSerializer = MapSerializer(String.serializer(), Long.serializer())
    }
}
