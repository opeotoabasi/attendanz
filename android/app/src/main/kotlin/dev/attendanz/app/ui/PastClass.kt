package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.attendanz.app.net.CourseDto
import dev.attendanz.app.net.CourseStudentDto
import dev.attendanz.core.MatricEntry
import dev.attendanz.core.MatricPaste
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A class taken on paper before Attendanz, being filled in (ADR 0037). */
class PastClassDraft(students: List<CourseStudentDto>) {
    val students: List<CourseStudentDto> =
        students.sortedWith(compareBy({ it.matricNo.isNullOrBlank() }, { it.matricNo }, { it.email }))
    var date by mutableStateOf<String?>(null)
    var time by mutableStateOf<LocalTime?>(null)
    var minutes by mutableStateOf(60)
    var paste by mutableStateOf("")
    var ticked by mutableStateOf<Set<String>>(emptySet())
    var unmatched by mutableStateOf<List<String>>(emptyList())

    /** Tick whoever the pasted text names; anything it names that is not on the course is listed. */
    fun tickPasted() {
        val found = MatricPaste.match(paste, students.map { MatricEntry(it.userId, it.matricNo) })
        ticked = ticked + found.ids
        unmatched = found.unmatched
        paste = ""
    }

    fun toggle(id: String) {
        ticked = if (id in ticked) ticked - id else ticked + id
    }

    /** When it began, in Nigerian time; null until both date and time are chosen. */
    fun startsAt(): ZonedDateTime? {
        val d = date ?: return null
        val t = time ?: return null
        return ZonedDateTime.of(LocalDate.parse(d), t, LAGOS)
    }

    fun endsAt(): ZonedDateTime? = startsAt()?.plus(Duration.ofMinutes(minutes.toLong()))

    /** What the server wants for `starts_at`. */
    fun startsAtIso(): String? = startsAt()?.toOffsetDateTime()?.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    fun isOver(now: ZonedDateTime = ZonedDateTime.now(LAGOS)): Boolean = endsAt()?.let { it <= now } == true

    val ready: Boolean get() = startsAt() != null && ticked.isNotEmpty() && isOver()
}

private val longWhen = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.UK)

/** The page for adding a past class: when, who was there, then a check before saving. */
@Composable
fun PastClassPage(
    course: CourseDto,
    draft: PastClassDraft,
    busy: Boolean,
    message: String?,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val over = draft.isOver()
    Page(title = "Add a past class", onBack = onBack, subtitle = "${course.code} · ${course.title}") {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
        message?.let { Notice(it, NoticeKind.ERROR) }
        Hint("For a class you took on paper before using Attendanz. Everyone you tick is marked present, and they see it in their History.")
        Section("When") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DateButton("Date", draft.date, Modifier.weight(1f)) { draft.date = it }
                TimeButton("Start time", draft.time, Modifier.weight(1f)) { draft.time = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(60 to "1 hour", 120 to "2 hours", 180 to "3 hours").forEach { (m, label) ->
                    FilterChip(
                        selected = draft.minutes == m,
                        onClick = { draft.minutes = m },
                        label = { Text(label) },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = App.colors.ink, selectedLabelColor = App.colors.surface),
                    )
                }
            }
            if (draft.startsAt() != null && !over) Notice("That class has not finished yet. Pick an earlier date or time.", NoticeKind.WARNING)
        }
        Section("Who was there") {
            Hint("Paste matric numbers from your register or a message (EEG/2025/047, or just 047), then tick them. You can also tick names below.")
            OutlinedTextField(
                draft.paste,
                { draft.paste = it.take(20_000) },
                label = { Text("Matric numbers") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
            SecondaryButton(onClick = { draft.tickPasted() }, enabled = draft.paste.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                ButtonLabel("Tick these students")
            }
            if (draft.unmatched.isNotEmpty()) {
                val shown = draft.unmatched.take(8).joinToString(", ") + if (draft.unmatched.size > 8) " and ${draft.unmatched.size - 8} more" else ""
                Notice("${draft.unmatched.size} not found on this course: $shown", NoticeKind.WARNING, title = "Check these")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton(onClick = { draft.ticked = draft.students.map { it.userId }.toSet() }) { ButtonLabel("Tick everyone") }
                QuietButton(onClick = { draft.ticked = emptySet() }, enabled = draft.ticked.isNotEmpty()) { ButtonLabel("Untick all") }
            }
        }
        GroupLabel("Students (${draft.ticked.size} of ${draft.students.size} ticked)")
        GroupCard {
            draft.students.forEachIndexed { i, s ->
                if (i > 0) RowDivider()
                ListRow(
                    title = s.name?.takeIf { it.isNotBlank() } ?: s.email.substringBefore('@'),
                    subtitle = s.matricNo,
                    onClick = { draft.toggle(s.userId) },
                    trailing = {
                        Checkbox(s.userId in draft.ticked, null, colors = CheckboxDefaults.colors(checkedColor = App.colors.signal))
                    },
                )
            }
        }
        PrimaryButton(onClick = { confirming = true }, enabled = draft.ready && !busy, modifier = Modifier.fillMaxWidth()) {
            ButtonLabel("Save ${draft.ticked.size} as present")
        }
    }
    if (confirming) {
        val n = draft.ticked.size
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Add this past class?") },
            text = {
                Text(
                    "${course.code} · ${draft.startsAt()?.format(longWhen).orEmpty()}.\n\n" +
                        "$n ${if (n == 1) "student" else "students"} present, marked “Taken before Attendanz”. " +
                        "They see it in their History. You or an assistant can undo it later.",
                )
            },
            confirmButton = {
                QuietButton(onClick = { confirming = false; onSave() }) { ButtonLabel("Save") }
            },
            dismissButton = { QuietButton(onClick = { confirming = false }) { ButtonLabel("Go back") } },
        )
    }
}

/** Confirm taking a past class back out. */
@Composable
fun RemovePastClassDialog(whenText: String, onRemove: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove this past class?") },
        text = { Text("$whenText will disappear from the register, and from every student's History.") },
        confirmButton = { QuietButton(onClick = onRemove) { ButtonLabel("Remove") } },
        dismissButton = { QuietButton(onClick = onDismiss) { ButtonLabel("Keep") } },
    )
}
