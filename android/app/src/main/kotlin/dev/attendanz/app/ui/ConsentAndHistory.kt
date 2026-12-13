package dev.attendanz.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R
import dev.attendanz.app.checkin.CheckinRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The privacy text changed (microphone, camera, photos): read and agree before using them. */
@Composable
fun Reconsent(home: HomeViewModel) {
    var checked by remember { mutableStateOf(false) }
    Section("The privacy text has changed") {
        ConsentParagraph(R.drawable.ic_speaker, "Sound and camera", CONSENT_SOUND_QR_TEXT)
        ConsentParagraph(R.drawable.ic_image, "Photos of your face", CONSENT_PHOTO_TEXT)
        Hint("Bluetooth check-ins keep working meanwhile.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { checked = it }, colors = CheckboxDefaults.colors(checkedColor = App.colors.signal))
            Text("I agree to Attendanz using the microphone, camera and photos like this", style = MaterialTheme.typography.bodyMedium)
        }
        PrimaryButton(onClick = home::agreeToConsent, enabled = checked, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Agree") }
        ErrorText(home.consentError)
    }
}

/** One part of a consent text, with an icon and a short title so it can be scanned. */
@Composable
fun ConsentParagraph(icon: Int, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconBadge(icon, size = 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = App.colors.inkSoft)
        }
    }
}

/** The student's own check-ins, newest first; [limit] for the short list on Home. */
@Composable
fun CheckinHistory(vm: CheckinViewModel, limit: Int? = null, onSeeAll: (() -> Unit)? = null) {
    if (limit == null) MarkedByHand(vm)
    val all by vm.recent.collectAsState()
    val records = limit?.let { all.take(it) } ?: all
    if (limit != null && records.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        GroupLabel("Recent check-ins", Modifier.weight(1f))
        if (onSeeAll != null && all.size > records.size) QuietButton(onClick = onSeeAll) { ButtonLabel("See all") }
    }
    if (records.isEmpty()) {
        EmptyState(R.drawable.ic_clock, "No check-ins yet", "When you check in to a lecture, it shows here.")
        return
    }
    GroupCard {
        records.forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            val status = statusOf(r)
            ListRow(
                title = r.label ?: "Session ${r.shortId}",
                subtitle = when (status) {
                    Status.WAITING -> "${time(r.createdAtMillis)}\nWaiting to send (must reach the server within 24 h of the class)"
                    Status.REFUSED -> "${time(r.createdAtMillis)}\n${statusWords(r)}"
                    else -> time(r.createdAtMillis)
                },
                leading = { Box(Modifier.size(10.dp).clip(CircleShape).background(look(status).color)) },
                trailing = { StatusPill(pillWords(status), status) },
            )
        }
    }
}

/** Classes a rep marked me present at, which this phone has no check-in of (ADR 0025). */
@Composable
private fun MarkedByHand(vm: CheckinViewModel) {
    val marked = vm.semester.flatMap { course -> course.marked.map { course.code to it } }.sortedByDescending { it.second.startedAt }
    if (marked.isEmpty()) return
    GroupLabel("Marked present for you")
    GroupCard {
        marked.forEachIndexed { i, (code, m) ->
            if (i > 0) RowDivider()
            ListRow(
                title = "$code · ${dateTimeLabel(m.startedAt)}",
                subtitle = markWords(m.markedBy, m.reason),
                trailing = { StatusPill("present", Status.PRESENT) },
            )
        }
    }
}

private fun statusOf(r: CheckinRecord): Status = when {
    r.waiting -> Status.WAITING
    r.status == "accepted" -> Status.PRESENT
    r.status == "pending_review" -> Status.REVIEW
    else -> Status.REFUSED
}

private fun pillWords(s: Status): String = when (s) {
    Status.PRESENT -> "checked in"
    Status.REVIEW -> "to review"
    Status.WAITING -> "waiting"
    else -> "refused"
}

private val dayTime = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.UK)

private fun time(millis: Long): String {
    val t = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    return if (t.toLocalDate() == LocalDate.now()) "Today, ${t.toLocalTime().toString().take(5)}" else dayTime.format(t)
}

private fun statusWords(r: CheckinRecord): String = when {
    r.waiting -> "waiting to send (must reach the server within 24 h of the class)"
    r.status == "accepted" -> "checked in"
    r.status == "pending_review" -> "recorded, to be reviewed"
    r.reason == "replayed_nonce" -> "Received earlier; the reply was lost."
    r.reason == "outdated_format" -> "Not sent: saved by an older version of the app."
    r.reason == "photo_lost" -> "Not sent: the saved photo could not be read."
    else -> "Not recorded" + (r.reason?.let { " ($it)." } ?: ".")
}
