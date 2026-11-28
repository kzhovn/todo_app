package com.kzhovn.todoapp.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kzhovn.todoapp.CalendarCache
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.contexts.ContextsActivity
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.LinkKind
import com.kzhovn.todoapp.data.linkCandidates
import com.kzhovn.todoapp.data.nearbyFirst
import com.kzhovn.todoapp.data.TaskType
import com.kzhovn.todoapp.data.formatDuration
import com.kzhovn.todoapp.focus.FocusActivity
import com.kzhovn.todoapp.notifications.PinnedTask
import com.kzhovn.todoapp.quickadd.QuickAddActivity
import com.kzhovn.todoapp.sync.SyncJson
import com.kzhovn.todoapp.ui.TaskEditViewModel.Question
import com.kzhovn.todoapp.ui.theme.LedgerBackground
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerTheme
import kotlinx.coroutines.launch

// Which of the editor's dialogs is open; only ever one at a time.
private sealed interface EditorDialog {
    data class Delete(val descendants: Int) : EditorDialog
    data class UpdateSubtasks(val question: Question.UpdateSubtasks) : EditorDialog
    data object SubtaskPicker : EditorDialog
    data object DependentPicker : EditorDialog
    data object PrerequisitePicker : EditorDialog
    data object Repeat : EditorDialog
    data object Timer : EditorDialog
    data object FolderPicker : EditorDialog
    data object NewFolder : EditorDialog
    data object ClearChecked : EditorDialog
    data class UncheckedItems(val count: Int) : EditorDialog
}

class TaskEditActivity : ComponentActivity() {
    // A new subtask, prerequisite or dependent: made with the usual quick add, in this task's folder, then
    // linked like a picked one (on Save, for a task not saved yet).
    // ponytail: the callback is lost if Android destroys this screen while quick add is open.
    private var onQuickAdded: ((List<Long>) -> Unit)? = null
    private val quickAddForResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getLongArrayExtra(QuickAddActivity.EXTRA_CREATED_IDS)?.toList()?.takeIf { it.isNotEmpty() }?.let { onQuickAdded?.invoke(it) }
        onQuickAdded = null
    }

    private fun quickAddLinked(folderId: Long?, then: (List<Long>) -> Unit) {
        onQuickAdded = then
        quickAddForResult.launch(
            Intent(this, QuickAddActivity::class.java).putExtra(QuickAddActivity.EXTRA_RETURN_IDS, true)
                .apply { folderId?.let { putExtra(QuickAddActivity.EXTRA_FOLDER_ID, it) } }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TodoApp
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
        val asTemplate = intent.getBooleanExtra(EXTRA_CREATE_AS_TEMPLATE, false)
        val initialType = if (asTemplate) TaskType.CHECKLIST else TaskType.TASK // most templates are lists (packing)
        setContent {
            LedgerTheme {
                val vm = remember { TaskEditViewModel(app.repository, app.contextRepository, taskId, initialType, asTemplate) }
                Editor(vm)
            }
        }
    }

    @Composable
    private fun Editor(vm: TaskEditViewModel) {
        val scope = rememberCoroutineScope()
        var dialog by remember { mutableStateOf<EditorDialog?>(null) }
        // Pinning takes effect at once (it's "what I'm doing now"), not on Save; a new task's, on save.
        var pinned by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { if (!vm.isNew) pinned = PinnedTask.pinnedId(this@TaskEditActivity) == vm.taskId }
        val openTask = { id: Long -> startActivity(Intent(this, TaskEditActivity::class.java).putExtra(EXTRA_TASK_ID, id)) }

        LaunchedEffect(Unit) {
            vm.load(
                draft = intent.getStringExtra(EXTRA_DRAFT)?.let { SyncJson.decodeFromString(Task.serializer(), it) },
                draftDependsOn = intent.getLongExtra(EXTRA_DRAFT_DEPENDS_ON, 0L).takeIf { it != 0L }
            )
            if (intent.getBooleanExtra(EXTRA_START_AFTER, false)) vm.dateSheet = DateSheetOpen(due = false, onLink = true)
            if (intent.getBooleanExtra(EXTRA_DUE_BEFORE, false)) vm.dateSheet = DateSheetOpen(due = true, onLink = true)
        }
        // Screens opened from here (contexts, a new subtask) are plain startActivity, so coming back
        // re-pulls what they may have changed.
        LifecycleResumeEffect(Unit) {
            scope.launch {
                vm.refreshContexts()
                if (!vm.isNew) vm.refresh()
            }
            onPauseOrDispose { }
        }

        // Complete saves any edits first (through Save's questions), then completes and closes.
        var completeAfterSave by remember { mutableStateOf(false) }
        val complete = {
            vm.completeThis { scope.launch { PinnedTask.refresh(this@TaskEditActivity); finish() } }
        }
        fun save(clearOn: List<Task> = emptyList(), fields: Set<com.kzhovn.todoapp.repository.InheritedField> = emptySet()) =
            vm.saveEdits(clearOn, fields) { savedId, _ ->
                if (vm.isNew && pinned) PinnedTask.pin(this, savedId)
                if (completeAfterSave) complete() else finish()
            }

        val onSave: () -> Unit = {
            scope.launch {
                when (val question = vm.questionBeforeSave()) {
                    null -> save()
                    // A project needs a first step: quick add it, then save with it.
                    Question.FirstStep -> {
                        Toast.makeText(this@TaskEditActivity, "A project needs a first step", Toast.LENGTH_SHORT).show()
                        quickAddLinked(vm.folderId()) { ids -> vm.pendingChildIds = vm.pendingChildIds + ids; save() }
                    }
                    is Question.UpdateSubtasks -> dialog = EditorDialog.UpdateSubtasks(question)
                }
            }
        }

        // Back saves instead of discarding (Delete is how to throw a new task away).
        BackHandler(enabled = vm.isLoaded) { if (vm.isDirty() && vm.task.title.isNotBlank()) onSave() else finish() }
        // Switching away (another app, or a screen opened from here) saves an existing task in place.
        // Skipped when saving would need a question first (a project's first step, updating subtasks).
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            if (vm.isNew || !vm.isLoaded || isFinishing || !vm.isDirty() || vm.task.title.isBlank()) return@LifecycleEventEffect
            scope.launch { if (vm.questionBeforeSave() == null) vm.saveEdits { _, _ -> } }
        }

        // A tap on empty space leaves the text field being edited (Compose keeps focus otherwise), which
        // also folds an open note back into its preview.
        val focusManager = LocalFocusManager.current
        val showBreadcrumb = !vm.isNew && vm.allById[vm.task.parentId] != null
        val snackbarHostState = remember { SnackbarHostState() }
        UndoDelete((application as TodoApp).repository, snackbarHostState, onUndone = { vm.refresh() })
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().background(LedgerBackground)
                .pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } }
                .verticalScroll(rememberScrollState())
                // The breadcrumb brings its own small gap above the title, so the top starts tighter.
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = if (showBreadcrumb) 4.dp else 16.dp)
        ) {
            if (showBreadcrumb) Breadcrumb(vm, openTask)
            // A template: Use makes a list from it, opened in its place.
            if (vm.task.isTemplate && !vm.isNew) TemplateBanner { vm.useTemplate { id -> openTask(id); finish() } }
            TitleBox(
                vm, pinned,
                onTogglePin = {
                    if (!vm.isNew) scope.launch { if (pinned) PinnedTask.unpin(this@TaskEditActivity) else PinnedTask.pin(this@TaskEditActivity, vm.taskId) }
                    pinned = !pinned
                },
                onFocus = {
                    if (!vm.isNew) startActivity(Intent(this@TaskEditActivity, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, vm.taskId))
                    else Toast.makeText(this@TaskEditActivity, "Save the task to focus on it", Toast.LENGTH_SHORT).show()
                },
                onDone = { if (vm.isLoaded && vm.task.title.isNotBlank()) onSave() }
            )
            vm.template?.let { t -> FromTemplateLine(t, onOpenTemplate = { openTask(t.id) }, onUpdate = { vm.reviewTemplateChanges() }) }
            TypeRow(vm)
            TimingSection(vm, this@TaskEditActivity, onRepeat = { dialog = EditorDialog.Repeat }, onTimer = { dialog = EditorDialog.Timer })
            PropertiesSection(
                vm,
                onPickFolder = { dialog = EditorDialog.FolderPicker },
                onManageContexts = { startActivity(Intent(this@TaskEditActivity, ContextsActivity::class.java)) }
            )
            PrioritySection(vm)
            if (vm.task.type == TaskType.CHECKLIST) ItemsSection(vm, openTask, onClearChecked = { dialog = EditorDialog.ClearChecked })
            RelatedSection(
                vm, openTask,
                onAddSubtask = { dialog = EditorDialog.SubtaskPicker },
                onAddPrerequisite = { dialog = EditorDialog.PrerequisitePicker },
                onAddDependent = { dialog = EditorDialog.DependentPicker }
            )
            SubtaskOptions(vm)
            BottomBar(
                vm,
                onDelete = { scope.launch { dialog = EditorDialog.Delete(vm.descendantCount()) } },
                onSaveAsTemplate = {
                    vm.saveAsTemplate { Toast.makeText(this@TaskEditActivity, Labels.savedAsTemplate(vm.task.title), Toast.LENGTH_SHORT).show() }
                },
                onCompleteList = {
                    val unchecked = vm.allTasks.count { it.parentId == vm.taskId && !it.isComplete }
                    if (unchecked > 0) dialog = EditorDialog.UncheckedItems(unchecked)
                    else vm.completeChecklist(moveUncheckedToNewList = false) { finish() }
                },
                onComplete = { if (vm.isDirty() && vm.task.title.isNotBlank()) { completeAfterSave = true; onSave() } else complete() },
                onSave = onSave
            )
        }
        SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter))
        }

        vm.templateChanges?.let { changes ->
            vm.template?.let { t -> UpdateTemplateSheet(t, changes, vm.allById, onUpdate = vm::updateTemplate, onDismiss = { vm.templateChanges = null }) }
        }

        vm.dateSheet?.let { DateLinkSheet(vm, it) }

        val close = { dialog = null }
        when (val d = dialog) {
            null -> {}
            is EditorDialog.Delete -> ConfirmDialog(
                title = "Delete this ${if (vm.task.type == TaskType.FOLDER) "folder" else "task"}?",
                body = if (d.descendants > 0) "This will also delete ${d.descendants} subtask${if (d.descendants == 1) "" else "s"}." else null,
                confirmLabel = Labels.DELETE,
                onConfirm = {
                    close()
                    // A new task isn't saved yet: deleting it just discards it.
                    if (vm.isNew) finish() else vm.delete { finish() }
                },
                onDismiss = close
            )
            is EditorDialog.UpdateSubtasks -> {
                val (overriding, fields) = d.question
                AlertDialog(
                    onDismissRequest = { close(); completeAfterSave = false },
                    title = { Text(Labels.UPDATE_SUBTASKS_TOO) },
                    text = { Text(Labels.subtasksOverride(overriding.size, fields.joinToString(" and ") { it.label })) },
                    confirmButton = { Button(onClick = { close(); save(overriding, fields) }) { Text(Labels.UPDATE_SUBTASKS) } },
                    dismissButton = { Button(onClick = { close(); save() }) { Text(Labels.ONLY_THIS_TASK) } }
                )
            }
            EditorDialog.SubtaskPicker -> {
                val task = vm.task
                // Existing tasks can be moved under this one (anything but its own ancestors), or a new one created.
                val candidates = remember(vm.allTasks, task.id) {
                    linkCandidates(task, LinkKind.SUBTASK, vm.allTasks, vm.dependencyEdges).filter { it.id !in vm.pendingChildIds }
                }
                TaskPickerDialog(
                    title = "Add a subtask",
                    lists = remember(candidates) { nearbyFirst(task, candidates, vm.allTasks, System.currentTimeMillis()) },
                    allById = vm.allById,
                    onPick = { close(); vm.adoptSubtask(it) },
                    onCreateNew = {
                        close()
                        if (vm.isNew) quickAddLinked(vm.folderId()) { ids -> vm.pendingChildIds = vm.pendingChildIds + ids }
                        else startActivity(Intent(this, QuickAddActivity::class.java).putExtra(QuickAddActivity.EXTRA_PARENT_ID, task.id))
                    },
                    onDismiss = close
                )
            }
            EditorDialog.DependentPicker -> {
                val task = vm.task
                val candidates = remember(vm.allTasks, vm.dependencyEdges, task.id) { vm.dependentCandidates() }
                TaskPickerDialog(
                    title = "Add a dependent task",
                    lists = remember(candidates) { nearbyFirst(task, candidates, vm.allTasks, System.currentTimeMillis()) },
                    allById = vm.allById,
                    onPick = { picked ->
                        close()
                        vm.addDependent(picked) { Toast.makeText(this, "“${picked.title}” now depends on this", Toast.LENGTH_SHORT).show() }
                    },
                    // An event as the dependent: this task is due when it starts.
                    events = upcomingEvents(),
                    onPickEvent = { close(); vm.linkEvent(it, before = true) },
                    onCreateNew = {
                        close()
                        if (vm.isNew) quickAddLinked(vm.folderId()) { ids -> vm.pendingDependentIds = vm.pendingDependentIds + ids }
                        else {
                            // The new task goes in this task's folder by default, since dependent work usually belongs together.
                            startActivity(
                                Intent(this, QuickAddActivity::class.java)
                                    .putExtra(QuickAddActivity.EXTRA_DEPENDS_ON, task.id)
                                    .apply { vm.folderId()?.let { putExtra(QuickAddActivity.EXTRA_FOLDER_ID, it) } }
                            )
                        }
                    },
                    onDismiss = close
                )
            }
            // + Prerequisite: an existing task this one waits on, or a new one.
            EditorDialog.PrerequisitePicker -> {
                val task = vm.task
                val candidates = remember(vm.allTasks, vm.dependencyEdges, task.id, vm.dependencyIds) { vm.prerequisiteCandidates() }
                TaskPickerDialog(
                    title = "Add a prerequisite",
                    lists = remember(candidates) { nearbyFirst(task, candidates, vm.allTasks, System.currentTimeMillis()) },
                    allById = vm.allById,
                    onPick = { picked -> vm.dependencyIds = vm.dependencyIds + picked.id; close() },
                    // An event as the prerequisite: this waits till it's over.
                    events = upcomingEvents(),
                    onPickEvent = { close(); vm.linkEvent(it, before = false) },
                    // Linked when the task saves, like a picked one.
                    onCreateNew = { close(); quickAddLinked(vm.folderId()) { ids -> vm.dependencyIds = vm.dependencyIds + ids } },
                    onDismiss = close
                )
            }
            EditorDialog.Repeat -> RepeatSheet(
                current = vm.recurrence,
                anchor = vm.task.startDate ?: vm.task.dueDate ?: System.currentTimeMillis(),
                onDone = { vm.recurrence = it; close() },
                onDismiss = close
            )
            EditorDialog.Timer -> TimerDialog(vm, onDismiss = close)
            EditorDialog.FolderPicker -> FolderPickerDialog(
                folders = vm.folders,
                excludeDescendantsOf = vm.task.id,
                allById = vm.allById,
                showNoFolderOption = true,
                onPick = { picked -> vm.task = vm.task.copy(parentId = picked?.id); close() },
                onDismiss = close,
                onCreateNew = { dialog = EditorDialog.NewFolder },
                selectedId = vm.task.parentId
            )
            EditorDialog.NewFolder -> TextDialog(title = "New folder", placeholder = "Folder name", confirmLabel = "Create", onDismiss = close) {
                vm.createFolder(it)
                close()
            }
            EditorDialog.ClearChecked -> ConfirmDialog(
                title = Labels.clearChecked(vm.allTasks.count { it.parentId == vm.taskId && it.isComplete }),
                body = null,
                confirmLabel = Labels.CLEAR_CHECKED,
                onConfirm = { close(); vm.clearChecked() },
                onDismiss = close
            )
            is EditorDialog.UncheckedItems -> {
                val complete = { moveToNewList: Boolean -> close(); vm.completeChecklist(moveToNewList) { finish() } }
                AlertDialog(
                    onDismissRequest = close,
                    title = { Text(Labels.COMPLETE_LIST) },
                    text = { Text(Labels.uncheckedItems(d.count)) },
                    confirmButton = { TextButton(onClick = { complete(true) }) { Text(Labels.MOVE_TO_NEW_LIST) } },
                    dismissButton = { TextButton(onClick = { complete(false) }) { Text(Labels.COMPLETE_THEM_TOO) } }
                )
            }
        }
    }

    // Start's or Due's sheet: a date, or under "After…" / "Before…" a task or event, linked as + Prerequisite /
    // + Dependent would (Before… offers only events still to start).
    @Composable
    private fun DateLinkSheet(vm: TaskEditViewModel, open: DateSheetOpen) {
        val task = vm.task
        val close = { vm.dateSheet = null }
        val candidates = remember(vm.allTasks, vm.dependencyEdges, vm.dependencyIds, task.id, open.due) {
            if (open.due) vm.dependentCandidates() else vm.prerequisiteCandidates()
        }
        DateSheet(
            title = if (open.due) Labels.DUE else Labels.START,
            linkLabel = if (open.due) Labels.DUE_BEFORE_LINK else Labels.SNOOZE_AFTER,
            value = if (open.due) task.dueDate else task.startDate,
            openOnLink = open.onLink,
            onDate = { close(); if (open.due) vm.setDue(it) else vm.setStart(it) },
            onDismiss = close
        ) {
            TaskPickerContent(
                title = null,
                lists = remember(candidates) { nearbyFirst(task, candidates, vm.allTasks, System.currentTimeMillis()) },
                allById = vm.allById,
                onPick = { close(); vm.linkFromDate(open.due, picked = it) },
                onCreateNew = null,
                events = remember(open.due) { upcomingEvents().filter { !open.due || it.start > System.currentTimeMillis() } },
                onPickEvent = { close(); vm.linkFromDate(open.due, event = it) }
            )
        }
    }

    // What Related's pickers offer to link: events not over yet, soonest first.
    private fun upcomingEvents() = System.currentTimeMillis().let { now -> CalendarCache.shownEvents(this).filter { it.end > now }.sortedBy { it.start } }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_CREATE_AS_TEMPLATE = "create_as_template"
        // An unsaved new task (Task JSON) to start from, e.g. quick add's "Edit all details".
        const val EXTRA_DRAFT = "draft"
        const val EXTRA_DRAFT_DEPENDS_ON = "draft_depends_on"
        // Opens on Start's "After…" (a row menu's "Search tasks and events…").
        const val EXTRA_START_AFTER = "start_after"
        const val EXTRA_DUE_BEFORE = "due_before"
    }
}

// A one-field dialog that holds its own text.
@Composable
private fun TextDialog(title: String, placeholder: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    TextInputDialog(title = title, placeholder = placeholder, confirmLabel = confirmLabel, value = text, onValueChange = { text = it }, onConfirm = { onConfirm(text) }, onDismiss = onDismiss)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerDialog(vm: TaskEditViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Labels.TIMER) },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Labels.TIMER_PRESETS.forEach { minutes ->
                        SelectablePill(formatDuration(minutes), selected = vm.task.durationMinutes == minutes) { vm.task = vm.task.copy(durationMinutes = minutes) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    DurationField(vm.task.durationMinutes) { vm.task = vm.task.copy(durationMinutes = it) }
                    Spacer(Modifier.width(6.dp))
                    Text("minutes", fontSize = 12.sp, color = LedgerMuted)
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Done") } }
    )
}
