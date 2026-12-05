package dev.attendanz.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
    Page(course?.code ?: "Course", onBack) {
        if (vm.busy) CircularProgressIndicator()
        ErrorText(vm.message)
        if (course == null) return@Page

        Section("Course") {
            var code by remember(course.code) { mutableStateOf(course.code) }
            var title by remember(course.title) { mutableStateOf(course.title) }
            OutlinedTextField(value = code, onValueChange = { code = it.uppercase().take(32) }, label = { Text("Code") }, singleLine = true)
            OutlinedTextField(value = title, onValueChange = { title = it.take(200) }, label = { Text("Title") }, singleLine = true)
            Button(
                onClick = { vm.rename(code, title) {} },
                enabled = !vm.busy && code.length >= 2 && title.isNotBlank() && (code != course.code || title != course.title),
            ) { Text("Save") }
        }

        Section("Weekly timetable") {
            Text("Times are Nigerian time. Lectures are planned every week between the semester dates.", style = MaterialTheme.typography.bodySmall)
            var editing by remember { mutableStateOf<SlotDto?>(null) }
            var adding by remember { mutableStateOf(false) }
            vm.slots.forEach { slot ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull("${weekdayName(slot.weekday)} ${shortTime(slot.start)}–${shortTime(slot.end)}", slot.venue).joinToString(" · "),
                        Modifier.weight(1f),
                    )
                    TextButton(onClick = { editing = slot; adding = false }) { Text("Edit") }
                    TextButton(onClick = { vm.deleteSlot(slot) }, enabled = !vm.busy) { Text("Delete") }
                }
            }
            if (vm.slots.isEmpty()) Text("No weekly lectures yet.")
            val current = editing
            if (current != null || adding) {
                SlotForm(current, busy = vm.busy, onCancel = { editing = null; adding = false }) { body ->
                    vm.saveSlot(current, body) { editing = null; adding = false }
                }
            } else {
                OutlinedButton(onClick = { adding = true }) { Text("Add a weekly lecture") }
            }
        }

        Section("Coming lectures") {
            if (vm.lectures.isEmpty()) Text("None in the next month. Set the semester dates and the weekly timetable.")
            vm.lectures.forEachIndexed { i, lec ->
                if (i > 0) HorizontalDivider()
                Text(dayLabel(lec.date), style = MaterialTheme.typography.labelLarge)
                LectureLine(lec)
                when {
                    lec.sessionId != null -> Text("Attendance taken", style = MaterialTheme.typography.bodySmall)
                    lec.cancelled -> TextButton(onClick = { vm.setCancelled(lec, false) }, enabled = !vm.busy) { Text("Undo cancel") }
                    else -> TextButton(onClick = { vm.setCancelled(lec, true) }, enabled = !vm.busy) { Text("Cancel this lecture") }
                }
            }
            HorizontalDivider()
            var open by remember { mutableStateOf(false) }
            if (open) {
                ExtraForm(busy = vm.busy, onCancel = { open = false }) { body -> vm.addExtra(body) { open = false } }
            } else {
                OutlinedButton(onClick = { open = true }) { Text("Add an extra lecture") }
            }
        }

        Section("Students") {
            val students = vm.students
            if (students == null) {
                CircularProgressIndicator()
            } else {
                Text(
                    "Everyone in the class takes this course. Remove those who do not (electives); add students from other classes (carry-overs) by email.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("${students.size} students")
                students.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            listOfNotNull(s.matricNo, s.name ?: s.email, "carry-over".takeIf { s.source == "extra" }).joinToString(" · "),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { vm.removeStudent(s) }, enabled = !vm.busy) { Text("Remove") }
                    }
                }
                var emails by remember { mutableStateOf("") }
                OutlinedTextField(
                    value = emails,
                    onValueChange = { emails = it },
                    label = { Text("School emails, one per line or comma-separated") },
                )
                val list = emails.split(',', '\n', ' ').map { it.trim() }.filter { "@" in it }
                Button(onClick = { vm.addStudents(list) { emails = "" } }, enabled = !vm.busy && list.isNotEmpty()) {
                    Text("Add ${list.size.takeIf { it > 0 } ?: ""} student(s)")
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (existing == null) "New weekly lecture" else "Change weekly lecture", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..7).forEach { d ->
                FilterChip(selected = weekday == d, onClick = { weekday = d }, label = { Text(weekdayName(d)) })
            }
        }
        TimeFields(start, end, { start = it }, { end = it })
        OutlinedTextField(value = venue, onValueChange = { venue = it.take(100) }, label = { Text("Venue (optional)") }, singleLine = true)
        val s = parseClockTime(start)
        val e = parseClockTime(end)
        val valid = s != null && e != null && e > s
        if (start.isNotBlank() && end.isNotBlank() && !valid) ErrorText("Times like 10:00 and 12:00, ending after the start.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(SlotBody(weekday, s!!, e!!, venue.ifBlank { null })) }, enabled = !busy && valid) { Text("Save") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun ExtraForm(busy: Boolean, onCancel: () -> Unit, onSave: (ExtraLectureBody) -> Unit) {
    var date by remember { mutableStateOf<String?>(null) }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    var venue by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Extra lecture (e.g. a make-up class)", style = MaterialTheme.typography.titleSmall)
        DateButton("Date", date) { date = it }
        TimeFields(start, end, { start = it }, { end = it })
        OutlinedTextField(value = venue, onValueChange = { venue = it.take(100) }, label = { Text("Venue (optional)") }, singleLine = true)
        val s = parseClockTime(start)
        val e = parseClockTime(end)
        val valid = date != null && s != null && e != null && e > s
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(ExtraLectureBody(date!!, s!!, e!!, venue.ifBlank { null })) }, enabled = !busy && valid) { Text("Add") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun TimeFields(start: String, end: String, onStart: (String) -> Unit, onEnd: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = start, onValueChange = { onStart(it.take(5)) }, label = { Text("Starts (10:00)") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(value = end, onValueChange = { onEnd(it.take(5)) }, label = { Text("Ends (12:00)") }, singleLine = true, modifier = Modifier.weight(1f))
    }
}
