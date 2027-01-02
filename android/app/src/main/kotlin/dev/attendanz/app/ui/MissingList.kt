package dev.attendanz.app.ui

import androidx.compose.foundation.layout.width
import dev.attendanz.app.R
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
            icon = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
            modifier = Modifier.weight(1.6f),
        ) { ButtonLabel(if (copied) "Copied" else "Copy for WhatsApp") }
        SecondaryButton(onClick = { shareText(context, message) }, enabled = enabled, icon = R.drawable.ic_share, modifier = Modifier.weight(1f)) {
            ButtonLabel("Share")
        }
    }
    if (copied) Hint("Copied. Open the class group and paste it.")
}

/**
 * Who has not checked in to the running session, kept fresh every 10 seconds while open,
 * with the message ready to copy into WhatsApp. Tapping a name marks them present by hand,
 * for example an iPhone user (ADR 0041).
 */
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
    val everyone = vm.notYet
    val total = vm.register.size
    var search by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<RegisterRowDto?>(null) }
    val missing = matching(everyone, search)
    AppSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Not checked in yet", style = PageTitle)
            Hint(
                if (total == 0) "Loading the class list…"
                else "${everyone.size} of $total. Tap a name to mark them present by hand, for example an iPhone user.",
            )
            CopyShareButtons(missingMessage(course, whenLabel, everyone, total), enabled = total > 0)
            if (everyone.size > 6) {
                LabeledField("Find a student", search, { search = it.take(40) }, placeholder = "Name or matric number")
            }
            vm.message?.let { Notice(it, NoticeKind.WARNING) }
            Column(Modifier.verticalScroll(rememberScrollState()).weight(1f, fill = false)) {
                if (missing.isNotEmpty()) {
                    GroupCard {
                        missing.forEachIndexed { i, r ->
                            if (i > 0) RowDivider()
                            ListRow(
                                title = r.name?.takeIf { it.isNotBlank() } ?: r.email.substringBefore('@'),
                                subtitle = r.matricNo ?: "",
                                leading = { Text("${i + 1}", Modifier.width(22.dp), style = MaterialTheme.typography.bodySmall, color = App.colors.inkSoft) },
                                trailing = { QuietButton(onClick = { chosen = r }, enabled = !vm.busy) { ButtonLabel("Mark") } },
                                onClick = { if (!vm.busy) chosen = r },
                            )
                        }
                    }
                }
                if (total > 0 && everyone.isEmpty()) {
                    EmptyState(R.drawable.ic_check, "Everyone has checked in", "Nobody is missing from this class.")
                } else if (everyone.isNotEmpty() && missing.isEmpty()) {
                    Hint("Nobody missing matches \"$search\".")
                }
                Spacer(Modifier.navigationBarsPadding().height(24.dp))
            }
        }
    }
    chosen?.let { row ->
        MarkDialog(
            row,
            onMark = { reason, note ->
                chosen = null
                vm.markHere(sessionId, row, reason, note)
            },
            onDismiss = { chosen = null },
        )
    }
}

/** The missing students whose name or matric number contains the search, ignoring case. */
fun matching(rows: List<RegisterRowDto>, search: String): List<RegisterRowDto> {
    val q = search.trim()
    if (q.isEmpty()) return rows
    return rows.filter { r ->
        listOfNotNull(r.name, r.matricNo, r.email.substringBefore('@')).any { it.contains(q, ignoreCase = true) }
    }
}
