package dev.attendanz.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R
import dev.attendanz.app.ble.BlePermissions
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.net.LectureDto
import dev.attendanz.app.sound.SoundMode
import dev.attendanz.app.sound.Tier
import dev.attendanz.app.sound.effectiveSound
import kotlinx.coroutines.delay

/** The session this phone is running, if any: live, starting, or just stopped. */
@Composable
fun SessionStatus(vm: RunnerViewModel, onShowQr: () -> Unit) {
    val context = LocalContext.current
    when (val s = vm.broadcast.collectAsState().value) {
        is BroadcastStatus.Live -> LiveCard(s, vm, onShowQr)
        is BroadcastStatus.Starting -> Section("Starting ${s.label}…", trailing = {
            QuietButton(onClick = { vm.stopHere(context) }) { ButtonLabel("Cancel") }
        }) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
            Hint(s.note ?: "Getting the session from the server…")
        }
        is BroadcastStatus.Stopped -> Notice(
            s.reason,
            NoticeKind.WARNING,
            title = "Broadcast stopped: ${s.label}.",
            action = { QuietButton(onClick = vm::dismissStopped, color = App.colors.review) { ButtonLabel("OK") } },
        )
        BroadcastStatus.Idle -> Unit
    }
}

/**
 * Everything for starting a session: its kind and sound, today's lectures, lectures ready
 * with no internet, and a session outside the timetable. Shown in the Start session sheet.
 */
@Composable
fun StartSession(vm: RunnerViewModel, lectures: List<LectureDto>?, onScheduleChanged: () -> Unit) {
    val context = LocalContext.current
    val status by vm.broadcast.collectAsState()
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pendingAction
        pendingAction = null
        problem = vm.broadcastProblem(context)
        if (problem == null) action?.invoke()
    }

    /** Ask for Bluetooth permissions if needed, check the radio, then run [action]. */
    fun withBluetooth(action: () -> Unit) {
        val missing = BlePermissions.missing(context, BlePermissions.forBroadcast())
        if (missing.isNotEmpty()) {
            pendingAction = action
            permissions.launch(missing.toTypedArray())
            return
        }
        problem = vm.broadcastProblem(context)
        if (problem == null) action()
    }

    if (vm.offline) Notice("start from what was downloaded.", NoticeKind.OFFLINE, title = "No internet:")
    ErrorText(problem)
    vm.message?.let { Notice(it, NoticeKind.INFO) }
    if (status !is BroadcastStatus.Live) SessionOptions(vm)
    if (lectures != null) TodayForRunner(vm, lectures, status, ::withBluetooth, onScheduleChanged)
    OfflineReady(vm, status, ::withBluetooth)
    UnscheduledSection(vm, lectures.orEmpty(), status, ::withBluetooth, onScheduleChanged)
}

/** Lectures downloaded for the next 24 hours (ADR 0018): how a lecture starts with no internet. */
@Composable
private fun OfflineReady(vm: RunnerViewModel, status: BroadcastStatus, withBluetooth: (() -> Unit) -> Unit) {
    val records by vm.prepared.collectAsState()
    val context = LocalContext.current
    val serverNow = vm.serverNowFrom(ticking(30_000))
    val upcoming = records.filter { serverNow <= it.lectureEndsAtMillis || it.startedHere }
    if (upcoming.isEmpty()) return
    GroupLabel("Ready to start with no internet")
    if (!vm.offline) Hint("Saved on this phone, so you can start them even if the internet fails. A session started that way is always a Lecture.")
    GroupCard {
        upcoming.forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            val times = "${clockTime(java.time.Instant.ofEpochMilli(r.lectureStartsAtMillis).toString())} – " +
                clockTime(java.time.Instant.ofEpochMilli(r.lectureEndsAtMillis).toString())
            val expires = r.expiresAtMillis()
            val runningHere = r.startedHere && r.endedAtMillis == null && expires != null && serverNow < expires
            val blocked = if (runningHere) null else vm.problemFor(r, serverNow)
            ListRow(
                title = "${r.courseCode} · ${r.courseTitle}",
                subtitle = listOfNotNull(times, r.venue).joinToString(" · "),
                extra = {
                    when {
                        r.reportPending -> Hint("Started on this phone; the server will be told when you are online.")
                        !vm.offline || status is BroadcastStatus.Live -> Unit
                        runningHere -> PrimaryButton(onClick = { withBluetooth { vm.resumePrepared(context, r) } }, modifier = Modifier.padding(top = 8.dp), enabled = !vm.busy) {
                            ButtonLabel("Broadcast here")
                        }
                        blocked != null -> Hint(blocked)
                        !r.startedHere -> PrimaryButton(onClick = { withBluetooth { vm.startPrepared(context, r) } }, modifier = Modifier.padding(top = 8.dp), enabled = !vm.busy) {
                            ButtonLabel("Start (no internet)")
                        }
                    }
                },
            )
        }
    }
}

/** A clock for screens that change with time, ticking every [millis]. */
@Composable
private fun ticking(millis: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(millis) {
        while (true) {
            delay(millis)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Today's lectures of the courses this person runs, each with what can be done now. */
@Composable
private fun TodayForRunner(
    vm: RunnerViewModel,
    lectures: List<LectureDto>,
    status: BroadcastStatus,
    withBluetooth: (() -> Unit) -> Unit,
    onScheduleChanged: () -> Unit,
) {
    val context = LocalContext.current
    val today = todayInLagos().toString()
    val mine = lectures.filter { it.runs && it.date == today }
    val serverNow = vm.serverNowFrom(ticking(30_000))
    GroupLabel("Today's lectures to run")
    if (mine.isEmpty()) {
        Notice("None today. Set the timetable under Manage class, or start one not on the timetable below.", NoticeKind.QUIET, icon = R.drawable.ic_calendar)
        return
    }
    GroupCard {
        mine.forEachIndexed { i, lec ->
            if (i > 0) RowDivider()
            val live = lec.sessionId?.let { id -> vm.running.firstOrNull { it.sessionId == id } }
            val here = live != null && (status as? BroadcastStatus.Live)?.sessionId == live.sessionId
            val opens = epochMillis(lec.startsAt) - EARLY_START_MILLIS
            val canStart = !lec.cancelled && live == null && lec.sessionId == null &&
                serverNow in opens..epochMillis(lec.endsAt)
            ListRow(
                title = "${lec.courseCode} · ${lec.courseTitle}",
                subtitle = listOfNotNull("${clockTime(lec.startsAt)} – ${clockTime(lec.endsAt)}", lec.venue).joinToString(" · ") +
                    if (live != null && !here) "\nLive on another phone" else "",
                trailing = {
                    when {
                        lec.cancelled -> StatusPill("Cancelled", Status.REFUSED)
                        here -> StatusPill("Live", Status.PRESENT, icon = R.drawable.ic_broadcast)
                        live != null -> Unit
                        lec.sessionId != null -> StatusPill("Taken", Status.PRESENT)
                        serverNow > epochMillis(lec.endsAt) -> StatusPill("Over", Status.ABSENT)
                        serverNow < opens -> StatusPill("From ${clockTime(java.time.Instant.ofEpochMilli(opens).toString())}", Status.ABSENT)
                        canStart -> PrimaryButton(
                            onClick = { withBluetooth { vm.start(context, lec.courseId, lec.courseCode, lec.id, onScheduleChanged) } },
                            enabled = !vm.busy && status !is BroadcastStatus.Live,
                        ) { ButtonLabel("Start") }
                    }
                },
                extra = if (live != null && !here) {
                    {
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton(
                                onClick = { withBluetooth { vm.resume(context, live) } },
                                modifier = Modifier.weight(1.4f),
                                enabled = !vm.busy && status !is BroadcastStatus.Live,
                            ) { ButtonLabel("Broadcast here") }
                            SecondaryButton(onClick = { vm.end(context, live.sessionId, onScheduleChanged) }, modifier = Modifier.weight(1f), enabled = !vm.busy, danger = true) {
                                ButtonLabel("End")
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
    }
}

/** Sessions with no planned lecture: start one for any course, and manage live ones. */
@Composable
private fun UnscheduledSection(
    vm: RunnerViewModel,
    lectures: List<LectureDto>,
    status: BroadcastStatus,
    withBluetooth: (() -> Unit) -> Unit,
    onScheduleChanged: () -> Unit,
) {
    val context = LocalContext.current
    val courses = vm.courses ?: return
    if (courses.isEmpty()) return
    val planned = lectures.mapNotNull { it.sessionId }.toSet()
    val liveUnplanned = vm.running.filter { it.sessionId !in planned }
    var open by remember { mutableStateOf(false) }
    GroupLabel("Without the timetable")
    if (liveUnplanned.isNotEmpty()) {
        GroupCard {
            liveUnplanned.forEachIndexed { i, live ->
                if (i > 0) RowDivider()
                val here = (status as? BroadcastStatus.Live)?.sessionId == live.sessionId
                ListRow(
                    title = "${live.courseCode} · ${live.courseTitle}",
                    subtitle = if (here) "Live, broadcasting from this phone" else "Live on another phone",
                    trailing = { if (here) StatusPill("Live", Status.PRESENT, icon = R.drawable.ic_broadcast) },
                    extra = if (here) null else {
                        {
                            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryButton(
                                    onClick = { withBluetooth { vm.resume(context, live) } },
                                    modifier = Modifier.weight(1.4f),
                                    enabled = !vm.busy && status !is BroadcastStatus.Live,
                                ) { ButtonLabel("Broadcast here") }
                                SecondaryButton(onClick = { vm.end(context, live.sessionId, onScheduleChanged) }, modifier = Modifier.weight(1f), enabled = !vm.busy, danger = true) {
                                    ButtonLabel("End")
                                }
                            }
                        }
                    },
                )
            }
        }
    }
    SecondaryButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
        ButtonLabel(if (open) "Hide the course list" else "Start a session not on the timetable")
    }
    if (open) {
        Hint("For a class that is not on the timetable, such as a make-up class.")
        GroupCard {
            courses.forEachIndexed { i, course ->
                if (i > 0) RowDivider()
                ListRow(
                    title = "${course.code} · ${course.title}",
                    trailing = {
                        PrimaryButton(
                            onClick = {
                                withBluetooth {
                                    vm.start(context, course.id, course.code, null) {
                                        open = false
                                        onScheduleChanged()
                                    }
                                }
                            },
                            enabled = !vm.busy && status !is BroadcastStatus.Live && vm.runningFor(course.id) == null,
                        ) { ButtonLabel("Start") }
                    },
                )
            }
        }
    }
}

/** "10:00–12:00 · CSC401 · LT1" and the course title. */
@Composable
fun LectureLine(lec: LectureDto) {
    Column {
        Text(
            listOfNotNull("${clockTime(lec.startsAt)}–${clockTime(lec.endsAt)}", lec.courseCode, lec.venue).joinToString(" · "),
            style = MaterialTheme.typography.titleSmall,
        )
        Hint(lec.courseTitle + (if (lec.extra) " · extra lecture" else "") + (if (lec.cancelled) " · cancelled" else ""))
    }
}

private const val EARLY_START_MILLIS = 15 * 60 * 1000L

/** How the next session is run: its kind (ADR 0015) and whether this phone plays the sound token. */
@Composable
private fun SessionOptions(vm: RunnerViewModel) {
    val sound by vm.soundMode.collectAsState()
    GroupLabel("Next session")
    GroupCard {
        Tier.entries.forEachIndexed { i, t ->
            if (i > 0) RowDivider()
            ChoiceRow(selected = vm.tier == t, onSelect = { vm.chooseTier(t) }, title = t.label, detail = t.help)
        }
    }
    SoundChoice(vm, vm.tier, sound)
}

/** Off / near-ultrasound / audible. A Test cannot be run without sound. */
@Composable
private fun SoundChoice(vm: RunnerViewModel, tier: Tier, chosen: SoundMode) {
    GroupLabel("Sound")
    GroupCard {
        SoundMode.entries.forEachIndexed { i, m ->
            if (i > 0) RowDivider()
            val locked = tier == Tier.TEST && m == SoundMode.OFF
            ChoiceRow(
                selected = effectiveSound(tier, chosen) == m,
                onSelect = { vm.chooseSound(m) },
                title = m.label,
                detail = if (locked) "Not for a Test: it needs sound." else null,
                enabled = !locked,
            )
        }
    }
    Hint("Near-ultrasound is a sound most people cannot hear. If phones do not pick it up, use the audible one. Keep the media volume up.")
}

@Composable
private fun ChoiceRow(selected: Boolean, onSelect: () -> Unit, title: String, detail: String?, enabled: Boolean = true) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, colors = RadioButtonDefaults.colors(selectedColor = App.colors.signal))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) App.colors.ink else App.colors.inkSoft)
            if (detail != null) Hint(detail)
        }
    }
}

/** The live card from plain values (so it can be drawn in tests too). */
@Composable
fun LiveCardView(
    course: String,
    tier: String,
    checkedIn: Int?,
    notYet: Int?,
    instruction: String,
    broadcasting: Boolean,
    busy: Boolean,
    onEnd: () -> Unit,
    onShowQr: () -> Unit,
    onMissing: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = App.colors.liveCard, contentColor = Color.White) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Taking attendance", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
                    Text(course, style = MaterialTheme.typography.titleMedium)
                }
                Pill(tier, Color.White, tint = Color.White.copy(alpha = 0.18f), icon = R.drawable.ic_broadcast)
            }
            Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) {
                SignalRings(active = broadcasting, modifier = Modifier.size(210.dp), color = Color.White)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AnimatedContent(
                        targetState = checkedIn,
                        transitionSpec = {
                            if (reduced) {
                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                            } else {
                                (slideInVertically(tween(400)) { it } + fadeIn(tween(400))) togetherWith
                                    (slideOutVertically(tween(400)) { -it } + fadeOut(tween(250)))
                            }
                        },
                        label = "count",
                    ) { n -> Text(n?.toString() ?: "–", style = MaterialTheme.typography.displayLarge) }
                    Text("checked in", style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (notYet != null) {
                Text(
                    if (notYet == 0) "Everyone has checked in." else "$notYet not checked in yet",
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            Text(instruction, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OnColorButton("End session", Modifier.weight(1f), enabled = !busy, onClick = onEnd)
                OnColorButton("Show QR code", Modifier.weight(1f), onClick = onShowQr)
            }
            OnColorButton("Who's missing", Modifier.fillMaxWidth(), filled = true, onClick = onMissing)
        }
    }
}

/**
 * The rep's live card: the count of students in, rolling up inside the broadcast's rings, how
 * many are still missing, and the three things a rep does during a lecture.
 */
@Composable
private fun LiveCard(s: BroadcastStatus.Live, vm: RunnerViewModel, onShowQr: () -> Unit) {
    val context = LocalContext.current
    var showMissing by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.window) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val info = vm.running.firstOrNull { it.sessionId == s.sessionId }
    val secondsLeft = ((s.nextChangeAtMillis - vm.serverNowFrom(now)) / 1000).coerceAtLeast(0)
    LiveCardView(
        course = info?.let { "${it.courseCode} · ${it.courseTitle}" } ?: s.label,
        tier = s.tier.label,
        checkedIn = vm.checkedIn,
        notYet = vm.notYet.size.takeIf { vm.register.isNotEmpty() },
        instruction = if (s.problem == null) {
            "Keep this phone in the room with Bluetooth on. Code ${s.shortId}, changes in $secondsLeft s."
        } else {
            "Paused until the problem below is fixed."
        },
        broadcasting = s.problem == null,
        busy = vm.busy,
        onEnd = { vm.end(context, s.sessionId) },
        onShowQr = onShowQr,
        onMissing = { showMissing = true },
    )
    s.problem?.let { Notice(it, NoticeKind.ERROR, icon = R.drawable.ic_bluetooth) }
    s.soundProblem?.let { Notice(it, NoticeKind.WARNING, icon = R.drawable.ic_speaker) }
    s.volumeWarning?.let { Notice(it, NoticeKind.WARNING, icon = R.drawable.ic_speaker) }
    Section("Session settings") {
        Hint(s.tier.label + if (s.sound != SoundMode.OFF) ", with ${s.sound.label.lowercase()} sound" else ", no sound")
        val chosen by vm.soundMode.collectAsState()
        SoundChoice(vm, s.tier, chosen)
        SecondaryButton(onClick = { vm.stopHere(context) }, modifier = Modifier.fillMaxWidth(), danger = true) {
            ButtonLabel("Stop broadcasting here")
        }
    }
    if (showMissing) {
        MissingSheet(
            vm,
            sessionId = s.sessionId,
            course = info?.let { "${it.courseCode}: ${it.courseTitle}" } ?: s.label,
            whenLabel = dateTimeLabel(info?.startedAt ?: java.time.Instant.now().toString()),
            onDismiss = { showMissing = false },
        )
    }
}
