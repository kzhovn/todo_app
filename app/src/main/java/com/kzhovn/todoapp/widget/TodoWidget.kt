package com.kzhovn.todoapp.widget

import kotlinx.coroutines.flow.debounce
import com.kzhovn.todoapp.data.Labels
import androidx.compose.ui.graphics.Color
import com.kzhovn.todoapp.data.isUnder
import com.kzhovn.todoapp.data.modeFolder
import com.kzhovn.todoapp.AppSettings
import androidx.glance.appwidget.updateAll
import androidx.glance.text.TextDecoration
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.kzhovn.todoapp.sync.SyncWorker
import com.kzhovn.todoapp.sync.SyncSettings
import com.kzhovn.todoapp.R
import androidx.glance.ImageProvider
import androidx.glance.Image
import com.kzhovn.todoapp.data.DueStatus
import com.kzhovn.todoapp.notifications.TaskTimer
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import com.kzhovn.todoapp.ui.CompleteAskActivity
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.map
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.MainActivity
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.quickadd.QuickAddActivity
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.focus.FocusActivity
import com.kzhovn.todoapp.data.pinnedTask
import com.kzhovn.todoapp.repository.DoingLists
import com.kzhovn.todoapp.repository.splitDoing
import com.kzhovn.todoapp.data.DueDates
import com.kzhovn.todoapp.ui.TaskEditActivity
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerAccentSoft
import com.kzhovn.todoapp.ui.theme.LedgerBackground
import com.kzhovn.todoapp.ui.theme.LedgerBorder
import com.kzhovn.todoapp.ui.theme.LedgerInk
import com.kzhovn.todoapp.ui.theme.LedgerMuted

val taskIdKey = ActionParameters.Key<Long>("task_id")

enum class WidgetMode(val label: String) { DOING(Labels.DOING), ACTIVE(Labels.ACTIVE), ALL(Labels.ALL) }

val WIDGET_MODE_KEY = stringPreferencesKey("mode")
val WIDGET_FOLDER_KEY = longPreferencesKey("folder")
// Rows whose subtasks/items are expanded in place, per widget.
val WIDGET_EXPANDED_KEY = stringSetPreferencesKey("expanded")
// The header's ◎ with nothing pinned: the next row tapped opens focus on it (FocusActivity ends it, endFocusPick).
val WIDGET_FOCUS_PICK_KEY = booleanPreferencesKey("focusPick")
// Doing's "+ 4 repeats · 3 coming up" tapped open; folded again whenever the screen goes off (foldHeld).
val WIDGET_HELD_OPEN_KEY = booleanPreferencesKey("heldOpen")

fun Preferences.widgetMode(): WidgetMode =
    this[WIDGET_MODE_KEY]?.let { runCatching { WidgetMode.valueOf(it) }.getOrNull() } ?: WidgetMode.DOING

private fun fixed(color: androidx.compose.ui.graphics.Color) = ColorProvider(day = color, night = color)

class TodoWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, id)
        val mode = prefs.widgetMode()
        val folderId = prefs[WIDGET_FOLDER_KEY]

        val repository = (context.applicationContext as TodoApp).repository
        // The rows, the header, Doing's line for what it holds below the main list, and the pinned task (◎ focuses it).
        suspend fun load(): WidgetData {
            val now = System.currentTimeMillis()
            val allTasks = repository.listedTasks(now)
            val allById = allTasks.associateBy { it.id }
            val edges = repository.getAllDependencyEdges()
            var doing: DoingLists? = null
            val listed = when (mode) {
                WidgetMode.ALL -> TodoWidgetPresenter.allOpen(allTasks, allById)
                else -> {
                    val active = repository.getActiveTasksFrom(allTasks, repository.getAllTaskContexts(), now)
                    if (mode == WidgetMode.ACTIVE) active else splitDoing(active, now, DueDates(allTasks, edges)).also { doing = it }.main
                }
            }
            // A widget fixed to a folder keeps it; otherwise it follows folder mode.
            val shownFolder = folderId ?: modeFolder(AppSettings.modeFolderId(context), allById)?.id
            fun List<Task>.shown() = filter { shownFolder == null || isUnder(it, shownFolder, allById) }
            val tasks = listed.shown()
            val held = doing?.let { Labels.doingHeld(it.repeats.shown().size, it.comingUp.shown().size) }
            val heldSections = doing?.let { d ->
                listOf(Labels.REPEATS to d.repeats, Labels.COMING_UP to d.comingUp)
                    .map { (name, list) -> name to TodoWidgetPresenter.rows(list.shown(), allTasks, edges, now, urgentOnTop = true) }
                    .filter { it.second.isNotEmpty() }
            }.orEmpty()
            val folderName = shownFolder?.let { allById[it]?.title }
            return WidgetData(
                TodoWidgetPresenter.rows(tasks, allTasks, edges, now, urgentOnTop = mode != WidgetMode.ALL),
                // How many it holds, beside its name: "ACTIVE 17 · Work".
                "${mode.label.uppercase()} ${tasks.size}" + folderName?.let { " · $it" }.orEmpty(),
                held,
                pinnedTask(allTasks)?.id,
                heldSections
            )
        }
        val initial = load()
        // Reloaded whenever a task, context or dependency changes. A widget's session outlives a single
        // update(), which only recomposes it, so data loaded once would go stale.
        // Debounced, as TodoApp's redraw is: a sync writes many rows in a burst.
        val updates = (context.applicationContext as TodoApp).listInputChanges().debounce(300).map { load() }

        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        // The data Uri keeps each widget's PendingIntent distinct, so every widget opens its own settings.
        val configIntent = Intent(context, WidgetConfigActivity::class.java)
            .setData(Uri.parse("todowidget://config/$appWidgetId"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)

        // CLEAR_TOP|SINGLE_TOP reuses a running app screen (delivered to onNewIntent) instead of just
        // bringing it forward on whatever tab it was showing.
        val openListIntent = Intent(context, MainActivity::class.java)
            .setData(Uri.parse("todowidget://open/$appWidgetId"))
            .putExtra(MainActivity.EXTRA_MODE, mode.name)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        provideContent {
            val (rows, header, held, pinnedId, heldSections) = updates.collectAsState(initial).value
            val picking = currentState(WIDGET_FOCUS_PICK_KEY) == true
            val heldOpen = currentState(WIDGET_HELD_OPEN_KEY) == true && heldSections.isNotEmpty()
            val toggleHeld = actionRunCallback<ToggleHeldAction>()
            Column(modifier = GlanceModifier.fillMaxSize().background(fixed(LedgerBackground)).padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 4.dp)) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Opens the app on the same list; the widget's modes match the app's tabs by name.
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = GlanceModifier
                            .size(32.dp)
                            .clickable(actionStartActivity(openListIntent))
                    ) {
                        Text("☰", style = TextStyle(color = fixed(LedgerAccent), fontSize = 20.sp, fontWeight = FontWeight.Bold))
                    }
                    Text(
                        text = if (picking) Labels.TAP_TO_FOCUS else header,
                        style = TextStyle(color = fixed(if (picking) LedgerAccent else LedgerMuted), fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(configIntent))
                    )
                    // Focus: on the pinned task (its timer's), else the next row tapped (tapped again: never mind).
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = GlanceModifier.size(32.dp).cornerRadius(16.dp).background(fixed(if (picking) LedgerAccentSoft else LedgerBackground)).clickable(
                            if (pinnedId != null) focusAction(pinnedId, fromPick = false) else actionRunCallback<ToggleFocusPickAction>()
                        )
                    ) {
                        Text("◎", style = TextStyle(color = fixed(LedgerAccent), fontSize = 18.sp, fontWeight = FontWeight.Bold))
                    }
                    // Syncs now; the list redraws on its own once the pull lands (see `updates` above).
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = GlanceModifier.size(32.dp).clickable(actionRunCallback<SyncNowAction>())
                    ) {
                        Image(ImageProvider(R.drawable.widget_refresh), contentDescription = "Sync now", modifier = GlanceModifier.size(18.dp))
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = GlanceModifier
                            .size(32.dp)
                            .cornerRadius(16.dp)
                            .background(fixed(LedgerAccentSoft))
                            .clickable(
                                // From a Doing widget, new tasks start starred so they show up right there.
                                actionStartActivity<QuickAddActivity>(
                                    actionParametersOf(
                                        ActionParameters.Key<Long>(QuickAddActivity.EXTRA_FOLDER_ID) to (folderId ?: 0L),
                                        ActionParameters.Key<Boolean>(QuickAddActivity.EXTRA_STARRED) to (mode == WidgetMode.DOING)
                                    )
                                )
                            )
                    ) {
                        Text("+", style = TextStyle(color = fixed(LedgerAccent), fontSize = 24.sp, fontWeight = FontWeight.Bold))
                    }
                }
                if (rows.isEmpty() && !heldOpen) {
                    Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.fillMaxSize()) {
                        Text(
                            held?.let { "$it ▾" } ?: Labels.NOTHING_HERE, style = TextStyle(color = fixed(LedgerMuted), fontSize = 15.sp),
                            modifier = if (held != null) GlanceModifier.clickable(toggleHeld) else GlanceModifier
                        )
                    }
                } else {
                    val expanded = currentState(WIDGET_EXPANDED_KEY).orEmpty()
                    // An expanded row's children follow it. Their item ids are negated: a subtask can also be a
                    // row of its own in Doing, and ids must be unique in the list.
                    fun List<WidgetTaskRow>.entries(): List<Pair<Long, Any>> = flatMap { row ->
                        listOf(row.id to row) + if (row.id.toString() in expanded) row.children.map { -it.id to (row to it) } else emptyList()
                    }
                    // Doing's sections below the line, once it's open, each under its name. Heading ids sit just
                    // above Glance's reserved range (ids ≤ -2^62 throw, which shows "Can't show content"), clear of
                    // any task's or negated child's.
                    val heldEntries = if (!heldOpen) emptyList() else heldSections.flatMapIndexed { i, (name, sectionRows) ->
                        listOf<Pair<Long, Any>>(Long.MIN_VALUE / 2 + 1 + i to name) + sectionRows.entries()
                    }
                    LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                        val row: @androidx.compose.runtime.Composable (Any) -> Unit = { entry ->
                            when (entry) {
                                is WidgetTaskRow -> WidgetRow(entry, entry.id.toString() in expanded, picking)
                                is Pair<*, *> -> WidgetChildRow(entry.first as WidgetTaskRow, entry.second as WidgetChild)
                                is String -> Text(entry, style = TextStyle(color = fixed(LedgerMuted), fontSize = 12.sp, fontWeight = FontWeight.Bold), modifier = GlanceModifier.padding(start = 8.dp, top = 6.dp, bottom = 2.dp))
                            }
                        }
                        items(rows.entries(), itemId = { it.first }) { row(it.second) }
                        held?.let { line ->
                            item(itemId = Long.MIN_VALUE) {
                                Text(
                                    "$line " + if (heldOpen) "▴" else "▾", style = TextStyle(color = fixed(LedgerMuted), fontSize = 12.sp),
                                    modifier = GlanceModifier.padding(start = 8.dp, top = 6.dp, bottom = 4.dp).clickable(toggleHeld)
                                )
                            }
                        }
                        items(heldEntries, itemId = { it.first }) { row(it.second) }
                    }
                }
            }
        }
    }
}

// The check/star glyphs are large (they're what you tap) but their boxes hug them, so the
// buttons stay easy to hit without adding whitespace around the title.
@androidx.compose.runtime.Composable
private fun WidgetRow(row: WidgetTaskRow, expanded: Boolean, picking: Boolean) {
    val toggleExpanded = actionRunCallback<ToggleExpandedAction>(actionParametersOf(taskIdKey to row.id))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxWidth()) {
        // The folder colour bar, like the app's rows; row height is fixed by the 30dp tap boxes.
        Box(GlanceModifier.width(4.dp).height(30.dp).background(fixed(row.barColor?.let(::Color) ?: LedgerBorder))) {}
        // A checklist: "5/8" in the checkbox's place, tapped to show its items in place.
        if (row.isChecklist) Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.size(width = 36.dp, height = 30.dp).clickable(toggleExpanded)) {
            val (done, total) = row.subtasks ?: (0 to 0)
            Text("$done/$total", style = TextStyle(color = fixed(LedgerAccent), fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        } else Box(
            contentAlignment = Alignment.Center,
            modifier = GlanceModifier.size(width = 31.dp, height = 30.dp)
                .clickable(completeAction(row.id, row.subtaskQuestion != null, ToggleCompleteAction::class.java))
        ) {
            // Due today: an orange ring with a pale orange fill; overdue: rust. Drawn as vectors, since a
            // text glyph can only take one colour.
            if (row.isComplete) {
                Text("✓", style = TextStyle(color = fixed(LedgerAccent), fontSize = 24.sp))
            } else {
                val ring = when (row.due) {
                    DueStatus.OVERDUE -> R.drawable.widget_check_overdue
                    DueStatus.TODAY -> R.drawable.widget_check_today
                    else -> R.drawable.widget_check
                }
                Image(ImageProvider(ring), contentDescription = "Complete", modifier = GlanceModifier.size(21.dp))
            }
        }
        // Glance text can't mix colours, so a subtask's dimmer "Parent: " is its own Text, capped so a
        // long parent name can't crowd out the subtask's own title.
        // Tapping the parent opens the parent, as tapping the title opens the subtask.
        row.parentTitle?.let { parent ->
            Text(
                text = (if (parent.length > 22) parent.take(21) + "…" else parent) + ":",
                style = TextStyle(color = fixed(LedgerMuted), fontSize = 14.sp),
                maxLines = 1,
                modifier = GlanceModifier.padding(start = 2.dp).clickable(
                    actionStartActivity<TaskEditActivity>(
                        parameters = actionParametersOf(ActionParameters.Key<Long>(TaskEditActivity.EXTRA_TASK_ID) to (row.parentId ?: 0L))
                    )
                )
            )
        }
        Text(
            text = row.title,
            // Glance has no alpha, so a backburner row is dimmed with the muted colour instead.
            style = TextStyle(color = fixed(if (row.isBackburner) LedgerMuted else LedgerInk), fontSize = 14.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            modifier = GlanceModifier
                .defaultWeight()
                // The ○ glyph sits a little below its box's centre; this nudges the title (centred in
                // the row) down 1dp to line up with it.
                .padding(start = 2.dp, end = 2.dp, top = 2.dp)
                .clickable(
                    if (picking) focusAction(row.id, fromPick = true)
                    else actionStartActivity<TaskEditActivity>(
                        parameters = actionParametersOf(ActionParameters.Key<Long>(TaskEditActivity.EXTRA_TASK_ID) to row.id)
                    )
                )
        )
        // "▶ 1h", like the app's timer pill.
        row.durationText?.let { length ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier.height(30.dp).padding(horizontal = 4.dp)
                    .clickable(actionRunCallback<StartTimerAction>(actionParametersOf(taskIdKey to row.id)))
            ) {
                Text("▶ $length", style = TextStyle(color = fixed(LedgerAccent), fontSize = 12.sp, fontWeight = FontWeight.Medium))
            }
        }
        // A task's subtask count doubles as the toggle that shows them in place, like a checklist's.
        if (!row.isChecklist) row.subtasks?.let { (done, total) ->
            Text(
                "$done/$total " + if (expanded) "▴" else "▾",
                style = TextStyle(color = fixed(LedgerMuted), fontSize = 11.sp), maxLines = 1,
                modifier = GlanceModifier.height(30.dp).padding(horizontal = 3.dp, vertical = 8.dp).clickable(toggleExpanded)
            )
        }
        if (row.isMaybe) {
            Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.size(width = 34.dp, height = 30.dp)) {
                Text("?", style = TextStyle(color = fixed(LedgerMuted), fontSize = 22.sp, fontWeight = FontWeight.Bold))
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier.size(width = 31.dp, height = 30.dp)
                    .clickable(actionRunCallback<ToggleStarAction>(actionParametersOf(taskIdKey to row.id)))
            ) {
                Image(
                    ImageProvider(if (row.isStarred) R.drawable.widget_star_on else R.drawable.widget_star),
                    contentDescription = if (row.isStarred) "Starred" else "Star",
                    modifier = GlanceModifier.size(23.dp)
                )
            }
        }
    }
}

// An expanded row's subtask or item: indented under it, ticked in place; checked ones faded and struck through.
@androidx.compose.runtime.Composable
private fun WidgetChildRow(parent: WidgetTaskRow, child: WidgetChild) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxWidth()) {
        Box(GlanceModifier.width(4.dp).height(26.dp).background(fixed(parent.barColor?.let(::Color) ?: LedgerBorder))) {}
        // A checklist section's heading: just its name, over its items.
        if (child.isSection) {
            Text(child.title, style = TextStyle(color = fixed(LedgerMuted), fontSize = 12.sp, fontWeight = FontWeight.Bold), maxLines = 1, modifier = GlanceModifier.padding(start = 16.dp))
            return@Row
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = GlanceModifier.padding(start = 14.dp).size(width = 28.dp, height = 26.dp)
                .clickable(completeAction(child.id, child.subtaskQuestion != null, ToggleItemAction::class.java))
        ) {
            if (child.isComplete) Text("✓", style = TextStyle(color = fixed(LedgerMuted), fontSize = 16.sp))
            else Image(ImageProvider(R.drawable.widget_check), contentDescription = "Check", modifier = GlanceModifier.size(16.dp))
        }
        Text(
            child.title,
            style = TextStyle(
                color = fixed(if (child.isComplete) LedgerMuted else LedgerInk), fontSize = 13.sp,
                textDecoration = if (child.isComplete) TextDecoration.LineThrough else TextDecoration.None
            ),
            maxLines = 1, modifier = GlanceModifier.defaultWeight().padding(start = 2.dp, end = 6.dp)
        )
    }
}

// load()'s result.
data class WidgetData(
    val rows: List<WidgetTaskRow>, val header: String, val held: String?, val pinnedId: Long?,
    val heldSections: List<Pair<String, List<WidgetTaskRow>>>
)

private fun focusAction(taskId: Long, fromPick: Boolean): Action = actionStartActivity<FocusActivity>(
    actionParametersOf(ActionParameters.Key<Long>(FocusActivity.EXTRA_TASK_ID) to taskId, ActionParameters.Key<Boolean>(FocusActivity.EXTRA_FROM_WIDGET_PICK) to fromPick)
)

class ToggleFocusPickAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[WIDGET_FOCUS_PICK_KEY] = it[WIDGET_FOCUS_PICK_KEY] != true }
        TodoWidget().update(context, glanceId)
    }
}

// A row picked for focus: every widget back to opening the editor.
suspend fun endFocusPick(context: Context) = GlanceAppWidgetManager(context).getGlanceIds(TodoWidget::class.java).forEach { id ->
    updateAppWidgetState(context, id) { it.remove(WIDGET_FOCUS_PICK_KEY) }
    TodoWidget().update(context, id)
}

class ToggleHeldAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[WIDGET_HELD_OPEN_KEY] = it[WIDGET_HELD_OPEN_KEY] != true }
        TodoWidget().update(context, glanceId)
    }
}

// Screen off (TodoApp listens): every open widget folds its held line again.
suspend fun foldHeld(context: Context) = GlanceAppWidgetManager(context).getGlanceIds(TodoWidget::class.java).forEach { id ->
    if (getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[WIDGET_HELD_OPEN_KEY] != true) return@forEach
    updateAppWidgetState(context, id) { it.remove(WIDGET_HELD_OPEN_KEY) }
    TodoWidget().update(context, id)
}

class ToggleExpandedAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[taskIdKey]?.toString() ?: return
        updateAppWidgetState(context, glanceId) { prefs ->
            val open = prefs[WIDGET_EXPANDED_KEY].orEmpty()
            prefs[WIDGET_EXPANDED_KEY] = if (id in open) open - id else open + id
        }
        TodoWidget().update(context, glanceId)
    }
}

// A checkbox: with open subtasks, the app's question (CompleteAskActivity; a widget can't show a dialog,
// and a callback can't open one from the background); otherwise `toggle` at once.
private fun completeAction(id: Long, ask: Boolean, toggle: Class<out ActionCallback>): Action =
    if (ask) actionStartActivity<CompleteAskActivity>(actionParametersOf(taskIdKey to id))
    else actionRunCallback(toggle, actionParametersOf(taskIdKey to id))

// Ticks just this subtask/item (no cascade, and checking a checklist's last item completes nothing).
class ToggleItemAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        (context.applicationContext as TodoApp).repository.toggleComplete(parameters[taskIdKey] ?: return, System.currentTimeMillis())
    }
}

class SyncNowAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (SyncSettings.config(context) != null) SyncWorker.requestSoon(context, delaySeconds = 0)
        // Redraw every widget from fresh data now, too; whatever the sync brings in redraws them again.
        TodoWidget().updateAll(context)
    }
}

class StartTimerAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val task = (context.applicationContext as TodoApp).repository.getTask(parameters[taskIdKey] ?: return) ?: return
        task.durationMinutes?.let { TaskTimer.start(context, task, it) }
    }
}

class ToggleCompleteAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val taskId = parameters[taskIdKey] ?: return
        val repository = (context.applicationContext as TodoApp).repository
        val task = repository.getTask(taskId)
        val now = System.currentTimeMillis()
        // One with open subtasks opens the question instead (completeAction); this cascade only catches
        // subtasks opened since the widget last drew.
        if (task != null && !task.isComplete) {
            repository.completeWithDescendants(taskId, now)
        } else {
            repository.toggleComplete(taskId, now)
        }
    }
}

class ToggleStarAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val taskId = parameters[taskIdKey] ?: return
        val repository = (context.applicationContext as TodoApp).repository
        repository.toggleStar(taskId)
    }
}
