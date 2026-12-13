package dev.attendanz.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import dev.attendanz.app.R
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
import dev.attendanz.app.net.MarkBody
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

    /** Whose register row was tapped, to mark or unmark. */
    var chosen by mutableStateOf<RegisterRowDto?>(null)

    /** Nobody marks themselves (the server refuses it too). */
    fun canTap(row: RegisterRowDto): Boolean =
        row.userId != c.userId && (row.markReason != null || row.state == "absent" || row.state == "not_accepted")

    fun mark(row: RegisterRowDto, reason: MarkReason, note: String?) = act {
        val id = session?.sessionId ?: return@act
        chosen = null
        api { c.api.mark(id, MarkBody(row.userId, reason.wire, note)) }
        reload(id)
    }

    fun unmark(row: RegisterRowDto) = act {
        val id = session?.sessionId ?: return@act
        chosen = null
        api { c.api.unmark(id, row.userId) }
        reload(id)
    }

    /** The rows, and the counts shown above them and in the list of classes. */
    private suspend fun reload(sessionId: String) {
        rows = api { c.api.sessionRegister(sessionId) }
        val courseId = course?.id ?: return
        sessions = api { c.api.heldSessions(courseId) }
        session = sessions.firstOrNull { it.sessionId == sessionId } ?: session
    }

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

    /** A column per class with ticks, or each student's totals. */
    var tickSheet by mutableStateOf(true)

    private suspend fun pdfBytes(wholeCourse: Boolean): ByteArray? = if (wholeCourse) {
        val id = course?.id ?: return null
        val from = range.start(todayInLagos())
        download { if (tickSheet) c.api.courseSheet(id, from) else c.api.coursePdf(id, from, everySheet, includeAbsent) }
    } else {
        val id = session?.sessionId ?: return null
        download { c.api.sessionPdf(id, includeAbsent) }
    }

    private fun pdfName(wholeCourse: Boolean): String =
        if (wholeCourse) "${course?.code}-${if (tickSheet) "sheet" else "attendance"}" else "${course?.code}-${lagosDate(session?.startedAt ?: return "attendance")}"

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
    vm.chosen?.let { row ->
        if (row.markReason != null) {
            UnmarkDialog(row, onUndo = { vm.unmark(row) }, onDismiss = { vm.chosen = null })
        } else {
            MarkDialog(row, onMark = { reason, note -> vm.mark(row, reason, note) }, onDismiss = { vm.chosen = null })
        }
    }
    val context = LocalContext.current
    val course = vm.course
    val session = vm.session
    Page(
        title = when {
            session != null -> dateTimeLabel(session.startedAt).substringBeforeLast(' ')
            course != null -> course.code
            else -> "Attendance register"
        },
        onBack = back,
        subtitle = when {
            session != null && course != null -> "${course.code} · ${session.present} present" + (if (session.toReview > 0) " · ${session.toReview} to review" else "")
            course != null -> course.title
            else -> null
        },
    ) {
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
        vm.message?.let { Notice(it, if (it == "Saved.") NoticeKind.INFO else NoticeKind.ERROR, icon = if (it == "Saved.") R.drawable.ic_check else null) }
        when {
            course == null -> {
                if (vm.courses.isEmpty() && !vm.busy) {
                    EmptyState(R.drawable.ic_document, "No courses yet", "Add courses under Manage class first.")
                } else {
                    GroupLabel("Courses")
                    GroupCard {
                        vm.courses.forEachIndexed { i, c ->
                            if (i > 0) RowDivider()
                            ListRow(title = c.code, subtitle = c.title, onClick = { vm.open(c) })
                        }
                    }
                }
            }
            session == null -> {
                if (vm.sessions.isEmpty()) {
                    EmptyState(R.drawable.ic_document, "No attendance yet", "When you take attendance for this course, each class appears here.")
                } else {
                    Section("Whole course") {
                        SegmentedChoice(listOf("Tick sheet", "Totals"), if (vm.tickSheet) 0 else 1) { vm.tickSheet = it == 0 }
                        Hint(
                            if (vm.tickSheet) "Everyone by matric number, with a tick under each class they attended."
                            else "How many classes each student attended, and the percentage.",
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PdfRange.entries.forEach { r ->
                                FilterChip(
                                    selected = vm.range == r,
                                    onClick = { vm.range = r },
                                    label = { Text(r.label) },
                                    shape = RoundedCornerShape(50),
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = App.colors.ink, selectedLabelColor = App.colors.surface),
                                )
                            }
                        }
                        if (!vm.tickSheet) {
                            OptionRow("Add a sheet for every class", vm.everySheet) { vm.everySheet = it }
                            OptionRow("List absent students on those sheets", vm.includeAbsent) { vm.includeAbsent = it }
                        }
                        PrimaryButton(onClick = { pdfCourse.launch(vm.suggestedPdfName(true)) }, enabled = !vm.busy, icon = R.drawable.ic_document, modifier = Modifier.fillMaxWidth()) {
                            ButtonLabel("Save PDF")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton(onClick = { vm.sharePdf(true) }, enabled = !vm.busy, icon = R.drawable.ic_share, modifier = Modifier.weight(1f)) { ButtonLabel("Share") }
                            SecondaryButton(onClick = { vm.printPdf(context, true) }, enabled = !vm.busy, icon = R.drawable.ic_print, modifier = Modifier.weight(1f)) { ButtonLabel("Print") }
                        }
                        QuietButton(onClick = { saveCourse.launch("${course.code}-attendance.csv") }, enabled = !vm.busy) {
                            ButtonLabel("Save as CSV for a spreadsheet")
                        }
                    }
                    GroupLabel("Classes")
                    GroupCard {
                        vm.sessions.forEachIndexed { i, s ->
                            if (i > 0) RowDivider()
                            ListRow(
                                title = dateTimeLabel(s.startedAt),
                                subtitle = "${s.present} present" +
                                    (if (s.toReview > 0) " · ${s.toReview} to review" else "") +
                                    (if (s.notAccepted > 0) " · ${s.notAccepted} not accepted" else ""),
                                onClick = { vm.open(s) },
                            )
                        }
                    }
                }
            }
            else -> {
                val missing = vm.rows.filter { it.state == "absent" }
                Section("Not checked in (${missing.size} of ${vm.rows.size})") {
                    CopyShareButtons(
                        missingMessage("${course.code}: ${course.title}", dateTimeLabel(session.startedAt), missing, vm.rows.size),
                        enabled = vm.rows.isNotEmpty(),
                    )
                    RowDivider()
                    OptionRow("List absent students in the PDF", vm.includeAbsent) { vm.includeAbsent = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(onClick = { pdfSession.launch(vm.suggestedPdfName(false)) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Save PDF") }
                        SecondaryButton(onClick = { vm.sharePdf(false) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Share") }
                        SecondaryButton(onClick = { vm.printPdf(context, false) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Print") }
                    }
                    QuietButton(onClick = { saveSession.launch("${course.code}-${lagosDate(session.startedAt)}.csv") }, enabled = !vm.busy) {
                        ButtonLabel("Save as CSV for a spreadsheet")
                    }
                }
                GroupLabel("Register")
                Hint("Someone here but could not check in? Tap their name to mark them present.")
                GroupCard {
                    vm.rows.forEachIndexed { i, r ->
                        if (i > 0) RowDivider()
                        val status = when (r.state) {
                            "present" -> Status.PRESENT
                            "to_review" -> Status.REVIEW
                            "not_accepted" -> Status.REFUSED
                            else -> Status.ABSENT
                        }
                        ListRow(
                            title = r.name?.takeIf { it.isNotBlank() } ?: r.email.substringBefore('@'),
                            onClick = if (vm.canTap(r)) ({ vm.chosen = r }) else null,
                            subtitle = r.matricNo,
                            extra = if (r.markReason != null) {
                                { Text(markWords(r.markedBy, r.markReason, r.markNote), style = MaterialTheme.typography.bodySmall, color = App.colors.inkSoft) }
                            } else if (status == Status.REVIEW || status == Status.REFUSED) {
                                { Text(r.flags.joinToString("; ") { reasonWords(it) }, style = MaterialTheme.typography.bodySmall, color = look(status).color) }
                            } else {
                                null
                            },
                            trailing = { StatusPill(stateWords(r.state), status) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(text: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChecked, colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = App.colors.signal))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

