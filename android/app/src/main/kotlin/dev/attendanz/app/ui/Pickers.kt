package dev.attendanz.app.ui

import androidx.compose.ui.Modifier
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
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

/** A button showing [value] as "10:00" (or [label] while there is none) that opens a clock. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeButton(label: String, value: LocalTime?, modifier: Modifier = Modifier, onPick: (LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SecondaryButton(onClick = { open = true }, modifier = modifier) {
        ButtonLabel(value?.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) ?: label)
    }
    if (!open) return
    val state = rememberTimePickerState(initialHour = value?.hour ?: 10, initialMinute = value?.minute ?: 0, is24Hour = true)
    AlertDialog(
        onDismissRequest = { open = false },
        text = { TimePicker(state) },
        confirmButton = {
            QuietButton(onClick = {
                onPick(LocalTime.of(state.hour, state.minute))
                open = false
            }) { ButtonLabel("OK") }
        },
        dismissButton = { QuietButton(onClick = { open = false }) { ButtonLabel("Cancel") } },
    )
}
