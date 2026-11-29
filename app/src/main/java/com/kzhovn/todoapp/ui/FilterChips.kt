package com.kzhovn.todoapp.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.data.ChipState
import com.kzhovn.todoapp.data.DUE_FILTERS
import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.data.chipState
import com.kzhovn.todoapp.data.dueFilter
import com.kzhovn.todoapp.data.filterMarks
import com.kzhovn.todoapp.data.folderFilter
import com.kzhovn.todoapp.data.folderTree
import com.kzhovn.todoapp.data.markLabel
import com.kzhovn.todoapp.data.setDueFilter
import com.kzhovn.todoapp.data.setFolderFilter
import com.kzhovn.todoapp.data.toggleChip

// The filter chips over All and Active (FilterChips.kt in core): each types its word into the search box, a long
// press its "not"; Due ▾ and Folder ▾ pick one of theirs. One scrolling row.
@Composable
fun FilterChips(text: String, onAll: Boolean, folders: List<Task>, onText: (String) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        filterMarks(onAll).forEach { mark ->
            val state = chipState(text, mark.token)
            SelectablePill(
                label = (if (state == ChipState.NOT) "not " else "") + markLabel(mark), selected = state == ChipState.ON, not = state == ChipState.NOT,
                fontSize = 13.sp, horizontalPadding = 8.dp, verticalPadding = 4.dp,
                onLongClick = { onText(toggleChip(text, mark.token, not = true)) }
            ) { onText(toggleChip(text, mark.token, not = false)) }
        }
        val due = dueFilter(text)
        ChipMenu(DUE_FILTERS.firstOrNull { it.second == due }?.first ?: Labels.DUE, due != null,
            listOfNotNull(due?.let { Labels.ANY_DUE to setDueFilter(text, null) }) + DUE_FILTERS.map { (label, word) -> label to setDueFilter(text, word) }, onText)
        val folder = folderFilter(text, folders)
        ChipMenu(folder?.title ?: Labels.FOLDER, folder != null,
            listOfNotNull(folder?.let { Labels.ANY_FOLDER to setFolderFilter(text, null, folders) }) +
                folderTree(folders).map { (f, depth) -> "    ".repeat(depth) + f.title to setFolderFilter(text, f, folders) }, onText)
    }
}

// A chip opening its choices, each the search text it makes.
@Composable
private fun ChipMenu(label: String, set: Boolean, choices: List<Pair<String, String>>, onText: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SelectablePill(label = "$label ▾", selected = set, fontSize = 13.sp, horizontalPadding = 8.dp, verticalPadding = 4.dp) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (name, newText) -> DropdownMenuItem(text = { Text(name) }, onClick = { open = false; onText(newText) }) }
        }
    }
}
