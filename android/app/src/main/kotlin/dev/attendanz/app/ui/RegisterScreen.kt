package dev.attendanz.app.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.CourseDto
import dev.attendanz.app.net.HeldSessionDto
import dev.attendanz.app.net.RegisterRowDto
import dev.attendanz.app.net.api
import dev.attendanz.app.net.download
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Who attended: a course, then one of its sessions, with CSV files to save. */
class RegisterViewModel(private val c: AppContainer) : ActionViewModel() {
    var courses by mutableStateOf<List<CourseDto>>(emptyList())
        private set
    var course by mutableStateOf<CourseDto?>(null)
        private set
    var sessions by mutableStateOf<List<HeldSessionDto>>(emptyList())
        private set
    var session by mutableStateOf<HeldSessionDto?>(null)
        private set
    var rows by mutableStateOf<List<RegisterRowDto>>(emptyList())
        private set

    fun load() = act { courses = api { c.api.courses() }.filter { it.runs } }

    fun open(chosen: CourseDto) = act {
        sessions = api { c.api.heldSessions(chosen.id) }
        course = chosen
    }

    fun open(chosen: HeldSessionDto) = act {
        rows = api { c.api.sessionRegister(chosen.sessionId) }
        session = chosen
    }

    /** One step back; false if already at the list of courses. */
    fun up(): Boolean {
        message = null
        return when {
            session != null -> {
                session = null
                true
            }
            course != null -> {
                course = null
                true
            }
            else -> false
        }
    }

    /** Write the open session's register, or the whole course's, to the file the rep chose. */
    fun save(to: Uri, wholeCourse: Boolean) = act {
        val bytes = if (wholeCourse) {
            val id = course?.id ?: return@act
            download { c.api.courseCsv(id) }
        } else {
            val id = session?.sessionId ?: return@act
            download { c.api.sessionCsv(id) }
        }
        message = withContext(Dispatchers.IO) {
            try {
                val out = c.app.contentResolver.openOutputStream(to) ?: throw IOException("no stream")
                out.use { it.write(bytes) }
                "Saved."
            } catch (e: IOException) {
                "The file could not be written. Choose another place."
            }
        }
    }
}

@Composable
fun RegisterScreen(vm: RegisterViewModel, onLeave: () -> Unit) {
    LaunchedEffect(Unit) { vm.load() }
    val back = { if (!vm.up()) onLeave() }
    BackHandler(onBack = back)
    val saveSession = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.save(uri, wholeCourse = false)
    }
    val saveCourse = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.save(uri, wholeCourse = true)
    }
    val course = vm.course
    val session = vm.session
    Page(course?.code ?: "Attendance", back) {
        if (vm.busy) CircularProgressIndicator()
        vm.message?.let { Text(it) }
        when {
            course == null -> Section("Courses") {
                if (vm.courses.isEmpty() && !vm.busy) Text("No courses yet.")
                vm.courses.forEach { c ->
                    QuietButton(onClick = { vm.open(c) }) { Text("${c.code} · ${c.title}") }
                }
            }
            session == null -> Section("Sessions") {
                if (vm.sessions.isEmpty()) {
                    Text("No attendance has been taken for this course yet.")
                } else {
                    PrimaryButton(onClick = { saveCourse.launch("${course.code}-attendance.csv") }, enabled = !vm.busy) {
                        Text("Save the whole course as CSV")
                    }
                }
                vm.sessions.forEach { s ->
                    HorizontalDivider()
                    QuietButton(onClick = { vm.open(s) }) { Text(dateTimeLabel(s.startedAt)) }
                    Text(
                        "${s.present} present" +
                            (if (s.toReview > 0) " · ${s.toReview} to review" else "") +
                            (if (s.notAccepted > 0) " · ${s.notAccepted} not accepted" else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            else -> Section(dateTimeLabel(session.startedAt)) {
                SecondaryButton(
                    onClick = { saveSession.launch("${course.code}-${lagosDate(session.startedAt)}.csv") },
                    enabled = !vm.busy,
                ) { Text("Save this session as CSV") }
                vm.rows.forEach { r ->
                    HorizontalDivider()
                    Text("${r.matricNo ?: r.email} · ${r.name.orEmpty()}", style = MaterialTheme.typography.titleSmall)
                    Pill(
                        stateWords(r.state),
                        when (r.state) {
                            "present" -> Leaf
                            "to_review" -> MaterialTheme.colorScheme.tertiary
                            "not_accepted" -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    if (r.state == "to_review" || r.state == "not_accepted") {
                        Text(r.flags.joinToString("; ") { reasonWords(it) }, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
