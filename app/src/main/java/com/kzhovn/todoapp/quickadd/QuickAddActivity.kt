package com.kzhovn.todoapp.quickadd

import com.kzhovn.todoapp.data.chipDate
import com.kzhovn.todoapp.focus.FocusActivity
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.data.defaultFolder
import com.kzhovn.todoapp.ui.theme.folderColors
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.AppSettings
import androidx.compose.material.icons.filled.AcUnit
import com.kzhovn.todoapp.ui.StarIcon
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.sync.SyncJson
import com.kzhovn.todoapp.ui.FolderPickerDialog
import com.kzhovn.todoapp.ui.PickerRow
import com.kzhovn.todoapp.ui.PropertyChip
import com.kzhovn.todoapp.ui.ReminderChip
import com.kzhovn.todoapp.ui.TaskEditActivity
import com.kzhovn.todoapp.ui.pickDate
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerBorder
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerSearchBackground
import com.kzhovn.todoapp.ui.theme.LedgerTheme
import kotlinx.coroutines.launch

// A bottom-sheet overlay (MLO-style). Launched from the widget it runs in its own task
// (manifest: empty taskAffinity), so closing it returns to the home screen, not the app.
class QuickAddActivity : ComponentActivity() {
    @OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = (application as TodoApp).repository
        val fixedParentId = intent.getLongExtra(EXTRA_PARENT_ID, 0L).takeIf { it != 0L }
        val initialFolderId = intent.getLongExtra(EXTRA_FOLDER_ID, 0L).takeIf { it != 0L }
        // "Add dependent task": the new task depends on this one.
        val dependsOnId = intent.getLongExtra(EXTRA_DEPENDS_ON, 0L).takeIf { it != 0L }
        val startStarred = intent.getBooleanExtra(EXTRA_STARRED, false)
        // Opened for a result (the task editor linking a new task): hand back what was created.
        val returnIds = intent.getBooleanExtra(EXTRA_RETURN_IDS, false)
        val created = mutableListOf<Long>()
        setContent {
            LedgerTheme {
            var title by remember { mutableStateOf(startText()) }
            var starred by remember { mutableStateOf(startStarred) }
            var startDate by remember { mutableStateOf<Long?>(null) }
            // The calendar's "Add to Oct 20…": due that day.
            var dueDate by remember { mutableStateOf(intent.getLongExtra(EXTRA_DUE, 0L).takeIf { it != 0L }) }
            var folder by remember { mutableStateOf<Task?>(null) }
            var showFolderPicker by remember { mutableStateOf(false) }
            var folders by remember { mutableStateOf<List<Task>>(emptyList()) }
            var todayOnly by remember { mutableStateOf(false) }
            // The Remind chip's choices, in a Task's reminder fields.
            var remind by remember { mutableStateOf(Task(title = "")) }
            var dependsOnTitle by remember { mutableStateOf<String?>(null) }
            // The Type chip: what the text asks for (typedType), or what was picked on it since the text last changed that.
            var type by remember { mutableStateOf(typedType(title, System.currentTimeMillis())) }
            var showTypeMenu by remember { mutableStateOf(false) }
            // Adding a subtask: the task it goes under.
            var parent by remember { mutableStateOf<Task?>(null) }
            val focus = remember { FocusRequester() }
            val folderColorsOf = remember(folders) { folderColors(folders.filter { it.type == TaskType.FOLDER }) }

            LaunchedEffect(Unit) {
                // Projects and checklists too: picking a checklist makes the text its new items ("milk, eggs").
                folders = quickAddTargets(repository.getAllTasks())
                // With no folder asked for, new tasks land in folder mode's folder, or Personal (if it exists),
                // as Discord adds do.
                folder = if (initialFolderId != null) folders.firstOrNull { it.id == initialFolderId }
                else defaultFolder(folders, AppSettings.modeFolderId(this@QuickAddActivity))
                dependsOnTitle = dependsOnId?.let { repository.getTask(it)?.title }
                parent = fixedParentId?.let { repository.getTask(it) }
                focus.requestFocus()
            }

            // Everything the text asks for (the syntax every device shares), plus what's set on the chips.
            suspend fun buildAdd(): QuickAdd {
                // Read before suspending: "hold to add another" clears the form straight after.
                val text = title; val star = starred; val start = startDate; val due = dueDate; val today = todayOnly; val chip = folder; val kind = type; val reminder = remind
                val now = System.currentTimeMillis()
                val rollover = AppSettings.rolloverHour(this@QuickAddActivity)
                if (fixedParentId == null) chipItems(text, chip)?.let { return it }
                val add = repository.planQuickAdd(text, rollover, now).withChips(star, start, due, today, chip, now, rollover, kind, reminder)
                // Adding a subtask fixes the parent to the task it was launched from.
                return if (fixedParentId == null) add else add.copy(task = add.task?.copy(parentId = fixedParentId))
            }

            // keepOpen: "hold to add another" saves and clears the form for the next task. The
            // folder stays, since a burst of adds usually goes to the same place.
            fun create(keepOpen: Boolean) {
                if (title.isBlank()) return
                lifecycleScope.launch {
                    val add = buildAdd()
                    val id = repository.quickAdd(add, defaultParent = null, System.currentTimeMillis()) ?: return@launch
                    if (add.task != null) dependsOnId?.let { repository.addDependency(id, it) }
                    if (add.task != null && returnIds) {
                        created += id
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_CREATED_IDS, created.toLongArray()))
                    }
                    // "-f": every device goes into focus on it, this one included.
                    if (add.focus) startActivity(Intent(this@QuickAddActivity, FocusActivity::class.java))
                    // A project needs a first step, as in the editor: straight on to its subtasks.
                    else if (!keepOpen && !returnIds && add.task?.type == TaskType.PROJECT && add.steps.isEmpty())
                        startActivity(Intent(this@QuickAddActivity, QuickAddActivity::class.java).putExtra(EXTRA_PARENT_ID, id))
                    if (keepOpen) {
                        Toast.makeText(this@QuickAddActivity, add.task?.let { "Added “${it.title}”" } ?: "Added ${add.items.size} items", Toast.LENGTH_SHORT).show()
                    } else {
                        finish()
                    }
                }
                if (keepOpen) {
                    title = ""; starred = startStarred; startDate = null; dueDate = null; todayOnly = false; remind = Task(title = ""); type = TaskType.TASK
                    focus.requestFocus()
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LedgerSearchBackground, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                dependsOnTitle?.let { Text("Depends on: $it", color = LedgerMuted, fontSize = 12.sp) }
                // A checklist's (or section's) "add" makes items, which have no type to pick.
                val addsItems = parent?.type == TaskType.CHECKLIST || parent?.type == TaskType.SECTION
                if (!addsItems) parent?.let { Text(Labels.subtasksOf(it.title), color = LedgerMuted, fontSize = 12.sp) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        value = title,
                        onValueChange = {
                            val now = System.currentTimeMillis()
                            typedType(it, now).let { typed -> if (typed != typedType(title, now)) type = typed }
                            title = it
                        },
                        placeholder = { Text(Labels.TITLE) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { create(keepOpen = false) }),
                        modifier = Modifier.weight(1f).focusRequester(focus)
                    )
                    if (type != TaskType.WAITING) IconButton(onClick = { starred = !starred }) {
                        StarIcon(starred)
                    }
                }
                // Wraps: a set date and a folder name don't fit one line, and a Row squeezed the last chip.
                FlowRow(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!addsItems && folder?.type != TaskType.CHECKLIST) {
                        PropertyChip(
                            label = Labels.typeName(type),
                            valueText = Labels.typeName(type).takeIf { type != TaskType.TASK },
                            icon = typeIcon(type),
                            onClick = { showTypeMenu = true },
                            showLabelWhenSet = false,
                            picker = true
                        )
                    }
                    PropertyChip(
                        label = Labels.START,
                        valueText = startDate?.let(::chipDate),
                        icon = Icons.Filled.Event,
                        onClick = { pickDate(this@QuickAddActivity, startDate, title = Labels.START) { startDate = it } },
                        showLabelWhenSet = false
                    )
                    // A folder has no due date.
                    if (type != TaskType.FOLDER) PropertyChip(
                        label = Labels.DUE,
                        valueText = dueDate?.let(::chipDate),
                        icon = Icons.Filled.Flag,
                        onClick = { pickDate(this@QuickAddActivity, dueDate, title = Labels.DUE) { dueDate = it } },
                        showLabelWhenSet = false
                    )
                    // As in the editor: only a plain task takes a reminder.
                    if (!addsItems && type == TaskType.TASK && folder?.type != TaskType.CHECKLIST)
                        ReminderChip(remind.copy(startDate = startDate, dueDate = dueDate), this@QuickAddActivity) { remind = it(remind) }
                    PropertyChip(
                        label = Labels.TODAY_ONLY,
                        valueText = Labels.TODAY_ONLY.takeIf { todayOnly },
                        icon = Icons.Filled.AcUnit,
                        onClick = { todayOnly = !todayOnly },
                        iconOnly = true
                    )
                    if (fixedParentId == null) {
                        PropertyChip(
                            label = Labels.FOLDER,
                            valueText = folder?.title,
                            icon = Icons.Filled.Folder,
                            onClick = { showFolderPicker = true },
                            showLabelWhenSet = false,
                            tint = folder?.let { folderColorsOf[it.id] } ?: LedgerAccent
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Opens the full editor on an unsaved draft of what's typed so far; backing out of
                    // the editor leaves nothing behind. Not when opened for a result: what that editor
                    // saved couldn't be handed back.
                    if (!returnIds) TextButton(onClick = {
                        lifecycleScope.launch {
                            val draft = buildAdd().task ?: Task(title = title)
                            startActivity(
                                Intent(this@QuickAddActivity, TaskEditActivity::class.java)
                                    .putExtra(TaskEditActivity.EXTRA_DRAFT, SyncJson.encodeToString(Task.serializer(), draft))
                                    .apply { dependsOnId?.let { putExtra(TaskEditActivity.EXTRA_DRAFT_DEPENDS_ON, it) } }
                            )
                            finish()
                        }
                    }) {
                        Text("EDIT ALL DETAILS", color = LedgerAccent, fontWeight = FontWeight.Bold)
                    }
                    // Material buttons have no long-press, hence a clickable column styled to match.
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .combinedClickable(
                                enabled = title.isNotBlank(),
                                onClick = { create(keepOpen = false) },
                                onLongClick = { create(keepOpen = true) }
                            )
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "CREATE",
                            color = if (title.isNotBlank()) LedgerAccent else LedgerBorder,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text("Hold to add another", color = LedgerMuted, fontSize = 11.sp)
                    }
                }
            }

            // A dialog like the folder picker's: a DropdownMenu took the keyboard's focus and shrank the sheet.
            if (showTypeMenu) AlertDialog(
                onDismissRequest = { showTypeMenu = false },
                confirmButton = {},
                title = { Text(Labels.TYPE) },
                text = {
                    Column {
                        Labels.TYPES.forEach { (t, name) ->
                            PickerRow(name, typeIcon(t), LedgerMuted, depth = 0, selected = t == type) { type = t; showTypeMenu = false }
                        }
                    }
                }
            )
            if (showFolderPicker) {
                // A new folder can go at the top, but not into a checklist.
                FolderPickerDialog(
                    folders = if (type == TaskType.FOLDER) folders.filter { it.type == TaskType.FOLDER } else folders,
                    showNoFolderOption = type == TaskType.FOLDER,
                    onPick = { picked -> folder = picked; showFolderPicker = false },
                    onDismiss = { showFolderPicker = false },
                    selectedId = folder?.id
                )
            }
            }
        }
        // The dialog theme otherwise centres a narrow window; this makes it a full-width bottom sheet.
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.BOTTOM)
    }

    // Another app's "Set a reminder" (Messages' "can you remember to…"): its title, reminding at its time.
    // Shared to Raspberry: its subject or text, with the link as the note.
    private fun startText(): String = when (intent.action) {
        Intent.ACTION_CREATE_REMINDER -> QuickAddParser.reminderText(
            intent.getStringExtra(Intent.EXTRA_TITLE) ?: intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
            intent.getLongExtra(Intent.EXTRA_TIME, 0L).takeIf { it > 0L }
        )
        Intent.ACTION_SEND -> QuickAddParser.sharedText(
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        )
        else -> intent.getStringExtra(EXTRA_TEXT).orEmpty()
    }

    private fun typeIcon(type: TaskType) = when (type) {
        TaskType.PROJECT -> Icons.Filled.AccountTree
        TaskType.CHECKLIST -> Icons.Filled.Checklist
        TaskType.FOLDER -> Icons.Filled.Folder
        TaskType.WAITING -> Icons.Outlined.HourglassEmpty
        else -> Icons.Outlined.RadioButtonUnchecked
    }

    companion object {
        const val EXTRA_PARENT_ID = "parent_id"
        const val EXTRA_DUE = "due"
        // Text to start with (a waiting item's "Follow up").
        const val EXTRA_TEXT = "text"
        const val EXTRA_FOLDER_ID = "folder_id"
        const val EXTRA_DEPENDS_ON = "depends_on"
        const val EXTRA_STARRED = "starred"
        const val EXTRA_RETURN_IDS = "return_ids"
        const val EXTRA_CREATED_IDS = "created_ids"
    }
}
