package dev.attendanz.app.ui

import dev.attendanz.app.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A page with a back button and a title. */
@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    AppBackground {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                GlassIconButton(R.drawable.ic_back, "Back", onBack)
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Spacer(Modifier.height(4.dp))
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** For the class rep and assistants: name, semester, courses, assistants, members. */
@Composable
fun ClassScreen(vm: ClassViewModel, onOpenCourse: (String) -> Unit, onBack: () -> Unit) {
    val k = vm.klass ?: return Page("Class", onBack) { CircularProgressIndicator() }
    LaunchedEffect(k.id) { vm.loadMembers() }
    Page(k.name, onBack) {
        if (vm.busy) CircularProgressIndicator()
        ErrorText(vm.message)

        Section("Name") {
            var name by remember(k.name) { mutableStateOf(k.name) }
            OutlinedTextField(value = name, onValueChange = { name = it.take(100) }, label = { Text("Class name") }, singleLine = true)
            PrimaryButton(onClick = { vm.rename(name) }, enabled = !vm.busy && name.isNotBlank() && name != k.name) { Text("Save name") }
        }

        Section("Department") {
            Hint("Printed at the top of attendance PDFs, under the school's name.")
            var dept by remember(k.departmentName) { mutableStateOf(k.departmentName.orEmpty()) }
            OutlinedTextField(
                value = dept,
                onValueChange = { dept = it.take(150) },
                label = { Text("Full name, e.g. Electronic and Electrical Engineering") },
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton(
                onClick = { vm.setDepartmentName(dept) },
                enabled = !vm.busy && dept.trim() != k.departmentName.orEmpty(),
            ) { Text("Save department") }
        }

        Section("Semester") {
            Text(
                "Lectures are planned from the weekly timetable between these dates.",
                style = MaterialTheme.typography.bodySmall,
            )
            var start by remember(k.semesterStart) { mutableStateOf(k.semesterStart) }
            var end by remember(k.semesterEnd) { mutableStateOf(k.semesterEnd) }
            DateButton("Starts", start) { start = it }
            DateButton("Ends", end) { end = it }
            val changed = start != k.semesterStart || end != k.semesterEnd
            PrimaryButton(
                onClick = { vm.setSemester(start!!, end!!) },
                enabled = !vm.busy && start != null && end != null && changed,
            ) { Text("Save semester") }
        }

        Section("Courses") {
            val courses = vm.courses.filter { it.classId == k.id }
            if (courses.isEmpty()) Text("No courses yet. Add one below.")
            courses.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${c.code} · ${c.title}", Modifier.weight(1f))
                    QuietButton(onClick = { onOpenCourse(c.id) }) { Text("Open") }
                }
            }
            HorizontalDivider()
            var code by remember { mutableStateOf("") }
            var title by remember { mutableStateOf("") }
            OutlinedTextField(value = code, onValueChange = { code = it.uppercase().take(32) }, label = { Text("Course code, e.g. EEG201") }, singleLine = true)
            OutlinedTextField(value = title, onValueChange = { title = it.take(200) }, label = { Text("Course title") }, singleLine = true)
            PrimaryButton(
                onClick = { vm.createCourse(code, title) { code = ""; title = "" } },
                enabled = !vm.busy && code.trim().length >= 2 && title.isNotBlank(),
            ) { Text("Add course") }
        }

        val members = vm.members
        Section("Assistant reps") {
            Text(
                "Assistants can do everything you can, except appoint or remove assistants.",
                style = MaterialTheme.typography.bodySmall,
            )
            val assistants = members.orEmpty().filter { it.role == "assistant" }
            if (assistants.isEmpty()) Text("None yet.")
            assistants.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.name ?: a.email, Modifier.weight(1f))
                    if (k.isRep) QuietButton(onClick = { vm.removeAssistant(a.userId) }, enabled = !vm.busy) { Text("Remove") }
                }
            }
            if (k.isRep) {
                var email by remember { mutableStateOf("") }
                OutlinedTextField(value = email, onValueChange = { email = it.trim() }, label = { Text("Classmate's school email") }, singleLine = true)
                PrimaryButton(onClick = { vm.addAssistant(email) { email = "" } }, enabled = !vm.busy && "@" in email) { Text("Make assistant") }
            }
        }

        Section("Members") {
            if (members == null) {
                CircularProgressIndicator()
            } else {
                val signedUp = members.count { it.signedUp }
                Text("${members.size} in the class, $signedUp signed up. Classmates join by themselves when they sign in.")
                members.forEach { m ->
                    Text(
                        listOfNotNull(m.matricNo, m.name ?: m.email, m.role.takeIf { it != "member" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
