package com.kzhovn.todoapp.focus

import com.kzhovn.todoapp.data.DueDates
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kzhovn.todoapp.ui.theme.LedgerSearchBackground
import com.kzhovn.todoapp.ui.renderNote
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import com.kzhovn.todoapp.AppSettings
import com.kzhovn.todoapp.data.checklistGroups
import com.kzhovn.todoapp.data.OutlinerPreferences
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.repository.focusSearch
import com.kzhovn.todoapp.repository.focusLists
import com.kzhovn.todoapp.data.defaultFolder
import com.kzhovn.todoapp.data.inMode
import com.kzhovn.todoapp.data.modeFolder
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.CurrentTask
import com.kzhovn.todoapp.repository.readFocusTimer
import kotlinx.coroutines.delay
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import android.widget.Toast
import android.app.ActivityManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.dueStatus
import com.kzhovn.todoapp.data.dueText
import com.kzhovn.todoapp.notifications.PinnedTask
import com.kzhovn.todoapp.repository.splitDoing
import com.kzhovn.todoapp.ui.TaskCheckbox
import com.kzhovn.todoapp.ui.TaskPickerDialog
import com.kzhovn.todoapp.ui.CompleteSubtasksDialog
import com.kzhovn.todoapp.data.CompleteQuestion
import com.kzhovn.todoapp.ui.TimerButton
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerAccentInk
import com.kzhovn.todoapp.ui.theme.LedgerBackground
import com.kzhovn.todoapp.ui.theme.LedgerInk
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerTheme
import kotlinx.coroutines.launch


// One task, full screen, with the app pinned (Android's screen pinning) so other apps are out of
// reach. Leaving takes typing a random sentence; finishing the task offers the next one instead.
// ponytail: pinning can still be undone with Android's own Back+Overview gesture; a real app
// blocker (usage access + overlay) is on the backlog.
class FocusActivity : ComponentActivity() {
    private var locked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TodoApp
        val repository = app.repository
        setContent {
            LedgerTheme {
                // The focus session (CurrentTask.focusSession), shared by every device: this screen
                // follows it wherever it started, and closes once it's over. Its task done, every device
                // asks what's next.
                var session by remember { mutableStateOf<Task?>(null) }
                // Bumped when a focus timer runs out, so the screen moves on to "Next or finish?".
                var timerEnded by remember { mutableStateOf(0) }
                val askNext = remember(session, timerEnded) { session?.let { CurrentTask.sessionOver(it, System.currentTimeMillis()) } == true }
                val task = session?.takeUnless { askNext }
                var effectiveDue by remember { mutableStateOf<Long?>(null) }
                // A checklist in focus: its items, to tick off here, under their sections (folded as the
                // checklist's editor has them, on this phone).
                var groups by remember { mutableStateOf<List<Pair<Task?, List<Task>>>>(emptyList()) }
                val prefs = remember { OutlinerPreferences(this@FocusActivity) }
                var folded by remember { mutableStateOf(emptySet<Long>()) }
                var candidates by remember { mutableStateOf<List<Pair<String, List<Task>>>?>(null) }
                var leaving by remember { mutableStateOf<String?>(null) }
                var adding by remember { mutableStateOf(false) }
                // The focused task's open subtasks, asked about before it's done: its id and how many.
                var subtaskQuestion by remember { mutableStateOf<Pair<Long, CompleteQuestion>?>(null) }
                // Adding from the "Focus on" picker: the new task is the one to focus on.
                var addToFocus by remember { mutableStateOf(false) }
                // "+ Timer" in the picker: what's typed is a timer to focus on, not a task.
                var addTimer by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()

                // Locked (screen pinning) whenever a session runs, wherever it was started.
                suspend fun reload() {
                    val s = repository.getFocusSession()
                    session = s
                    val all = if (s != null) repository.getAllTasks() else emptyList()
                    effectiveDue = s?.let { DueDates(all, repository.getAllDependencyEdges()).at(it) }
                    groups = s?.takeIf { it.type == TaskType.CHECKLIST }?.let { checklistGroups(it.id, all) }.orEmpty().filter { (section, its) -> section != null || its.isNotEmpty() }
                    folded = prefs.collapsedIds()
                    if (s != null && !locked) { locked = true; startLockTask() }
                }

                // Focusing pins the task, and moves the session to it on every device.
                fun focusOn(t: Task) = scope.launch {
                    repository.focus(t.id, System.currentTimeMillis())
                    PinnedTask.refresh(this@FocusActivity)
                    reload()
                }

                // Every task, for the picker's search (any open task, not just Doing or Active).
                var allTasks by remember { mutableStateOf<List<Task>>(emptyList()) }

                suspend fun pickable(finished: Task? = null): List<Pair<String, List<Task>>> {
                    val now = System.currentTimeMillis()
                    val all = repository.getAllTasks().also { allTasks = it }
                    val byId = all.associateBy { it.id }
                    val contexts = repository.getAllTaskContexts()
                    // In folder mode, the mode's tasks (its search too).
                    val mode = modeFolder(AppSettings.modeFolderId(this@FocusActivity), byId)?.id
                    val active = repository.getActiveTasksFrom(all, contexts, now).filter { inMode(it, mode, byId) }
                    val doing = splitDoing(active, now, DueDates(all, repository.getAllDependencyEdges()))
                    return focusLists(active, doing, all.filter { inMode(it, mode, byId) }, finished, byId)
                }

                // The session stays on the done task, so every device asks what's next.
                fun finish(id: Long, moveOut: Boolean) = scope.launch {
                    repository.completeChoosing(id, moveOut, System.currentTimeMillis())
                    PinnedTask.refresh(this@FocusActivity)
                    reload()
                }

                fun exit() {
                    locked = false
                    runCatching { stopLockTask() }
                    finish()
                }

                // Leaving (or "I'm done") ends the session on every device, and unpins.
                fun end() = scope.launch {
                    repository.unpin()
                    PinnedTask.refresh(this@FocusActivity)
                    exit()
                }

                // Opened on a task: focus on it. Otherwise join the running session, or ask what to focus on.
                LaunchedEffect(Unit) {
                    intent.getLongExtra(EXTRA_TASK_ID, 0L).takeIf { it != 0L }?.let {
                        repository.focus(it, System.currentTimeMillis())
                        PinnedTask.refresh(this@FocusActivity)
                    }
                    if (intent.getBooleanExtra(EXTRA_FROM_WIDGET_PICK, false)) com.kzhovn.todoapp.widget.endFocusPick(this@FocusActivity)
                    reload()
                    if (session == null) candidates = pickable()
                    // Follows changes from anywhere: the next task picked on the desktop, or the session left there.
                    app.listInputChanges().collect {
                        val had = session != null
                        reload()
                        if (had && session == null) exit()
                    }
                }
                LaunchedEffect(session?.timerEndsAt) {
                    session?.takeIf { it.type == TaskType.TIMER }?.timerEndsAt?.let { delay(it - System.currentTimeMillis()); timerEnded++ }
                }
                BackHandler(enabled = session != null) { }

                Box(Modifier.fillMaxSize().background(LedgerBackground).padding(24.dp)) {
                    task?.let { t ->
                        Column(Modifier.align(Alignment.Center).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(Labels.FOCUS, fontSize = 13.sp, color = LedgerMuted, letterSpacing = 2.sp)
                            Spacer(Modifier.height(16.dp))
                            Text(t.title, fontSize = 28.sp, fontWeight = FontWeight.Medium, color = LedgerInk, textAlign = TextAlign.Center, lineHeight = 34.sp)
                            effectiveDue?.let { due -> Text(dueText(due, System.currentTimeMillis()), fontSize = 14.sp, color = LedgerMuted, modifier = Modifier.padding(top = 8.dp)) }
                            // The note: what to ask, the number to call. Links open.
                            t.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                                Text(
                                    renderNote(notes).text, fontSize = 15.sp, lineHeight = 21.sp, color = LedgerInk,
                                    modifier = Modifier.padding(top = 16.dp).fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                                        .background(LedgerSearchBackground, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                            if (groups.isNotEmpty()) Column(Modifier.padding(top = 20.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                                groups.forEach { (section, sectionItems) ->
                                section?.let { sec ->
                                    val isFolded = sec.id in folded
                                    Text(
                                        (if (isFolded) "▸ " else "▾ ") + sec.title + "  ${sectionItems.count { it.isComplete }}/${sectionItems.size}",
                                        fontSize = 15.sp, fontWeight = FontWeight.Bold, color = LedgerMuted,
                                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp).clickable {
                                            folded = if (isFolded) folded - sec.id else folded + sec.id
                                            scope.launch { prefs.setCollapsed(sec.id, !isFolded) }
                                        }
                                    )
                                }
                                if (section == null || section.id !in folded) sectionItems.forEach { item ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TaskCheckbox(checked = item.isComplete, due = null, size = 26.dp, touchSize = 48.dp) {
                                            scope.launch { repository.toggleComplete(item.id, System.currentTimeMillis()); reload() }
                                        }
                                        Text(
                                            item.title, fontSize = 18.sp, color = if (item.isComplete) LedgerMuted else LedgerInk,
                                            textDecoration = if (item.isComplete) TextDecoration.LineThrough else null
                                        )
                                    }
                                }
                                }
                            }
                            t.durationMinutes?.let { minutes ->
                                Spacer(Modifier.height(20.dp))
                                TimerButton(t, minutes)
                            }
                            Spacer(Modifier.height(32.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TaskCheckbox(checked = false, due = effectiveDue?.let { dueStatus(it, System.currentTimeMillis()) }, size = 36.dp, touchSize = 56.dp) {
                                    // Open subtasks are asked about first, as everywhere else.
                                    scope.launch {
                                        val question = repository.completeQuestion(t.id)
                                        if (question != null) subtaskQuestion = t.id to question else finish(t.id, moveOut = false)
                                    }
                                }
                                Text("Done", fontSize = 16.sp, color = LedgerMuted)
                            }
                        }
                        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            // Capture a stray thought without leaving. A dialog here, not QuickAddActivity: that runs
                            // in its own task, which a pinned screen won't open.
                            IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = "Add a task", tint = LedgerAccent) }
                            TextButton(onClick = { leaving = FocusPhrase.random() }) { Text(Labels.LEAVE_FOCUS, color = LedgerMuted) }
                        }
                    }
                }

                // Hidden while a new task is being typed; cancelling that brings it back.
                if (!adding) candidates?.let { list ->
                    TaskPickerDialog(
                        title = Labels.FOCUS_ON,
                        lists = list,
                        allById = allTasks.associateBy { it.id },
                        chips = true,
                        searchAll = { query ->
                            val byId = allTasks.associateBy { it.id }
                            val mode = modeFolder(AppSettings.modeFolderId(this@FocusActivity), byId)?.id
                            focusSearch(allTasks, query).filter { inMode(it, mode, byId) }
                        },
                        onPick = { candidates = null; focusOn(it) },
                        onCreateNew = { adding = true; addToFocus = true },
                        onTimer = { adding = true; addTimer = true },
                        // Nothing picked: with no session there's nothing to focus on; after a task is done,
                        // the "Next or finish?" question comes back.
                        onDismiss = { candidates = null; if (session == null) exit() }
                    )
                }

                subtaskQuestion?.let { (id, question) ->
                    CompleteSubtasksDialog(
                        question,
                        onCompleteAll = { subtaskQuestion = null; finish(id, moveOut = false) },
                        onMoveOut = { subtaskQuestion = null; finish(id, moveOut = true) },
                        onDismiss = { subtaskQuestion = null }
                    )
                }

                if (askNext && candidates == null) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text(Labels.FOCUS_DONE) },
                        text = { Text(Labels.FOCUS_NEXT_OR_FINISH) },
                        confirmButton = { Button(onClick = { scope.launch { candidates = pickable(finished = session) } }) { Text("Next task") } },
                        dismissButton = { TextButton(onClick = { end() }) { Text(Labels.IM_DONE) } }
                    )
                }

                if (adding) {
                    var text by remember { mutableStateOf("") }
                    val focusOnIt = addToFocus
                    val timer = addTimer
                    val close = { adding = false; addToFocus = false; addTimer = false }
                    val add = {
                        close()
                        if (text.isNotBlank()) scope.launch {
                            val now = System.currentTimeMillis()
                            val add = repository.planQuickAdd(text, AppSettings.rolloverHour(this@FocusActivity), now)
                            if (timer) {
                                val (title, minutes) = readFocusTimer(text) { add }
                                    ?: return@launch Toast.makeText(this@FocusActivity, "Give it a length: ${Labels.TIMER_HINT}", Toast.LENGTH_SHORT).show()
                                candidates = null
                                repository.focusTimer(title, minutes, now)
                                PinnedTask.refresh(this@FocusActivity)
                                reload()
                                return@launch
                            }
                            // Into folder mode's folder or Personal unless it names a folder, like quick add with no folder chosen.
                            val folders = repository.getFolders()
                            val home = defaultFolder(folders, AppSettings.modeFolderId(this@FocusActivity))
                            val created = repository.quickAdd(add, home?.id, now)?.let { repository.getTask(it) }
                            if (focusOnIt && created != null && add.task != null) {
                                candidates = null
                                focusOn(created)
                            } else if (created != null) {
                                Toast.makeText(this@FocusActivity, add.task?.let { "Added “${it.title}”" } ?: "Added to ${created.title}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    AlertDialog(
                        onDismissRequest = close,
                        title = { Text(if (timer) "Timer to focus on" else if (focusOnIt) "New task to focus on" else "Add a task") },
                        text = {
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it },
                                placeholder = { Text(if (timer) Labels.TIMER_HINT else Labels.TITLE) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { add() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        confirmButton = { Button(onClick = add, enabled = text.isNotBlank()) { Text(if (timer) "Start" else if (focusOnIt) Labels.FOCUS else "Add") } },
                        dismissButton = { TextButton(onClick = close) { Text(Labels.CANCEL) } }
                    )
                }

                leaving?.let { phrase ->
                    var typed by remember(phrase) { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { leaving = null },
                        title = { Text("Leave focus?") },
                        text = {
                            Column {
                                Text("Type this out to leave:", fontSize = 13.sp, color = LedgerMuted)
                                Text(phrase, fontSize = 16.sp, color = LedgerInk, modifier = Modifier.padding(vertical = 8.dp))
                                OutlinedTextField(
                                    value = typed,
                                    onValueChange = { typed = it },
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = { end() },
                                enabled = FocusPhrase.matches(phrase, typed),
                                colors = ButtonDefaults.buttonColors(containerColor = LedgerAccent, contentColor = LedgerAccentInk)
                            ) { Text("Leave") }
                        },
                        dismissButton = { TextButton(onClick = { leaving = null }) { Text("Stay") } }
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_FROM_WIDGET_PICK = "from_widget_pick"
    }

    // Unpinned with Android's own gesture and back again: pin again.
    override fun onResume() {
        super.onResume()
        if (locked && getSystemService(ActivityManager::class.java).lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) startLockTask()
    }
}
