package dev.attendanz.app.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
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

    /** What goes into a PDF: the classes covered, absent students, and every class sheet. */
    var range by mutableStateOf(PdfRange.ALL)
    var includeAbsent by mutableStateOf(false)
    var everySheet by mutableStateOf(false)

    private suspend fun pdfBytes(wholeCourse: Boolean): ByteArray? = if (wholeCourse) {
        val id = course?.id ?: return null
        download { c.api.coursePdf(id, range.start(todayInLagos()), everySheet, includeAbsent) }
    } else {
        val id = session?.sessionId ?: return null
        download { c.api.sessionPdf(id, includeAbsent) }
    }

    private fun pdfName(wholeCourse: Boolean): String =
        if (wholeCourse) "${course?.code}-attendance" else "${course?.code}-${lagosDate(session?.startedAt ?: return "attendance")}"

    fun suggestedPdfName(wholeCourse: Boolean) = pdfName(wholeCourse) + ".pdf"

    /** Write the PDF to the file the rep chose. */
    fun savePdf(to: Uri, wholeCourse: Boolean) = act {
        val bytes = pdfBytes(wholeCourse) ?: return@act
        message = writeTo(to, bytes)
    }

    /** Open the share sheet (WhatsApp, email, Drive...) with the PDF. */
    fun sharePdf(wholeCourse: Boolean) = act {
        val bytes = pdfBytes(wholeCourse) ?: return@act
        val uri = withContext(Dispatchers.IO) { PdfFiles.write(c.app, pdfName(wholeCourse), bytes) }
        PdfFiles.share(c.app, uri)
    }

    /** Open Android's print dialog (printers, or "Save as PDF"). */
    fun printPdf(context: android.content.Context, wholeCourse: Boolean) = act {
        val bytes = pdfBytes(wholeCourse) ?: return@act
        PdfFiles.print(context, pdfName(wholeCourse), bytes)
    }

    private suspend fun writeTo(to: Uri, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        try {
            val out = c.app.contentResolver.openOutputStream(to) ?: throw IOException("no stream")
            out.use { it.write(bytes) }
            "Saved."
        } catch (e: IOException) {
            "The file could not be written. Choose another place."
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
        message = writeTo(to, bytes)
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
    val pdfSession = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.savePdf(uri, wholeCourse = false)
    }
    val pdfCourse = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.savePdf(uri, wholeCourse = true)
    }
    val context = LocalContext.current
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
            session == null -> {
                if (vm.sessions.isEmpty()) {
                    Section("Sessions") { Text("No attendance has been taken for this course yet.") }
                } else {
                    Section("Whole course") {
                        Hint("Each student's attendance across the classes, with the school and department at the top.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PdfRange.entries.forEach { r ->
                                FilterChip(selected = vm.range == r, onClick = { vm.range = r }, label = { Text(r.label) })
                            }
                        }
                        OptionRow("Add a sheet for every class", vm.everySheet) { vm.everySheet = it }
                        OptionRow("List absent students on those sheets", vm.includeAbsent) { vm.includeAbsent = it }
                        ExportButtons(
                            busy = vm.busy,
                            onSavePdf = { pdfCourse.launch(vm.suggestedPdfName(true)) },
                            onShare = { vm.sharePdf(true) },
                            onPrint = { vm.printPdf(context, true) },
                            onCsv = { saveCourse.launch("${course.code}-attendance.csv") },
                        )
                    }
                }
                Section("Classes") {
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
            }
            else -> Section(dateTimeLabel(session.startedAt)) {
                val missing = vm.rows.filter { it.state == "absent" }
                if (vm.rows.isNotEmpty()) {
                    Text("Not checked in (${missing.size} of ${vm.rows.size})", style = MaterialTheme.typography.titleSmall)
                    Hint("Copy this list to paste into the class WhatsApp group.")
                    CopyShareButtons(
                        missingMessage("${course.code}: ${course.title}", dateTimeLabel(session.startedAt), missing, vm.rows.size),
                    )
                    HorizontalDivider()
                }
                OptionRow("List absent students in the PDF", vm.includeAbsent) { vm.includeAbsent = it }
                ExportButtons(
                    busy = vm.busy,
                    onSavePdf = { pdfSession.launch(vm.suggestedPdfName(false)) },
                    onShare = { vm.sharePdf(false) },
                    onPrint = { vm.printPdf(context, false) },
                    onCsv = { saveSession.launch("${course.code}-${lagosDate(session.startedAt)}.csv") },
                )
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

@Composable
private fun OptionRow(text: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChecked)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Save, share and print the PDF, and save the spreadsheet (CSV) version. */
@Composable
private fun ExportButtons(busy: Boolean, onSavePdf: () -> Unit, onShare: () -> Unit, onPrint: () -> Unit, onCsv: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton(onClick = onSavePdf, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Save PDF") }
        SecondaryButton(onClick = onShare, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Share") }
        SecondaryButton(onClick = onPrint, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Print") }
    }
    QuietButton(onClick = onCsv, enabled = !busy) { Text("Save as CSV for a spreadsheet") }
}
