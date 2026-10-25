package com.kzhovn.todoapp.sync

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import com.kzhovn.todoapp.data.EventRename
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.clockTime
import android.app.TimePickerDialog
import android.os.Bundle
import androidx.compose.foundation.clickable
import com.kzhovn.todoapp.AppSettings
import com.kzhovn.todoapp.CalendarCache
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.ui.theme.LedgerBackground
import com.kzhovn.todoapp.ui.theme.LedgerInk
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerTheme
import kotlinx.coroutines.launch

class SyncSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TodoApp
        val saved = SyncSettings.config(app)
        setContent {
            LedgerTheme {
                var url by remember { mutableStateOf(saved?.url ?: "https://") }
                var token by remember { mutableStateOf(saved?.token ?: "") }
                var status by remember { mutableStateOf(SyncSettings.status(app)) }
                var syncing by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()

                Column(Modifier.fillMaxSize().background(LedgerBackground).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(Labels.SETTINGS, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = LedgerInk)
                    Spacer(Modifier.height(12.dp))
                    var rolloverHour by remember { mutableStateOf(AppSettings.rolloverHour(app)) }
                    Text(
                        "Day rolls over at ${clockTime(rolloverHour * 60)}",
                        color = LedgerInk,
                        fontSize = 15.sp,
                        modifier = Modifier.clickable {
                            TimePickerDialog(this@SyncSettingsActivity, { _, hour, _ ->
                                rolloverHour = hour
                                AppSettings.setRolloverHour(app, hour)
                                // The server needs it too, for Discord's "--d:" tasks.
                                if (SyncSettings.config(app) != null) SyncWorker.requestSoon(app)
                            }, rolloverHour, 0, true).show()
                        }
                    )
                    Text("“${Labels.TODAY_ONLY}” tasks are deleted at this time.", color = LedgerMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))
                    var reminderHour by remember { mutableStateOf(AppSettings.reminderHour(app)) }
                    Text(
                        "Reminders on a date with no time at ${clockTime(reminderHour * 60)}",
                        color = LedgerInk, fontSize = 15.sp,
                        modifier = Modifier.clickable {
                            TimePickerDialog(this@SyncSettingsActivity, { _, hour, _ ->
                                reminderHour = hour
                                AppSettings.setReminderHour(app, hour)
                                // Every date-only reminder moves to the new hour.
                                scope.launch { app.repository.getAllTasks().forEach { app.reminderScheduler.schedule(it) } }
                                if (SyncSettings.config(app) != null) SyncWorker.requestSoon(app)
                            }, reminderHour, 0, true).show()
                        }
                    )
                    Text("When it starts, before it's due, or on a day you pick, when that date has no time.", color = LedgerMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))
                    // Posted by the server's Discord bot; the setting reaches it with the next sync.
                    var digestOn by remember { mutableStateOf(AppSettings.digestOn(app)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Morning digest in Discord", color = LedgerInk, fontSize = 15.sp)
                            Text(Labels.DIGEST_CAPTION, color = LedgerMuted, fontSize = 12.sp)
                        }
                        Switch(checked = digestOn, onCheckedChange = {
                            digestOn = it
                            AppSettings.setDigestOn(app, it)
                            if (SyncSettings.config(app) != null) SyncWorker.requestSoon(app)
                        })
                    }
                    // Google Calendar's calendars (as the server last read them), each shown or hidden on every device.
                    val calendars = remember { CalendarCache.data(app).calendars }
                    var hidden by remember { mutableStateOf(CalendarCache.hidden(app)) }
                    Spacer(Modifier.height(20.dp))
                    Text(Labels.CALENDARS, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LedgerInk)
                    Text(if (calendars.isEmpty()) Labels.NO_CALENDAR else Labels.SHOW_CALENDARS, color = LedgerMuted, fontSize = 12.sp)
                    calendars.forEach { cal ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            com.kzhovn.todoapp.ui.CalendarDot(com.kzhovn.todoapp.ui.calendarColor(app, cal.id), 10)
                            Text(cal.name, color = LedgerInk, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(start = 10.dp))
                            Switch(checked = cal.id !in hidden, onCheckedChange = { shown ->
                                CalendarCache.setShown(app, cal.id, shown)
                                hidden = CalendarCache.hidden(app)
                                if (SyncSettings.config(app) != null) SyncWorker.requestSoon(app)
                            })
                        }
                    }
                    // Rename rules, edited here and kept with Save; a blank row adds one, emptying a row drops it.
                    var renames by remember { mutableStateOf(CalendarCache.renames(app) + EventRename("", "")) }
                    Spacer(Modifier.height(16.dp))
                    Text(Labels.EVENT_RENAMES, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = LedgerInk)
                    Text(Labels.EVENT_RENAMES_HINT, color = LedgerMuted, fontSize = 12.sp)
                    renames.forEachIndexed { i, rule ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            fun edit(r: EventRename) {
                                val next = renames.toMutableList().also { it[i] = r }
                                renames = if (next.last().contains.isNotBlank() || next.last().showAs.isNotBlank()) next + EventRename("", "") else next
                            }
                            OutlinedTextField(rule.contains, { edit(rule.copy(contains = it)) }, label = { Text(Labels.TITLE_CONTAINS) }, singleLine = true, modifier = Modifier.weight(1f))
                            Text("→", color = LedgerMuted, modifier = Modifier.padding(horizontal = 6.dp))
                            OutlinedTextField(rule.showAs, { edit(rule.copy(showAs = it)) }, label = { Text(Labels.SHOW_AS) }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                    Button(onClick = {
                        val kept = renames.map { EventRename(it.contains.trim(), it.showAs.trim()) }.filter { it.contains.isNotEmpty() && it.showAs.isNotEmpty() }
                        CalendarCache.setRenames(app, kept)
                        renames = kept + EventRename("", "")
                        if (SyncSettings.config(app) != null) SyncWorker.requestSoon(app)
                    }, modifier = Modifier.padding(top = 6.dp)) { Text(Labels.SAVE) }
                    Spacer(Modifier.height(20.dp))
                    Text("Sync", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LedgerInk)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        token, { token = it }, label = { Text("API token") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !syncing && url.isNotBlank() && token.isNotBlank(),
                        onClick = {
                            SyncSettings.save(app, url, token)
                            syncing = true
                            scope.launch {
                                val outcome = runCatching { app.syncClient.sync(SyncSettings.config(app)!!) }
                                SyncSettings.recordResult(app, outcome)
                                SyncWorker.ensurePeriodic(app)
                                status = SyncSettings.status(app)
                                syncing = false
                            }
                        }
                    ) { Text(if (syncing) "Syncing…" else "Save and sync now") }
                    Spacer(Modifier.height(12.dp))
                    status?.let { Text(it, color = LedgerMuted, fontSize = 13.sp) }
                }
            }
        }
    }
}
