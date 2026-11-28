package com.kzhovn.todoapp.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DatePicker
import com.kzhovn.todoapp.data.HeldRange
import androidx.compose.foundation.layout.height
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.atTime
import com.kzhovn.todoapp.data.dayStart
import com.kzhovn.todoapp.data.hasTime
import com.kzhovn.todoapp.data.timeText
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerInk
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerSearchBackground
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

// The editor's Start and Due on a tap: Date (a calendar, then a time if wanted) or `linkLabel` ("After…" /
// "Before…"), which shows `link`, the task picker, to tie it to a task or event instead. onDate(null) clears it.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateSheet(title: String, linkLabel: String, value: Long?, openOnLink: Boolean, onDate: (Long?) -> Unit, onDismiss: () -> Unit, link: @Composable () -> Unit) {
    var linking by remember { mutableStateOf(openOnLink) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = LedgerSearchBackground) {
        Column {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = LedgerInk, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                listOf(Labels.DATE, linkLabel).forEachIndexed { i, label ->
                    SegmentedButton(selected = linking == (i == 1), onClick = { linking = i == 1 }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            if (linking) link() else DatePane(value, onDate)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePane(value: Long?, onDate: (Long?) -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    // The calendar works in UTC midnights; the app's dates are local.
    val day = value?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: LocalDate.now()
    val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    var time by remember { mutableStateOf(value?.takeIf(::hasTime)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() }) }
    DatePicker(state, title = null, headline = null, showModeToggle = false, colors = DatePickerDefaults.colors(containerColor = LedgerSearchBackground))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(Labels.TIME, fontSize = 14.sp, color = LedgerMuted)
        Spacer(Modifier.weight(1f))
        Text(
            time?.let { timeText(atTime(dayStart(LocalDate.now()), it.hour, it.minute)) } ?: Labels.ADD_TIME,
            fontSize = 14.sp, color = LedgerAccent,
            modifier = Modifier.clickable {
                TimePickerDialog(context, { _, h, m -> time = LocalTime.of(h, m) }, time?.hour ?: 9, time?.minute ?: 0, android.text.format.DateFormat.is24HourFormat(context)).show()
            }.padding(8.dp)
        )
        if (time != null) Text("✕", fontSize = 13.sp, color = LedgerMuted, modifier = Modifier.clickable { time = null }.padding(8.dp))
    }
    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        if (value != null) TextButton(onClick = { onDate(null) }) { Text(Labels.CLEAR) }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = {
            val picked = Instant.ofEpochMilli(state.selectedDateMillis ?: return@TextButton).atZone(ZoneOffset.UTC).toLocalDate()
            onDate(time?.let { atTime(dayStart(picked), it.hour, it.minute) } ?: dayStart(picked))
        }) { Text(Labels.OK) }
    }
}

// A context's "+ Off for dates…": tap the first day and the last (one tap for a single day), then optionally a time
// on either end, each beside its own day so it can't read as a daily window. No time: the whole day.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeldRangeSheet(onSave: (HeldRange) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state = rememberDateRangePickerState()
    var startTime by remember { mutableStateOf<LocalTime?>(null) }
    var endTime by remember { mutableStateOf<LocalTime?>(null) }
    // The calendar works in UTC midnights; the app's dates are local.
    fun utcDay(millis: Long?) = millis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
    val first = utcDay(state.selectedStartDateMillis)
    val last = utcDay(state.selectedEndDateMillis) ?: first
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = LedgerSearchBackground) {
        Column {
            DateRangePicker(state, title = null, headline = null, showModeToggle = false, modifier = Modifier.height(420.dp), colors = DatePickerDefaults.colors(containerColor = LedgerSearchBackground))
            @Composable
            fun End(label: String, day: LocalDate?, time: LocalTime?, whole: String, set: (LocalTime?) -> Unit) =
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Text(label, fontSize = 14.sp, color = LedgerMuted)
                    Spacer(Modifier.weight(1f))
                    if (day != null) {
                        Text(day.format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", java.util.Locale.US)) + " · ", fontSize = 14.sp, color = LedgerInk)
                        Text(
                            time?.let { timeText(atTime(dayStart(day), it.hour, it.minute)) } ?: whole, fontSize = 14.sp, color = LedgerAccent,
                            modifier = Modifier.clickable {
                                TimePickerDialog(context, { _, h, m -> set(LocalTime.of(h, m)) }, time?.hour ?: 9, time?.minute ?: 0, android.text.format.DateFormat.is24HourFormat(context)).show()
                            }.padding(vertical = 8.dp)
                        )
                        if (time != null) Text("✕", fontSize = 13.sp, color = LedgerMuted, modifier = Modifier.clickable { set(null) }.padding(8.dp))
                    }
                }
            End(Labels.STARTS, first, startTime, Labels.START_OF_DAY) { startTime = it }
            End(Labels.ENDS, last, endTime, Labels.END_OF_DAY) { endTime = it }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                TextButton(onClick = onDismiss) { Text(Labels.CANCEL) }
                Spacer(Modifier.width(8.dp))
                TextButton(enabled = first != null, onClick = {
                    val from = startTime?.let { atTime(dayStart(first!!), it.hour, it.minute) } ?: dayStart(first!!)
                    val until = endTime?.let { atTime(dayStart(last!!), it.hour, it.minute) } ?: dayStart(last!!.plusDays(1))
                    if (until > from) onSave(HeldRange(from, until))
                }) { Text(Labels.SAVE) }
            }
        }
    }
}
