package dev.attendanz.app.ui

import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import dev.attendanz.app.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
fun Page(title: String, onBack: () -> Unit, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    AppBackground {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().topClearance().padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                GlassIconButton(R.drawable.ic_back, "Back", onBack)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Hint(subtitle)
                }
                trailing?.invoke()
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.height(4.dp))
                content()
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

/** "Saved" or "Not saved" at the top right of a setup card. */
@Composable
private fun SavedPill(saved: Boolean) {
    if (saved) StatusPill("Saved", Status.PRESENT) else StatusPill("Not saved", Status.REVIEW)
}

/** For the class rep and assistants: setup progress, name, department, semester, courses, people. */
@Composable
fun ClassScreen(vm: ClassViewModel, onOpenCourse: (String) -> Unit, onBack: () -> Unit) {
    val k = vm.klass ?: return Page("Manage class", onBack) { CircularProgressIndicator(color = App.colors.signal) }
    LaunchedEffect(k.id) { vm.loadMembers() }
    val courses = vm.courses.filter { it.classId == k.id }
    val steps = listOf(true, !k.departmentName.isNullOrBlank(), k.semesterStart != null, courses.isNotEmpty())
    val done = steps.count { it }
    Page("Manage class", onBack, subtitle = k.name) {
        ErrorText(vm.message)
        SetupStrip(
            done,
            steps.size,
            when {
                done == steps.size -> "All set. Students see the timetable, and you can take attendance."
                k.departmentName.isNullOrBlank() -> "Add the department's full name, for printed registers."
                k.semesterStart == null -> "Set the semester dates so lectures can be planned."
                else -> "Add the courses your class takes."
            },
        )

        Section("Name", trailing = { SavedPill(true) }) {
            var name by remember(k.name) { mutableStateOf(k.name) }
            LabeledField("Class name", value = name, onValueChange = { name = it.take(100) })
            PrimaryButton(onClick = { vm.rename(name) }, enabled = !vm.busy && name.isNotBlank() && name != k.name, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel("Save name")
            }
        }

        Section("Department", trailing = { SavedPill(!k.departmentName.isNullOrBlank()) }) {
            Hint("Full name, printed at the top of attendance PDFs.")
            var dept by remember(k.departmentName) { mutableStateOf(k.departmentName.orEmpty()) }
            LabeledField(
                "Department",
                value = dept,
                onValueChange = { dept = it.take(150) },
                placeholder = "Electronic and Electrical Engineering",
                singleLine = false,
            )
            PrimaryButton(onClick = { vm.setDepartmentName(dept) }, enabled = !vm.busy && dept.trim() != k.departmentName.orEmpty(), modifier = Modifier.fillMaxWidth()) {
                ButtonLabel("Save department")
            }
        }

        Section("Semester", trailing = { SavedPill(k.semesterStart != null) }) {
            Hint("Lectures are planned from the weekly timetable between these dates.")
            var start by remember(k.semesterStart) { mutableStateOf(k.semesterStart) }
            var end by remember(k.semesterEnd) { mutableStateOf(k.semesterEnd) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DateButton("Starts", start, Modifier.weight(1f)) { start = it }
                DateButton("Ends", end, Modifier.weight(1f)) { end = it }
            }
            val changed = start != k.semesterStart || end != k.semesterEnd
            PrimaryButton(onClick = { vm.setSemester(start!!, end!!) }, enabled = !vm.busy && start != null && end != null && changed, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel("Save semester")
            }
        }

        Section("Courses", trailing = { Text("${courses.size}", style = MaterialTheme.typography.labelMedium, color = App.colors.inkSoft) }) {
            if (courses.isEmpty()) Hint("No courses yet. Add the first one below.")
            if (courses.isNotEmpty()) {
                GroupCard {
                    courses.forEachIndexed { i, c ->
                        if (i > 0) RowDivider()
                        ListRow(title = "${c.code} · ${c.title}", onClick = { onOpenCourse(c.id) })
                    }
                }
            }
            var code by remember { mutableStateOf("") }
            var title by remember { mutableStateOf("") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LabeledField("Code", value = code, onValueChange = { code = it.uppercase().take(32) }, placeholder = "EEG305", modifier = Modifier.weight(0.8f))
                LabeledField("Title", value = title, onValueChange = { title = it.take(200) }, placeholder = "Electronics", modifier = Modifier.weight(1.2f))
            }
            PrimaryButton(
                onClick = { vm.createCourse(code, title) { code = ""; title = "" } },
                enabled = !vm.busy && code.trim().length >= 2 && title.isNotBlank(),
                icon = R.drawable.ic_add,
                modifier = Modifier.fillMaxWidth(),
            ) { ButtonLabel("Add course") }
        }

        val members = vm.members
        if (vm.requests.isNotEmpty()) JoinRequests(vm)
        Section("Assistant reps") {
            val assistants = members.orEmpty().filter { it.role == "assistant" }
            if (assistants.isEmpty()) Hint("None yet. Assistants can do everything you can, except appoint or remove assistants.")
            if (assistants.isNotEmpty()) {
                GroupCard {
                    assistants.forEachIndexed { i, a ->
                        if (i > 0) RowDivider()
                        ListRow(
                            title = a.name ?: a.email,
                            subtitle = a.matricNo,
                            trailing = if (k.isRep) {
                                { SecondaryButton(onClick = { vm.removeAssistant(a.userId) }, enabled = !vm.busy, danger = true) { ButtonLabel("Remove") } }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
            if (k.isRep) {
                var email by remember { mutableStateOf("") }
                LabeledField("School email of the new assistant", value = email, onValueChange = { email = it.trim() }, placeholder = "name.dept2025001@student.oauife.edu.ng")
                PrimaryButton(onClick = { vm.addAssistant(email) { email = "" } }, enabled = !vm.busy && "@" in email, modifier = Modifier.fillMaxWidth()) {
                    ButtonLabel("Make assistant")
                }
            } else {
                Hint("Only the class rep can appoint assistants.")
            }
        }

        Section("Members") {
            if (members == null) {
                CircularProgressIndicator(color = App.colors.signal)
            } else {
                val signedUp = members.count { it.signedUp }
                Hint("${members.size} in the class, $signedUp signed up. Classmates join by themselves when they sign in.")
                GroupCard {
                    members.forEachIndexed { i, m ->
                        if (i > 0) RowDivider()
                        ListRow(
                            title = m.name ?: m.email.substringBefore('@'),
                            subtitle = m.matricNo,
                            trailing = when (m.role) {
                                "rep" -> { { Pill("Class rep", App.colors.signalText, tint = App.colors.signalTint) } }
                                "assistant" -> { { Pill("Assistant rep", App.colors.signalText, tint = App.colors.signalTint) } }
                                else -> null
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Who is asking to be let in: compare the face with the person you know. */
@Composable
private fun JoinRequests(vm: ClassViewModel) {
    Section("Waiting to join", trailing = { Text("${vm.requests.size}", style = MaterialTheme.typography.labelMedium, color = App.colors.inkSoft) }) {
        vm.requests.forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            Text("${r.name ?: r.email} · ${r.matricNo}", style = MaterialTheme.typography.titleMedium)
            Hint(r.email + if (r.schoolEmail) " (school email)" else " (not a school email)")
            r.heldBy?.let { Notice("$it has this matric number now. Approving moves it to this person.", NoticeKind.WARNING) }
            val face = vm.faces[r.userId]
            if (face != null) {
                val picture = remember(face) { BitmapFactory.decodeByteArray(face, 0, face.size)?.asImageBitmap() }
                if (picture != null) {
                    Image(
                        picture,
                        contentDescription = "Their photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium),
                    )
                }
            } else if (r.hasPhoto) {
                QuietButton(onClick = { vm.showFace(r.userId) }, enabled = !vm.busy) { ButtonLabel("Show photo") }
            }
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(onClick = { vm.decide(r.userId, true) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Approve") }
                SecondaryButton(onClick = { vm.decide(r.userId, false) }, enabled = !vm.busy, danger = true, modifier = Modifier.weight(1f)) { ButtonLabel("Refuse") }
            }
        }
    }
}
