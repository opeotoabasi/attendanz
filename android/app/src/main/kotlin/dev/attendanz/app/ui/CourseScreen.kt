package dev.attendanz.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import dev.attendanz.app.R
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.attendanz.app.net.ExtraLectureBody
import dev.attendanz.app.net.SlotBody
import dev.attendanz.app.net.SlotDto

/** For the class rep and assistants: one course's timetable, lectures and students. */
@Composable
fun CourseScreen(vm: CourseViewModel, onBack: () -> Unit) {
    val course = vm.course
    Page(course?.code ?: "Course", onBack, subtitle = course?.title) {
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
        ErrorText(vm.message)
        if (course == null) return@Page

        Section("Course") {
            var code by remember(course.code) { mutableStateOf(course.code) }
            var title by remember(course.title) { mutableStateOf(course.title) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LabeledField("Code", value = code, onValueChange = { code = it.uppercase().take(32) }, modifier = Modifier.weight(0.8f))
                LabeledField("Title", value = title, onValueChange = { title = it.take(200) }, modifier = Modifier.weight(1.2f))
            }
            PrimaryButton(
                onClick = { vm.rename(code, title) {} },
                enabled = !vm.busy && code.length >= 2 && title.isNotBlank() && (code != course.code || title != course.title),
                modifier = Modifier.fillMaxWidth(),
            ) { ButtonLabel("Save") }
        }

        Section("Weekly timetable") {
            Hint("Nigerian time. Lectures are planned every week between the semester dates.")
            var editing by remember { mutableStateOf<SlotDto?>(null) }
            var adding by remember { mutableStateOf(false) }
            if (vm.slots.isEmpty()) Hint("No weekly lectures yet.")
            if (vm.slots.isNotEmpty()) {
                GroupCard {
                    vm.slots.forEachIndexed { i, slot ->
                        if (i > 0) RowDivider()
                        ListRow(
                            title = "${weekdayName(slot.weekday)} ${shortTime(slot.start)}–${shortTime(slot.end)}",
                            subtitle = slot.venue,
                            trailing = {
                                Row {
                                    IconAction(R.drawable.ic_pencil, "Edit", { editing = slot; adding = false })
                                    IconAction(R.drawable.ic_trash, "Delete", { vm.deleteSlot(slot) }, tint = App.colors.refused, enabled = !vm.busy)
                                }
                            },
                        )
                    }
                }
            }
            val current = editing
            if (current != null || adding) {
                SlotForm(current, busy = vm.busy, onCancel = { editing = null; adding = false }) { body ->
                    vm.saveSlot(current, body) { editing = null; adding = false }
                }
            } else {
                SecondaryButton(onClick = { adding = true }, icon = R.drawable.ic_add, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Add a weekly lecture") }
            }
        }

        Section("Coming lectures") {
            if (vm.lectures.isEmpty()) Hint("None in the next month. Set the semester dates and the weekly timetable.")
            if (vm.lectures.isNotEmpty()) {
                GroupCard {
                    vm.lectures.forEachIndexed { i, lec ->
                        if (i > 0) RowDivider()
                        ListRow(
                            title = "${clockTime(lec.startsAt)}–${clockTime(lec.endsAt)}" + (lec.venue?.let { " · $it" } ?: ""),
                            subtitle = dayLabel(lec.date) + if (lec.extra) " · extra lecture" else "",
                            extra = if (lec.cancelled) { { StatusPill("Cancelled", Status.REFUSED, Modifier.padding(top = 4.dp)) } } else null,
                            trailing = {
                                when {
                                    lec.sessionId != null -> StatusPill("Taken", Status.PRESENT)
                                    lec.cancelled -> SecondaryButton(onClick = { vm.setCancelled(lec, false) }, enabled = !vm.busy) { ButtonLabel("Undo") }
                                    else -> SecondaryButton(onClick = { vm.setCancelled(lec, true) }, enabled = !vm.busy, danger = true) { ButtonLabel("Cancel") }
                                }
                            },
                        )
                    }
                }
            }
            var open by remember { mutableStateOf(false) }
            if (open) {
                ExtraForm(busy = vm.busy, onCancel = { open = false }) { body -> vm.addExtra(body) { open = false } }
            } else {
                SecondaryButton(onClick = { open = true }, icon = R.drawable.ic_add, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Add an extra lecture") }
            }
        }

        Section("Students", trailing = { vm.students?.let { Text("${it.size}", style = MaterialTheme.typography.labelMedium, color = App.colors.inkSoft) } }) {
            val students = vm.students
            if (students == null) {
                CircularProgressIndicator(color = App.colors.signal)
            } else {
                Hint("Everyone in the class takes this course. Remove those who do not (electives); add students from other classes (carry-overs) by email.")
                if (students.isNotEmpty()) {
                    GroupCard {
                        students.forEachIndexed { i, s ->
                            if (i > 0) RowDivider()
                            ListRow(
                                title = s.name ?: s.email.substringBefore('@'),
                                subtitle = listOfNotNull(s.matricNo, "carry-over".takeIf { s.source == "extra" }).joinToString(" · "),
                                trailing = { SecondaryButton(onClick = { vm.removeStudent(s) }, enabled = !vm.busy, danger = true) { ButtonLabel("Remove") } },
                            )
                        }
                    }
                }
                var emails by remember { mutableStateOf("") }
                LabeledField(
                    "Carry-over students",
                    value = emails,
                    onValueChange = { emails = it },
                    placeholder = "One school email per line",
                    singleLine = false,
                    minLines = 3,
                )
                val list = emails.split(',', '\n', ' ').map { it.trim() }.filter { "@" in it }
                PrimaryButton(onClick = { vm.addStudents(list) { emails = "" } }, enabled = !vm.busy && list.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    ButtonLabel(if (list.size == 1) "Add 1 student" else "Add ${list.size} students")
                }
            }
        }
    }
}

@Composable
private fun SlotForm(existing: SlotDto?, busy: Boolean, onCancel: () -> Unit, onSave: (SlotBody) -> Unit) {
    var weekday by remember { mutableIntStateOf(existing?.weekday ?: 1) }
    var start by remember { mutableStateOf(existing?.start?.let(::shortTime) ?: "") }
    var end by remember { mutableStateOf(existing?.end?.let(::shortTime) ?: "") }
    var venue by remember { mutableStateOf(existing?.venue ?: "") }
    GroupCard(border = App.colors.signal.copy(alpha = 0.6f)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (existing == null) "Add a weekly lecture" else "Change weekly lecture", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..7).forEach { d ->
                    FilterChip(
                        selected = weekday == d,
                        onClick = { weekday = d },
                        label = { Text(weekdayName(d)) },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = App.colors.ink, selectedLabelColor = App.colors.surface),
                    )
                }
            }
            TimeFields(start, end, { start = it }, { end = it })
            LabeledField("Venue (optional)", value = venue, onValueChange = { venue = it.take(100) }, placeholder = "LT1")
            val s = parseClockTime(start)
            val e = parseClockTime(end)
            val valid = s != null && e != null && e > s
            if (start.isNotBlank() && end.isNotBlank() && !valid) ErrorText("Times like 10:00 and 12:00, ending after the start.")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(onClick = { onSave(SlotBody(weekday, s!!, e!!, venue.ifBlank { null })) }, enabled = !busy && valid, modifier = Modifier.weight(1f)) { ButtonLabel("Save") }
                SecondaryButton(onClick = onCancel, modifier = Modifier.weight(1f)) { ButtonLabel("Cancel") }
            }
        }
    }
}

@Composable
private fun ExtraForm(busy: Boolean, onCancel: () -> Unit, onSave: (ExtraLectureBody) -> Unit) {
    var date by remember { mutableStateOf<String?>(null) }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    var venue by remember { mutableStateOf("") }
    GroupCard(border = App.colors.signal.copy(alpha = 0.6f)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Extra lecture (for example a make-up class)", style = MaterialTheme.typography.titleSmall)
            DateButton("Pick the date", date, Modifier.fillMaxWidth()) { date = it }
            TimeFields(start, end, { start = it }, { end = it })
            LabeledField("Venue (optional)", value = venue, onValueChange = { venue = it.take(100) }, placeholder = "LT1")
            val s = parseClockTime(start)
            val e = parseClockTime(end)
            val valid = date != null && s != null && e != null && e > s
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(onClick = { onSave(ExtraLectureBody(date!!, s!!, e!!, venue.ifBlank { null })) }, enabled = !busy && valid, modifier = Modifier.weight(1f)) { ButtonLabel("Add") }
                SecondaryButton(onClick = onCancel, modifier = Modifier.weight(1f)) { ButtonLabel("Cancel") }
            }
        }
    }
}

@Composable
private fun TimeFields(start: String, end: String, onStart: (String) -> Unit, onEnd: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LabeledField("Starts", value = start, onValueChange = { onStart(it.take(5)) }, placeholder = "10:00", modifier = Modifier.weight(1f))
        LabeledField("Ends", value = end, onValueChange = { onEnd(it.take(5)) }, placeholder = "12:00", modifier = Modifier.weight(1f))
    }
}
