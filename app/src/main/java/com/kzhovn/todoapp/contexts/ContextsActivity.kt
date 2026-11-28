package com.kzhovn.todoapp.contexts

import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.kzhovn.todoapp.repository.ContextStates
import com.kzhovn.todoapp.CalendarCache
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.forcedChoices
import com.kzhovn.todoapp.ui.HeldRangeSheet
import com.kzhovn.todoapp.data.scheduleText
import com.kzhovn.todoapp.data.rangeText
import com.kzhovn.todoapp.data.HeldRange
import com.kzhovn.todoapp.data.forcedShown
import com.kzhovn.todoapp.data.clockTime
import androidx.core.content.ContextCompat
import androidx.compose.material3.TextButton
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import android.app.TimePickerDialog
import android.net.wifi.WifiManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.data.ContextTimeWindow
import com.kzhovn.todoapp.data.ContextType
import com.kzhovn.todoapp.data.TaskContext
import com.kzhovn.todoapp.data.contextProblem
import com.kzhovn.todoapp.data.describeContext
import com.kzhovn.todoapp.data.deleteContextQuestion
import com.kzhovn.todoapp.ui.ConfirmDialog
import com.kzhovn.todoapp.ui.DayOfWeekToggle
import com.kzhovn.todoapp.ui.SelectablePill
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerAccentInk
import com.kzhovn.todoapp.ui.theme.LedgerBackground
import com.kzhovn.todoapp.ui.theme.LedgerBorder
import com.kzhovn.todoapp.ui.theme.LedgerInk
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerOverdue
import com.kzhovn.todoapp.ui.theme.LedgerTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
class ContextsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CONTEXT_ID = "context_id"
    }

    // "Allow all the time" location, so place contexts update while the app is in the background.
    private val backgroundGranted = mutableStateOf(true)
    private val locationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        checkBackgroundLocation()
        (application as TodoApp).startWifiMonitor()
    }

    private fun checkBackgroundLocation() {
        backgroundGranted.value = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    override fun onResume() {
        super.onResume()
        checkBackgroundLocation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val contextRepository = (application as TodoApp).contextRepository
        val wifiManager = getSystemService(WifiManager::class.java)
        setContent {
            LedgerTheme {
            var contexts by remember { mutableStateOf<List<TaskContext>>(emptyList()) }
            var editingContextId by remember { mutableStateOf<Long?>(null) }
            var name by remember { mutableStateOf("") }
            var type by remember { mutableStateOf(ContextType.PLACE) }
            var wifiSsid by remember { mutableStateOf<String?>(null) }
            var wifiSsidError by remember { mutableStateOf<String?>(null) }
            var windows by remember { mutableStateOf<List<ContextTimeWindow>>(emptyList()) }
            // An Events context's calendars, title words and Busy only; any context's "off while" Events contexts.
            var calendarIds by remember { mutableStateOf<List<String>>(emptyList()) }
            var titleWords by remember { mutableStateOf("") }
            var busyOnly by remember { mutableStateOf(true) }
            var offWhile by remember { mutableStateOf<List<Long>>(emptyList()) }
            var heldRanges by remember { mutableStateOf<List<HeldRange>>(emptyList()) }
            var addingRange by remember { mutableStateOf(false) }
            val calendars = remember { CalendarCache.data(this@ContextsActivity).calendars }
            // Preserves the stored satisfaction state while editing a PLACE context, since
            // wifiSsid gets prefilled from the saved row (not freshly captured) and may not
            // reflect the network the device is on right now.
            var editingIsCurrentlySatisfied by remember { mutableStateOf(false) }
            var contextPendingDelete by remember { mutableStateOf<TaskContext?>(null) }
            val scope = rememberCoroutineScope()

            // Each context's time windows, for its line in the list (describeContext, as on the web).
            var windowsOf by remember { mutableStateOf<Map<Long, List<ContextTimeWindow>>>(emptyMap()) }
            suspend fun refresh() {
                contexts = contextRepository.getAllContexts()
                windowsOf = contexts.associate { it.id to contextRepository.getTimeWindows(it.id) }
            }
            LaunchedEffect(Unit) { refresh() }
            // "Off until 3:00 PM (Dentist)": the events deciding a context now.
            val states = remember(contexts, windowsOf) { ContextStates(contexts, windowsOf.values.flatten(), CalendarCache.events(this@ContextsActivity), System.currentTimeMillis()) }

            fun resetForm() {
                editingContextId = null; name = ""; type = ContextType.PLACE
                wifiSsid = null; windows = emptyList(); wifiSsidError = null
                calendarIds = emptyList(); titleWords = ""; busyOnly = true; offWhile = emptyList(); heldRanges = emptyList()
            }

            fun loadForEdit(ctx: TaskContext) {
                scope.launch {
                    editingContextId = ctx.id
                    name = ctx.name
                    type = ctx.type
                    wifiSsid = ctx.wifiSsid
                    wifiSsidError = null
                    editingIsCurrentlySatisfied = ctx.isCurrentlySatisfied
                    calendarIds = ctx.calendarIds; titleWords = ctx.titleWords.orEmpty(); busyOnly = ctx.busyOnly; offWhile = ctx.offWhile
                    heldRanges = ctx.heldRanges.filter { it.until > System.currentTimeMillis() }
                    windows = if (ctx.type == ContextType.TIME) contextRepository.getTimeWindows(ctx.id) else emptyList()
                }
            }

            // The side menu's "Edit Work…": that one, open in the form.
            LaunchedEffect(contexts) {
                val id = intent.getLongExtra(EXTRA_CONTEXT_ID, 0L)
                contexts.firstOrNull { it.id == id }?.let { loadForEdit(it); intent.removeExtra(EXTRA_CONTEXT_ID) }
            }

            Column(modifier = Modifier.fillMaxSize().background(LedgerBackground).padding(16.dp)) {
                Text("Contexts", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = LedgerInk)
                Spacer(Modifier.height(12.dp))
                if (!backgroundGranted.value && contexts.any { it.type == ContextType.PLACE }) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                        Text(
                            "Place contexts only update while the app is open. Set location to “Allow all the time” so they follow you in the background.",
                            fontSize = 13.sp, color = LedgerMuted, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            // Android only offers "all the time" once "while in use" is granted.
                            val fine = ContextCompat.checkSelfPermission(this@ContextsActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            locationLauncher.launch(if (fine) Manifest.permission.ACCESS_BACKGROUND_LOCATION else Manifest.permission.ACCESS_FINE_LOCATION)
                        }) { Text("Allow") }
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(contexts, key = { it.id }) { ctx ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clickable { loadForEdit(ctx) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${ctx.name} — " + listOfNotNull(describeContext(ctx, windowsOf[ctx.id].orEmpty(), calendars, contexts), states.eventStateText(ctx.id), scheduleText(ctx, System.currentTimeMillis())).joinToString(" · "),
                                    fontSize = 14.sp, color = LedgerInk
                                )
                                Row(modifier = Modifier.padding(top = 4.dp)) {
                                    forcedChoices(ctx).forEach { (value, label) ->
                                        SelectablePill(label = label, selected = forcedShown(ctx) == value, fontSize = 12.sp, verticalPadding = 3.dp, onClick = {
                                            scope.launch { contextRepository.setForced(ctx.id, value); refresh() }
                                        })
                                        Spacer(Modifier.width(6.dp))
                                    }
                                }
                            }
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Delete ${ctx.name}",
                                tint = LedgerOverdue,
                                modifier = Modifier.clickable { contextPendingDelete = ctx }
                            )
                        }
                    }
                }
                HorizontalDivider(color = LedgerBorder)
                Spacer(Modifier.height(12.dp))
                Text(
                    if (editingContextId == null) Labels.NEW_CONTEXT else "Edit context",
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, color = LedgerInk
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, placeholder = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectablePill(label = Labels.PLACE_CONTEXT, selected = type == ContextType.PLACE, onClick = { type = ContextType.PLACE })
                    SelectablePill(label = Labels.TIME_CONTEXT, selected = type == ContextType.TIME, onClick = { type = ContextType.TIME })
                    SelectablePill(label = Labels.LABEL_CONTEXT, selected = type == ContextType.LABEL, onClick = { type = ContextType.LABEL })
                    SelectablePill(label = Labels.EVENTS_CONTEXT, selected = type == ContextType.EVENTS, onClick = { type = ContextType.EVENTS })
                }
                Spacer(Modifier.height(8.dp))
                if (type == ContextType.PLACE) {
                    Column {
                        Button(onClick = {
                            val ssid = wifiManager?.connectionInfo?.ssid?.trim('"')
                            if (ssid == null || ssid == WifiManager.UNKNOWN_SSID) {
                                wifiSsid = null
                                wifiSsidError = "Couldn't read your network name — check that Location " +
                                    "is turned on and this app has Location permission, then try again."
                            } else {
                                wifiSsid = ssid
                                wifiSsidError = null
                                // Captured from the network the phone is on, so the place holds right now.
                                editingIsCurrentlySatisfied = true
                            }
                        }) {
                            Text(wifiSsid?.let { "Network: $it" } ?: "Use current network")
                        }
                        wifiSsidError?.let { error ->
                            Text(
                                error,
                                fontSize = 11.sp,
                                color = LedgerOverdue,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                } else if (type == ContextType.EVENTS) {
                    Column {
                        Text(Labels.DURING_EVENTS_ON, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LedgerInk)
                        if (calendars.isEmpty()) Text(Labels.NO_CALENDAR, fontSize = 13.sp, color = LedgerMuted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                            calendars.forEach { cal ->
                                SelectablePill(label = cal.name, selected = cal.id in calendarIds, onClick = { calendarIds = if (cal.id in calendarIds) calendarIds - cal.id else calendarIds + cal.id })
                            }
                        }
                        OutlinedTextField(value = titleWords, onValueChange = { titleWords = it }, placeholder = { Text(Labels.TITLED_WITH) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = busyOnly, onCheckedChange = { busyOnly = it })
                            Text(Labels.ONLY_BUSY_EVENTS, fontSize = 14.sp, color = LedgerInk)
                        }
                    }
                } else if (type == ContextType.TIME) {
                    Column {
                        windows.forEachIndexed { index, window ->
                            WindowRow(
                                window = window,
                                activity = this@ContextsActivity,
                                onChange = { updated -> windows = windows.toMutableList().also { it[index] = updated } },
                                onRemove = { windows = windows.toMutableList().also { it.removeAt(index) } }
                            )
                        }
                        Text(
                            "+ Add window",
                            color = LedgerAccent,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable {
                                    windows = windows + ContextTimeWindow(contextId = editingContextId ?: 0, windowStartMinute = 540, windowEndMinute = 1020)
                                }
                                .padding(vertical = 6.dp)
                        )
                    }
                }
                // Only Events contexts turn others off (one level: see ContextStates).
                val eventsContexts = contexts.filter { it.type == ContextType.EVENTS && it.id != editingContextId }
                if (eventsContexts.isNotEmpty()) {
                    Text(Labels.OFF_WHILE, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LedgerInk, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                        eventsContexts.forEach { e ->
                            SelectablePill(label = "@${e.name}", selected = e.id in offWhile, onClick = { offWhile = if (e.id in offWhile) offWhile - e.id else offWhile + e.id })
                        }
                    }
                }
                // Dates it's held Off (or On) ahead of time; a filter-only one only goes Off. Ended ones are dropped on Save.
                Text(Labels.OFF_FOR_DATES, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LedgerInk, modifier = Modifier.padding(top = 8.dp))
                val now = System.currentTimeMillis()
                heldRanges.forEachIndexed { i, r ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        SelectablePill(label = Labels.CONTEXT_FORCED.first { it.first == r.on }.second, selected = true, fontSize = 12.sp, verticalPadding = 3.dp, onClick = {
                            if (type != ContextType.LABEL) heldRanges = heldRanges.toMutableList().also { it[i] = r.copy(on = !r.on) }
                        })
                        Text(rangeText(r), fontSize = 14.sp, color = LedgerInk, modifier = Modifier.padding(start = 8.dp))
                        if (now >= r.from && now < r.until) Text(" now", fontSize = 11.sp, color = LedgerMuted)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Filled.Close, contentDescription = "Remove", tint = LedgerOverdue, modifier = Modifier.clickable { heldRanges = heldRanges - r })
                    }
                }
                Text(Labels.ADD_DATES, color = LedgerAccent, fontSize = 13.sp, modifier = Modifier.clickable { addingRange = true }.padding(vertical = 6.dp))
                if (addingRange) HeldRangeSheet(onSave = { heldRanges = (heldRanges + it).sortedBy { r -> r.from }; addingRange = false }, onDismiss = { addingRange = false })
                Spacer(Modifier.height(12.dp))
                Row {
                    Button(
                        onClick = {
                            scope.launch {
                                val contextToSave = TaskContext(
                                    id = editingContextId ?: 0,
                                    name = name,
                                    type = type,
                                    wifiSsid = if (type == ContextType.PLACE) wifiSsid else null,
                                    calendarIds = if (type == ContextType.EVENTS) calendarIds else emptyList(),
                                    titleWords = titleWords.trim().takeIf { it.isNotEmpty() && type == ContextType.EVENTS },
                                    busyOnly = type != ContextType.EVENTS || busyOnly,
                                    offWhile = offWhile,
                                    heldRanges = heldRanges.filter { it.until > System.currentTimeMillis() }.map { if (type == ContextType.LABEL) it.copy(on = false) else it },
                                    isCurrentlySatisfied = if (editingContextId != null) {
                                        editingIsCurrentlySatisfied
                                    } else {
                                        type == ContextType.PLACE && wifiSsid != null
                                    }
                                )
                                contextRepository.saveContext(contextToSave, windows)
                                refresh()
                                resetForm()
                            }
                        },
                        enabled = contextProblem(TaskContext(name = name, type = type, wifiSsid = wifiSsid, calendarIds = calendarIds), windows) == null,
                        colors = ButtonDefaults.buttonColors(containerColor = LedgerAccent, contentColor = LedgerAccentInk)
                    ) {
                        Text(if (editingContextId == null) Labels.CREATE else Labels.SAVE)
                    }
                    if (editingContextId != null) {
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { resetForm() }) { Text(Labels.CANCEL) }
                    }
                }
            }
            contextPendingDelete?.let { ctx ->
                ConfirmDialog(
                    title = "Delete this context?",
                    body = deleteContextQuestion(ctx.name),
                    confirmLabel = Labels.DELETE,
                    onConfirm = {
                        contextPendingDelete = null
                        scope.launch {
                            contextRepository.deleteContext(ctx.id)
                            refresh()
                            if (editingContextId == ctx.id) resetForm()
                        }
                    },
                    onDismiss = { contextPendingDelete = null }
                )
            }
            }
        }
    }
}

@Composable
private fun WindowRow(
    window: ContextTimeWindow,
    activity: android.app.Activity,
    onChange: (ContextTimeWindow) -> Unit,
    onRemove: () -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { pickTime(activity, window.windowStartMinute) { onChange(window.copy(windowStartMinute = it)) } }) {
                Text(clockTime(window.windowStartMinute))
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { pickTime(activity, window.windowEndMinute) { onChange(window.copy(windowEndMinute = it)) } }) {
                Text(clockTime(window.windowEndMinute))
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Filled.Close,
                contentDescription = "Remove window",
                tint = LedgerOverdue,
                modifier = Modifier.clickable { onRemove() }
            )
        }
        DayOfWeekToggle(window.daysMask) { onChange(window.copy(daysMask = it)) }
    }
}

// Opens on the window's current time.
private fun pickTime(activity: android.app.Activity, minuteOfDay: Int, onPicked: (Int) -> Unit) {
    TimePickerDialog(activity, { _, hour, minute -> onPicked(hour * 60 + minute) }, minuteOfDay / 60, minuteOfDay % 60, true).show()
}
