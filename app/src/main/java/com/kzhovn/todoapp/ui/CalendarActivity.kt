package com.kzhovn.todoapp.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kizitonwose.calendar.compose.HorizontalCalendar
import com.kizitonwose.calendar.compose.WeekCalendar
import com.kizitonwose.calendar.compose.rememberCalendarState
import com.kizitonwose.calendar.compose.weekcalendar.rememberWeekCalendarState
import com.kizitonwose.calendar.core.DayPosition
import com.kzhovn.todoapp.AppSettings
import com.kzhovn.todoapp.data.timeText
import com.kzhovn.todoapp.data.rows
import com.kzhovn.todoapp.data.allDayEvents
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import com.kzhovn.todoapp.data.eventDays
import com.kzhovn.todoapp.data.CalendarEvent
import com.kzhovn.todoapp.data.AgendaRow
import com.kzhovn.todoapp.CalendarCache
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.data.CalendarEntry
import com.kzhovn.todoapp.data.CompleteQuestion
import com.kzhovn.todoapp.data.DateKind
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.agenda
import com.kzhovn.todoapp.data.calendarEntries
import com.kzhovn.todoapp.data.dayStart
import com.kzhovn.todoapp.data.gridRange
import com.kzhovn.todoapp.data.localDay
import com.kzhovn.todoapp.data.monthRange
import com.kzhovn.todoapp.data.weekRange
import com.kzhovn.todoapp.data.nearestFolder
import com.kzhovn.todoapp.data.subtaskParentTitle
import com.kzhovn.todoapp.quickadd.QuickAddActivity
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerAccentInk
import com.kzhovn.todoapp.ui.theme.LedgerAccentSoft
import com.kzhovn.todoapp.ui.theme.LedgerBackground
import com.kzhovn.todoapp.ui.theme.LedgerBorder
import com.kzhovn.todoapp.ui.theme.LedgerCheckBorder
import com.kzhovn.todoapp.ui.theme.LedgerGood
import com.kzhovn.todoapp.ui.theme.LedgerInk
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerOverdue
import com.kzhovn.todoapp.ui.theme.LedgerStar
import com.kzhovn.todoapp.ui.theme.LedgerTheme
import com.kzhovn.todoapp.ui.theme.LedgerUp
import com.kzhovn.todoapp.ui.theme.folderColors
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

// The calendar (docs/superpowers/specs/2026-10-16-calendar-mockups.html): a month grid (or a week's strip) with a dot
// per kind of date on each day, pinned over the agenda (core's agenda(), as on the web), which scrolls by itself. Tapping a day shows just that day; tapping
// it again, or All upcoming, goes back. The rows act as Doing's do, through the lists' own view model.
class CalendarActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TodoApp
        setContent {
            LedgerTheme {
                val viewModel = remember { TaskListViewModel(app.repository, app.contextRepository, app.listInputChanges(), modeFolderId = { AppSettings.modeFolderId(app) }) }
                // Every task, done ones included (the All tab's load); resuming reloads, as time passing moves "today".
                LifecycleResumeEffect(Unit) { viewModel.load(TaskListMode.ALL); onPauseOrDispose { } }
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                var completeDecision by remember { mutableStateOf<Pair<Long, CompleteQuestion>?>(null) }
                val open: (Long) -> Unit = { id -> startActivity(Intent(this, TaskEditActivity::class.java).putExtra(TaskEditActivity.EXTRA_TASK_ID, id)) }
                AppDrawer(drawerState, calendarSelected = true) {
                    CalendarScreen(
                        viewModel,
                        reminderHour = AppSettings.reminderHour(app),
                        kindsAtStart = AppSettings.calendarKinds(app),
                        onKinds = { AppSettings.setCalendarKinds(app, it) },
                        weekAtStart = AppSettings.calendarWeek(app),
                        onWeek = { AppSettings.setCalendarWeek(app, it) },
                        onMenu = { scope.launch { drawerState.open() } },
                        onOpen = open,
                        onCheck = { id -> viewModel.requestComplete(id) { taskId, question -> completeDecision = taskId to question } },
                        onAdd = { day -> startActivity(Intent(this, QuickAddActivity::class.java).putExtra(QuickAddActivity.EXTRA_DUE, dayStart(day))) }
                    )
                }
                completeDecision?.let { (taskId, question) ->
                    CompleteSubtasksDialog(
                        question,
                        onCompleteAll = { viewModel.completeChoosing(taskId, moveOut = false); completeDecision = null },
                        onMoveOut = { viewModel.completeChoosing(taskId, moveOut = true); completeDecision = null },
                        onDismiss = { completeDecision = null }
                    )
                }
            }
        }
    }
}

// Each kind's colour, as the web's chips and grid have them; a passed due date takes the overdue colour.
private fun kindColor(kind: DateKind, overdue: Boolean = false): Color = when (kind) {
    DateKind.DUE -> if (overdue) LedgerOverdue else LedgerAccent
    DateKind.START -> LedgerGood
    DateKind.REPEAT -> LedgerMuted
    DateKind.WAITING -> LedgerUp
    DateKind.REMINDER -> LedgerStar
    DateKind.DONE -> LedgerCheckBorder
    DateKind.EVENT -> LedgerAccent
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CalendarScreen(
    viewModel: TaskListViewModel,
    reminderHour: Int,
    kindsAtStart: Set<DateKind>,
    onKinds: (Set<DateKind>) -> Unit,
    onMenu: () -> Unit,
    onOpen: (Long) -> Unit,
    onCheck: (Long) -> Unit,
    onAdd: (LocalDate) -> Unit,
    weekAtStart: Boolean = false,
    onWeek: (Boolean) -> Unit = {}
) {
    val tasks by viewModel.tasks.collectAsState()
    val allById by viewModel.allById.collectAsState()
    val dues by viewModel.dues.collectAsState()
    val subtaskCounts by viewModel.subtaskCounts.collectAsState()
    val mode by viewModel.mode.collectAsState()
    val colors = remember(allById) { folderColors(allById.values) }
    val scope = rememberCoroutineScope()
    var kinds by remember { mutableStateOf(kindsAtStart) }
    var picked by remember { mutableStateOf<LocalDate?>(null) }
    val now = System.currentTimeMillis()
    val today = localDay(now)
    var week by remember { mutableStateOf(weekAtStart) }
    val state = rememberCalendarState(
        startMonth = YearMonth.from(today).minusMonths(120), endMonth = YearMonth.from(today).plusMonths(120),
        firstVisibleMonth = YearMonth.from(today), firstDayOfWeek = DayOfWeek.MONDAY
    )
    val weekState = rememberWeekCalendarState(
        startDate = today.minusMonths(120), endDate = today.plusMonths(120), firstVisibleWeekDate = today, firstDayOfWeek = DayOfWeek.MONDAY
    )
    val month = state.firstVisibleMonth.yearMonth
    val shownWeek = weekRange(weekState.firstVisibleWeek.days.first().date)
    val shown = if (week) shownWeek else monthRange(month)
    // Another month or week: its own agenda, from its start.
    LaunchedEffect(shown) { if (picked?.let { it in shown } == false) picked = null }
    // The dots for what's shown and either side of it, so a swipe doesn't land on a bare grid.
    // Google Calendar's events, in their calendars' colours (a dot each calendar), when the Events chip is on.
    val context = androidx.compose.ui.platform.LocalContext.current
    val calendarVersion by CalendarCache.changes.collectAsState()
    val events = remember(calendarVersion, kinds) { if (DateKind.EVENT in kinds) CalendarCache.shownEvents(context) else emptyList() }
    val dots = remember(tasks, kinds, shown, mode, events) {
        val (from, to) = if (week) shown.start.minusDays(7) to shown.endInclusive.plusDays(7) else gridRange(month.minusMonths(1)).first to gridRange(month.plusMonths(1)).second
        val taskDots = calendarEntries(tasks, from, to, kinds, now, reminderHour, mode?.id).groupBy({ it.day }, { Mark(kindColor(it.kind, it.overdue), hollow = it.kind == DateKind.REPEAT) })
        val eventDots = eventDays(events, from, to).mapValues { (_, es) -> es.map { Mark(eventEdge(calendarColor(context, it.calendarId), 0.6f), square = true) } }
        (taskDots.keys + eventDots.keys).associateWith { (eventDots[it].orEmpty() + taskDots[it].orEmpty()).distinct() }
    }
    val days = remember(tasks, kinds, shown, picked, mode, events) { agenda(tasks, shown, picked, kinds, now, reminderHour, mode?.id, events) }
    // Switching keeps the place: the week of the picked day (else today's, if in the month, else the month's first), or that week's month.
    fun switchTo(toWeek: Boolean) {
        week = toWeek
        onWeek(toWeek)
        scope.launch {
            if (toWeek) weekState.scrollToWeek(picked ?: today.takeIf { it in shown } ?: shown.start)
            else state.scrollToMonth(YearMonth.from(picked ?: shown.start))
        }
    }
    fun step(by: Long) = scope.launch {
        if (week) weekState.animateScrollToWeek(shown.start.plusWeeks(by)) else state.animateScrollToMonth(month.plusMonths(by))
    }
    val pickDay: (LocalDate) -> Unit = { picked = if (picked == it) null else it }

    Column(Modifier.fillMaxSize().background(LedgerBackground)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp, top = 4.dp)) {
            IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
            Text(Labels.CALENDAR, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = LedgerInk)
            mode?.let { Text(it.title, fontSize = 13.sp, color = LedgerMuted, modifier = Modifier.padding(start = 8.dp)) }
            Spacer(Modifier.weight(1f))
            StepButton("‹") { step(-1) }
            Text(
                if (week) Labels.weekTitle(shown) else month.format(DateTimeFormatter.ofPattern("MMMM", Locale.US)),
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = LedgerInk, modifier = Modifier.padding(horizontal = 4.dp)
            )
            StepButton("›") { step(1) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)) {
            Segment(Labels.MONTH, on = !week, first = true) { if (week) switchTo(false) }
            Segment(Labels.WEEK, on = week, first = false) { if (!week) switchTo(true) }
            Spacer(Modifier.weight(1f))
            Text(
                Labels.TODAY, fontSize = 13.sp, color = LedgerAccent,
                modifier = Modifier.border(1.dp, LedgerBorder, RoundedCornerShape(6.dp)).clickable {
                    picked = null
                    scope.launch { if (week) weekState.animateScrollToWeek(today) else state.animateScrollToMonth(YearMonth.from(today)) }
                }.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            DateKind.entries.forEach { kind ->
                KindChip(kind, on = kind in kinds) { kinds = if (kind in kinds) kinds - kind else kinds + kind; onKinds(kinds) }
            }
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            DayOfWeek.entries.forEach { d -> Text(d.name.take(1) + d.name.drop(1).take(2).lowercase(), fontSize = 11.sp, color = LedgerMuted, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
        if (week) WeekCalendar(state = weekState, modifier = Modifier.padding(horizontal = 10.dp), dayContent = { day ->
            DayCell(day.date, dots[day.date].orEmpty(), faint = false, isToday = day.date == today, isPicked = day.date == picked, past = day.date < today) { pickDay(day.date) }
        })
        else HorizontalCalendar(state = state, modifier = Modifier.padding(horizontal = 10.dp), dayContent = { day ->
            DayCell(day.date, dots[day.date].orEmpty(), faint = day.position != DayPosition.MonthDate, isToday = day.date == today, isPicked = day.date == picked, past = day.date < today) { pickDay(day.date) }
        })
        HorizontalDivider(color = LedgerBorder, modifier = Modifier.padding(top = 6.dp))
        LazyColumn(Modifier.weight(1f)) {
            days.forEachIndexed { i, day ->
                item(key = "head-${day.day}") {
                    // The day's all-day events follow its date, outlined as events are.
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 4.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                            Text(
                                Labels.agendaHeading(day.day, today), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                color = when (day.day) { null -> LedgerOverdue; today -> LedgerInk; else -> LedgerMuted }
                            )
                            day.allDayEvents().forEach { e ->
                                Text(
                                    e.title, fontSize = 12.sp, color = LedgerInk, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.alpha(if (e.end <= now) 0.55f else 1f).clip(RoundedCornerShape(6.dp))
                                        .eventOutline(eventEdge(calendarColor(context, e.calendarId)), 6.dp, e.isMaybe)
                                        .clickable { context.startActivity(EventActivity.intent(context, e.id)) }.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (i == 0 && picked != null) Text(Labels.ALL_UPCOMING, fontSize = 13.sp, color = LedgerAccent, modifier = Modifier.clickable { picked = null }.padding(4.dp))
                    }
                }
                if (day.entries.isEmpty() && day.events.isEmpty()) item(key = "empty-${day.day}") {
                    Text(Labels.NOTHING_THAT_DAY, fontSize = 14.sp, color = LedgerMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                // Events and tasks by the clock (rows()); an event opens its sheet.
                items(day.rows(), key = { row -> "${day.day}-" + when (row) { is AgendaRow.Event -> "e-" + row.event.id; is AgendaRow.Entry -> row.entry.task.id.toString() } }) { row ->
                    if (row is AgendaRow.Event) {
                        EventRow(row.event, calendarColor(context, row.event.calendarId), now) { context.startActivity(EventActivity.intent(context, row.event.id)) }
                        return@items
                    }
                    val e = (row as AgendaRow.Entry).entry
                    val barColor = nearestFolder(e.task, allById)?.let { colors[it.id] } ?: LedgerBorder
                    // A repeat still to come isn't a task yet, and a done one stays done: plain rows that open the task.
                    if (e.kind == DateKind.REPEAT || e.task.isComplete) QuietRow(e, barColor) { onOpen(e.task.id) }
                    else Box(Modifier.alpha(if (e.task.isMaybe) 0.5f else 1f)) {
                        TaskRow(
                            e.task, dues.of(e.task), subtaskCounts[e.task.id], barColor, false, subtaskParentTitle(e.task, allById),
                            onCheck, viewModel::toggleStar, onOpen, viewModel::snooze, tag = Labels.dateTag(e)
                        )
                    }
                    HorizontalDivider(color = LedgerBorder)
                }
            }
            picked?.let { day ->
                item(key = "add") {
                    Text(
                        "+ " + Labels.addTo(day), fontSize = 14.sp, color = LedgerMuted,
                        modifier = Modifier.fillMaxWidth().padding(16.dp).border(1.dp, LedgerBorder, RoundedCornerShape(8.dp)).clickable { onAdd(day) }.padding(10.dp)
                    )
                }
            }
            item(key = "end") { Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) =
    Text(text, fontSize = 20.sp, color = LedgerMuted, modifier = Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 8.dp))

// Half of the Month | Week switch.
@Composable
private fun Segment(text: String, on: Boolean, first: Boolean, onClick: () -> Unit) {
    val shape = if (first) RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp) else RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp)
    Text(
        text, fontSize = 13.sp, color = if (on) LedgerAccentInk else LedgerMuted, fontWeight = if (on) FontWeight.SemiBold else null,
        modifier = Modifier.clip(shape).background(if (on) LedgerAccent else Color.Transparent).border(1.dp, if (on) LedgerAccent else LedgerBorder, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 4.dp)
    )
}

@Composable
private fun KindChip(kind: DateKind, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(shape).background(if (on) LedgerAccentSoft else Color.Transparent)
            .border(1.dp, if (on) LedgerAccent else LedgerBorder, shape).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Dot(kindColor(kind), hollow = kind == DateKind.REPEAT)
        Spacer(Modifier.width(6.dp))
        Text(Labels.dateKind(kind), fontSize = 13.sp, color = if (on) LedgerAccent else LedgerMuted, fontWeight = if (on) FontWeight.SemiBold else null)
    }
}

// A day's dot: a task's kind (a repeat's hollow), or an event's square.
private data class Mark(val color: Color, val hollow: Boolean = false, val square: Boolean = false)

@Composable
private fun Dot(color: Color, hollow: Boolean = false, square: Boolean = false) = (if (square) RoundedCornerShape(1.dp) else CircleShape).let { shape ->
    Box(Modifier.size(6.dp).clip(shape).then(if (hollow) Modifier.border(1.5.dp, color, shape) else Modifier.background(color)))
}

// A day: its number (today's in a filled circle), and a dot per kind of date on it (a repeat's hollow), dimmed once
// it's past (overdue aside). Days of the months either side are fainter, and still tappable.
@Composable
private fun DayCell(date: LocalDate, dots: List<Mark>, faint: Boolean, isToday: Boolean, isPicked: Boolean, past: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.aspectRatio(1.3f).padding(1.dp).clip(RoundedCornerShape(6.dp))
            .background(if (isPicked) LedgerAccentSoft else Color.Transparent).clickable(onClick = onClick).padding(top = 4.dp)
            .alpha(if (faint) 0.45f else 1f)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(24.dp).clip(CircleShape).background(if (isToday) LedgerAccent else Color.Transparent)
        ) {
            Text(date.dayOfMonth.toString(), fontSize = 13.sp, color = if (isToday) LedgerAccentInk else LedgerInk, fontWeight = if (isToday) FontWeight.SemiBold else null)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 3.dp)) {
            // Past days' dots dim, but an overdue one stays loud.
            dots.take(4).forEach { Box(Modifier.alpha(if (past && it.color != LedgerOverdue) 0.45f else 1f)) { Dot(it.color, it.hollow, it.square) } }
        }
    }
}

// An event's outline: its calendar's colour faded most of the way into the border, so events stand apart from
// todos without a wall of Google's colours (docs/superpowers/specs/2026-10-18-calendar-colours-mockups.html, E2).
private fun eventEdge(color: Color, strength: Float = 0.45f) = lerp(LedgerBorder, color, strength)

// That outline, dashed for a maybe (Compose's border has no dashes).
private fun Modifier.eventOutline(color: Color, radius: Dp, maybe: Boolean): Modifier =
    if (!maybe) border(1.dp, color, RoundedCornerShape(radius))
    else drawBehind {
        val w = 1.dp.toPx()
        drawRoundRect(
            color, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(radius.toPx()),
            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
        )
    }

// An event in the agenda: its time and title, outlined; faded once it's over.
@Composable
private fun EventRow(event: CalendarEvent, color: Color, now: Long, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp).alpha(if (event.end <= now) 0.55f else 1f)
            .clip(shape).eventOutline(eventEdge(color), 8.dp, event.isMaybe).clickable(onClick = onClick).height(44.dp)
    ) {
        Text(timeText(event.start), fontSize = 12.sp, color = LedgerMuted, maxLines = 1, softWrap = false, modifier = Modifier.width(76.dp).padding(start = 10.dp))
        Text(event.title, fontSize = 16.sp, color = LedgerInk, modifier = Modifier.weight(1f).padding(end = 14.dp))
    }
}

@Composable
private fun QuietRow(entry: CalendarEntry, barColor: Color, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).clickable(onClick = onClick)) {
        Box(Modifier.width(4.dp).height(44.dp).background(barColor))
        Icon(if (entry.kind == DateKind.REPEAT) Icons.Filled.Repeat else Icons.Filled.Check, contentDescription = null, tint = LedgerMuted, modifier = Modifier.padding(horizontal = 12.dp).size(18.dp))
        Text(
            entry.task.title, fontSize = 16.sp, color = LedgerMuted, modifier = Modifier.weight(1f),
            textDecoration = if (entry.task.isComplete) TextDecoration.LineThrough else null
        )
        Labels.dateTag(entry)?.let { Text(it, fontSize = 12.sp, color = LedgerMuted, modifier = Modifier.padding(end = 14.dp)) }
    }
}
