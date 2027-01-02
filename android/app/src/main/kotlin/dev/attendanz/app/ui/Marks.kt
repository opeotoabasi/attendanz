package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.attendanz.app.net.RegisterRowDto

/** Why someone was marked present by hand (ADR 0025; iPhone user and No reason, ADR 0041). */
enum class MarkReason(val wire: String, val label: String) {
    IPHONE("iphone", "iPhone user"),
    NO_PHONE("no_phone", "No phone"),
    PHONE_DEAD("phone_dead", "Phone dead"),
    APP_PROBLEM("app_problem", "App problem"),
    OTHER("other", "Other"),
    NO_REASON("no_reason", "No reason"),
    ;

    companion object {
        /** Not a choice in the mark dialog: only a past class uses it (ADR 0037). */
        const val BEFORE_ATTENDANZ = "before_attendanz"

        fun labelOf(wire: String): String =
            if (wire == BEFORE_ATTENDANZ) "Taken before Attendanz" else entries.firstOrNull { it.wire == wire }?.label ?: wire
    }
}

/** "Marked by Ada: Phone dead", "Marked by Ada" (no reason), or "Recorded by Ada · Taken before Attendanz". */
fun markWords(by: String?, reason: String, note: String? = null): String =
    if (reason == MarkReason.BEFORE_ATTENDANZ) {
        "Recorded by ${by ?: "your class rep"} · ${MarkReason.labelOf(reason)}"
    } else if (reason == MarkReason.NO_REASON.wire) {
        "Marked" + (by?.let { " by $it" } ?: " by hand")
    } else {
        "Marked" + (by?.let { " by $it" } ?: " by hand") + ": " + MarkReason.labelOf(reason) + (note?.let { " ($it)" } ?: "")
    }

private fun nameOf(r: RegisterRowDto) = r.name?.takeIf { it.isNotBlank() } ?: r.email.substringBefore('@')

/** Mark an absent student present, with the reason. */
@Composable
fun MarkDialog(row: RegisterRowDto, onMark: (MarkReason, String?) -> Unit, onDismiss: () -> Unit) {
    var reason by remember { mutableStateOf<MarkReason?>(null) }
    var note by remember { mutableStateOf("") }
    val ready = reason != null && (reason != MarkReason.OTHER || note.isNotBlank())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mark ${nameOf(row)} present?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Only if you saw them in class. Your name, and the reason if you give one, are kept with it.", style = MaterialTheme.typography.bodyMedium)
                MarkReason.entries.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(reason == r, { reason = r }, colors = RadioButtonDefaults.colors(selectedColor = App.colors.signal))
                        Text(r.label)
                    }
                }
                if (reason == MarkReason.OTHER) {
                    OutlinedTextField(note, { note = it.take(100) }, label = { Text("What happened") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            QuietButton(onClick = { onMark(reason!!, note.trim().takeIf { it.isNotEmpty() && reason == MarkReason.OTHER }) }, enabled = ready) {
                ButtonLabel("Mark present")
            }
        },
        dismissButton = { QuietButton(onClick = onDismiss) { ButtonLabel("Cancel") } },
    )
}

/** Who marked them and why, with the way to take it back. */
@Composable
fun UnmarkDialog(row: RegisterRowDto, onUndo: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(nameOf(row)) },
        text = { Text(markWords(row.markedBy, row.markReason.orEmpty(), row.markNote)) },
        confirmButton = { QuietButton(onClick = onUndo) { ButtonLabel("Undo mark") } },
        dismissButton = { QuietButton(onClick = onDismiss) { ButtonLabel("Keep") } },
    )
}
