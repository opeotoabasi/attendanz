package dev.attendanz.app.ui

import androidx.compose.ui.Modifier
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** A button showing [value] ("YYYY-MM-DD" or null) that opens a calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateButton(label: String, value: String?, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SecondaryButton(onClick = { open = true }, modifier = modifier, icon = dev.attendanz.app.R.drawable.ic_calendar) {
        ButtonLabel(if (value == null) label else java.time.LocalDate.parse(value).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.UK)))
    }
    if (!open) return
    // The calendar works in UTC midnights.
    val initial = value?.let { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
    val state = rememberDatePickerState(initialSelectedDateMillis = initial)
    DatePickerDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            QuietButton(onClick = {
                state.selectedDateMillis?.let { ms ->
                    onPick(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString())
                }
                open = false
            }) { ButtonLabel("OK") }
        },
        dismissButton = { QuietButton(onClick = { open = false }) { ButtonLabel("Cancel") } },
    ) { DatePicker(state) }
}
