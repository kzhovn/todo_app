package com.kzhovn.todoapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import com.kzhovn.todoapp.ui.theme.LedgerAccentSoft
import com.kzhovn.todoapp.ui.theme.LedgerMuted
import com.kzhovn.todoapp.ui.theme.LedgerUp
import com.kzhovn.todoapp.ui.theme.LedgerUpSoft

// A label tinted when selected: a context's type, the filter chips, the weekday toggle (each sized its own way).
// A filter chip's long press is its "not", shown amber (`not`).
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SelectablePill(
    label: String,
    selected: Boolean,
    fontSize: TextUnit = 13.sp,
    horizontalPadding: Dp = 10.dp,
    verticalPadding: Dp = 6.dp,
    not: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Text(
        label,
        fontSize = fontSize,
        color = if (not) LedgerUp else if (selected) LedgerAccent else LedgerMuted,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (not) LedgerUpSoft else if (selected) LedgerAccentSoft else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
    )
}
