package dev.attendanz.app.ui

import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import dev.attendanz.app.net.PastClassBody
import dev.attendanz.app.net.RegisterRowDto
import dev.attendanz.app.net.api
import dev.attendanz.app.net.download
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** How the register, its CSV files and the printed sheets are ordered (ADR 0037). */
enum class RegisterOrder(val wire: String, val label: String) {
    MATRIC("matric", "Matric number"),
    NAME("name", "Name"),
}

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

    /** A past class being filled in (ADR 0037), or null. */
    var draft by mutableStateOf<PastClassDraft?>(null)

    /** A calm confirmation after something was saved or removed. */
    var info by mutableStateOf<String?>(null)

    var confirmRemove by mutableStateOf(false)

    fun startPastClass() = act {
        val id = course?.id ?: return@act
        info = null
        val students = api { c.api.courseStudents(id) }.filter { it.userId != c.userId }
        draft = PastClassDraft(students)
    }

    fun savePastClass() = act {
        val d = draft ?: return@act
        val id = course?.id ?: return@act
        val iso = d.startsAtIso() ?: return@act
        val held = api { c.api.addPastClass(id, PastClassBody(iso, d.minutes, d.ticked.toList())) }
        sessions = api { c.api.heldSessions(id) }
        draft = null
        info = "Added. ${held.present} ${if (held.present == 1) "student" else "students"} marked present, “Taken before Attendanz”."
    }

    fun removePastClass() = act {
        val id = course?.id ?: return@act
        val sid = session?.sessionId ?: return@act
        confirmRemove = false
        api { c.api.removePastClass(id, sid) }
        sessions = api { c.api.heldSessions(id) }
        session = null
        rows = emptyList()
        info = "The past class was removed."
    }

    /** Matric number unless the rep asks for names. It applies to the list, the CSV and the PDFs. */
    var order by mutableStateOf(RegisterOrder.MATRIC)
        private set

    fun changeOrder(to: RegisterOrder) {
        if (to == order) return
        order = to
        session?.let { s -> act { rows = api { c.api.sessionRegister(s.sessionId, order.wire) } } }
    }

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
        rows = api { c.api.sessionRegister(sessionId, order.wire) }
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
        rows = api { c.api.sessionRegister(chosen.sessionId, order.wire) }
        session = chosen
    }

    /** One step back; false if already at the list of courses. */
    fun up(): Boolean {
        message = null
        saved = null
        info = null
        return when {
            draft != null -> {
                draft = null
                true
            }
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
        download { if (tickSheet) c.api.courseSheet(id, from, order.wire) else c.api.coursePdf(id, from, everySheet, includeAbsent, order.wire) }
    } else {
        val id = session?.sessionId ?: return null
        download { c.api.sessionPdf(id, includeAbsent, order.wire) }
    }

    private fun pdfName(wholeCourse: Boolean): String =
        if (wholeCourse) "${course?.code}-${if (tickSheet) "sheet" else "attendance"}" else "${course?.code}-${lagosDate(session?.startedAt ?: return "attendance")}"

    /** The file just saved, still in the cache: offered for sharing and opening. */
    var saved by mutableStateOf<String?>(null)

    /**
     * Make the file first, then [ask] where to put it. The save screen creates an empty file, so
     * it is only opened once there is something to fill it with.
     */
    fun prepare(wholeCourse: Boolean, csv: Boolean, ask: (fileName: String) -> Unit) = act {
        saved = null
        val bytes = (if (csv) csvBytes(wholeCourse) else pdfBytes(wholeCourse)) ?: return@act
        val name = if (csv && wholeCourse) "${course?.code}-attendance" else pdfName(wholeCourse)
        val fileName = fileSafe(name) + if (csv) ".csv" else ".pdf"
        withContext(Dispatchers.IO) { PdfFiles.write(c.app, fileName, bytes) }
        ask(fileName)
    }

    /**
     * Fill the file the rep chose. Not through [act]: after Android has closed the app and reopened
     * it, the screen is already loading, and that must not drop the save.
     */
    fun finishSave(to: Uri, fileName: String) {
        viewModelScope.launch {
            val written = withContext(Dispatchers.IO) {
                try {
                    PdfFiles.copyTo(c.app, fileName, to)
                    true
                } catch (e: IOException) {
                    false
                } catch (e: SecurityException) {
                    false
                }
            }
            if (written) saved = fileName else message = "The file could not be saved. Try again."
        }
    }

    /** Open the share sheet (WhatsApp, email, Drive...) with the PDF. */
    fun sharePdf(wholeCourse: Boolean) = act {
        saved = null
        val bytes = pdfBytes(wholeCourse) ?: return@act
        val fileName = fileSafe(pdfName(wholeCourse)) + ".pdf"
        withContext(Dispatchers.IO) { PdfFiles.write(c.app, fileName, bytes) }
        PdfFiles.share(c.app, fileName)
    }

    /** Open Android's print dialog (printers, or "Save as PDF"). */
    fun printPdf(context: android.content.Context, wholeCourse: Boolean) = act {
        val bytes = pdfBytes(wholeCourse) ?: return@act
        PdfFiles.print(context, pdfName(wholeCourse), bytes)
    }

    /** The open session's register, or the whole course's, for a spreadsheet. */
    private suspend fun csvBytes(wholeCourse: Boolean): ByteArray? = if (wholeCourse) {
        val id = course?.id ?: return null
        download { c.api.courseCsv(id, order.wire) }
    } else {
        val id = session?.sessionId ?: return null
        download { c.api.sessionCsv(id, order.wire) }
    }

    fun openSaved(context: android.content.Context) {
        val fileName = saved ?: return
        if (!PdfFiles.open(context, fileName)) message = "No app on this phone opens this kind of file. You can still share it."
    }

    fun shareSaved(context: android.content.Context) = saved?.let { PdfFiles.share(context, it) }

    fun printSaved(context: android.content.Context) {
        val fileName = saved ?: return
        val file = PdfFiles.file(c.app, fileName)
        if (file.exists()) PdfFiles.print(context, fileName.substringBeforeLast('.'), file.readBytes())
    }
}

@Composable
fun RegisterScreen(vm: RegisterViewModel, onLeave: () -> Unit) {
    LaunchedEffect(Unit) { vm.load() }
    val back = { if (!vm.up()) onLeave() }
    BackHandler(onBack = back)
    // Which cached file the open save screen is for; kept if Android rebuilds the app meanwhile.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    fun chosen(uri: Uri?) {
        val fileName = pending
        pending = null
        if (uri != null && fileName != null) vm.finishSave(uri, fileName)
    }
    val pdfTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { chosen(it) }
    val csvTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { chosen(it) }
    fun save(wholeCourse: Boolean, csv: Boolean) = vm.prepare(wholeCourse, csv) { fileName ->
        pending = fileName
        (if (csv) csvTo else pdfTo).launch(fileName)
    }
    val saving = LocalContext.current
    vm.saved?.let { fileName ->
        AppSheet(onDismiss = { vm.saved = null }) {
            SavedFileActions(
                fileName,
                onShare = { vm.shareSaved(saving) },
                onOpen = { vm.openSaved(saving) },
                onPrint = if (fileName.endsWith(".pdf")) ({ vm.printSaved(saving) }) else null,
                onDone = { vm.saved = null },
            )
        }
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
    val draft = vm.draft
    if (course != null && draft != null) {
        PastClassPage(course, draft, vm.busy, vm.message, onBack = back, onSave = { vm.savePastClass() })
        return
    }
    if (vm.confirmRemove && session != null) {
        RemovePastClassDialog(dateTimeLabel(session.startedAt), onRemove = { vm.removePastClass() }, onDismiss = { vm.confirmRemove = false })
    }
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
        vm.message?.let { Notice(it, NoticeKind.ERROR) }
        vm.info?.let { Notice(it, NoticeKind.INFO) }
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
                    EmptyState(
                        R.drawable.ic_document,
                        "No attendance yet",
                        "When you take attendance for this course, each class appears here. Took classes on paper before? You can add them.",
                        action = { SecondaryButton(onClick = { vm.startPastClass() }, enabled = !vm.busy) { ButtonLabel("Add a past class") } },
                    )
                } else {
                    Section("Whole course") {
                        SegmentedChoice(listOf("Tick sheet", "Totals"), if (vm.tickSheet) 0 else 1) { vm.tickSheet = it == 0 }
                        Hint(
                            if (vm.tickSheet) "Everyone in the order below, with a tick under each class they attended."
                            else "How many classes each student attended, and the percentage.",
                        )
                        OrderChoice(vm.order, vm::changeOrder)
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
                        PrimaryButton(onClick = { save(wholeCourse = true, csv = false) }, enabled = !vm.busy, icon = R.drawable.ic_document, modifier = Modifier.fillMaxWidth()) {
                            ButtonLabel("Save PDF")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton(onClick = { vm.sharePdf(true) }, enabled = !vm.busy, icon = R.drawable.ic_share, modifier = Modifier.weight(1f)) { ButtonLabel("Share") }
                            SecondaryButton(onClick = { vm.printPdf(context, true) }, enabled = !vm.busy, icon = R.drawable.ic_print, modifier = Modifier.weight(1f)) { ButtonLabel("Print") }
                        }
                        QuietButton(onClick = { save(wholeCourse = true, csv = true) }, enabled = !vm.busy) {
                            ButtonLabel("Save as CSV for a spreadsheet")
                        }
                        RowDivider()
                        Hint("Took a class on paper before using Attendanz?")
                        SecondaryButton(onClick = { vm.startPastClass() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                            ButtonLabel("Add a past class")
                        }
                    }
                    GroupLabel("Classes")
                    GroupCard {
                        vm.sessions.forEachIndexed { i, s ->
                            if (i > 0) RowDivider()
                            ListRow(
                                title = dateTimeLabel(s.startedAt),
                                subtitle = (if (s.onPaper) "On paper · " else "") + "${s.present} present" +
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
                        SecondaryButton(onClick = { save(wholeCourse = false, csv = false) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Save PDF") }
                        SecondaryButton(onClick = { vm.sharePdf(false) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Share") }
                        SecondaryButton(onClick = { vm.printPdf(context, false) }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { ButtonLabel("Print") }
                    }
                    QuietButton(onClick = { save(wholeCourse = false, csv = true) }, enabled = !vm.busy) {
                        ButtonLabel("Save as CSV for a spreadsheet")
                    }
                }
                if (session.onPaper) {
                    Notice("Entered by hand from a paper register, before Attendanz was used.", NoticeKind.QUIET)
                    QuietButton(onClick = { vm.confirmRemove = true }, enabled = !vm.busy, color = App.colors.refused) {
                        ButtonLabel("Remove this past class")
                    }
                }
                GroupLabel("Register")
                OrderChoice(vm.order, vm::changeOrder)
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

/** Matric number or name: one choice for the list on screen and for everything saved from it. */
@Composable
private fun OrderChoice(order: RegisterOrder, onChange: (RegisterOrder) -> Unit) {
    Text("Order", style = MaterialTheme.typography.labelLarge, color = App.colors.inkSoft)
    SegmentedChoice(RegisterOrder.entries.map { it.label }, order.ordinal) { onChange(RegisterOrder.entries[it]) }
}

@Composable
private fun OptionRow(text: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChecked, colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = App.colors.signal))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}


/** After a save: send it on, look at it, or print it. */
@Composable
fun SavedFileActions(fileName: String, onShare: () -> Unit, onOpen: () -> Unit, onPrint: (() -> Unit)?, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Saved", style = PageTitle)
        Mono(fileName)
        PrimaryButton(onClick = onShare, icon = R.drawable.ic_share, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Share") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(onClick = onOpen, icon = R.drawable.ic_eye, modifier = Modifier.weight(1f)) { ButtonLabel("Open") }
            if (onPrint != null) SecondaryButton(onClick = onPrint, icon = R.drawable.ic_print, modifier = Modifier.weight(1f)) { ButtonLabel("Print") }
        }
        QuietButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Done") }
    }
}
