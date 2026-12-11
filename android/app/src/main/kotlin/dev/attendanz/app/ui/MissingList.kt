package dev.attendanz.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.attendanz.app.net.RegisterRowDto
import kotlinx.coroutines.delay

/**
 * The message a rep pastes into the class WhatsApp group: who has not checked in yet. Only
 * names and matric numbers, never emails. `*...*` is bold in WhatsApp.
 */
fun missingMessage(course: String, whenLabel: String, missing: List<RegisterRowDto>, total: Int): String {
    val head = "*$course*\n$whenLabel\n\n"
    if (missing.isEmpty()) return head + "Everyone has checked in ($total of $total). Thank you!"
    val lines = missing.mapIndexed { i, r ->
        val who = r.name?.takeIf { it.isNotBlank() } ?: r.email.substringBefore('@')
        "${i + 1}. ${listOfNotNull(r.matricNo, who).joinToString(" ")}"
    }
    return head + "Not checked in yet (${missing.size} of $total):\n" + lines.joinToString("\n") +
        "\n\nPlease open Attendanz and check in."
}

fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Not checked in", text))
}

/** The share sheet, where WhatsApp (or any app) takes the text. */
fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Send the list").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Copy and Share for a ready message, with a note once it is copied. */
@Composable
fun CopyShareButtons(message: String, enabled: Boolean = true) {
    val context = LocalContext.current
    var copied by remember(message) { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton(
            onClick = {
                copyText(context, message)
                copied = true
            },
            enabled = enabled,
            modifier = Modifier.weight(1f),
        ) { Text(if (copied) "Copied" else "Copy for WhatsApp") }
        SecondaryButton(onClick = { shareText(context, message) }, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text("Share")
        }
    }
    if (copied) Hint("Copied. Open the class group and paste it.")
}

/**
 * Who has not checked in to the running session, kept fresh every 10 seconds while open,
 * with the message ready to copy into WhatsApp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MissingSheet(
    vm: RunnerViewModel,
    sessionId: String,
    course: String,
    whenLabel: String,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(sessionId) {
        while (true) {
            vm.refreshAttendance(sessionId)
            delay(10_000)
        }
    }
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val missing = vm.notYet
    val total = vm.register.size
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Not checked in yet", style = PageTitle)
            Hint(
                if (total == 0) "Loading the class list…"
                else "${missing.size} of $total. This list updates by itself while it is open.",
            )
            CopyShareButtons(missingMessage(course, whenLabel, missing, total), enabled = total > 0)
            Column(Modifier.verticalScroll(rememberScrollState()).weight(1f, fill = false)) {
                missing.forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${i + 1}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                        Column {
                            Text(r.name?.takeIf { it.isNotBlank() } ?: r.email.substringBefore('@'), style = MaterialTheme.typography.titleSmall)
                            Hint(r.matricNo ?: r.email)
                        }
                    }
                }
                if (total > 0 && missing.isEmpty()) Text("Everyone has checked in.", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.navigationBarsPadding().height(24.dp))
            }
        }
    }
}
