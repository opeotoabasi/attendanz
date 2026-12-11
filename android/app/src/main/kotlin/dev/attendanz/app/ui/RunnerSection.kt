package dev.attendanz.app.ui

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.scale
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import dev.attendanz.app.sound.SoundMode
import dev.attendanz.app.sound.Tier
import dev.attendanz.app.sound.effectiveSound
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.attendanz.app.ble.BlePermissions
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.net.LectureDto
import kotlinx.coroutines.delay

/** The session this phone is running, if any: live, starting, or just stopped. */
@Composable
fun SessionStatus(vm: RunnerViewModel, onShowQr: () -> Unit) {
    val context = LocalContext.current
    when (val s = vm.broadcast.collectAsState().value) {
        is BroadcastStatus.Live -> LiveCard(s, vm, onShowQr)
        is BroadcastStatus.Starting -> Section("Starting ${s.label}") {
            Text(s.note ?: "Getting the session from the server…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SecondaryButton(onClick = { vm.stopHere(context) }) { Text("Cancel") }
        }
        is BroadcastStatus.Stopped -> Section("Broadcast stopped: ${s.label}") {
            Text(s.reason)
            QuietButton(onClick = vm::dismissStopped) { Text("OK") }
        }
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

    ErrorText(problem)
    vm.message?.let { Hint(it) }
    if (status !is BroadcastStatus.Live) SessionOptions(vm)
    if (lectures != null) TodayForRunner(vm, lectures, status, ::withBluetooth, onScheduleChanged)
    OfflineReady(vm, status, ::withBluetooth)
    UnscheduledSection(vm, lectures.orEmpty(), status, ::withBluetooth, onScheduleChanged)
}

/**
 * Lectures downloaded for the next 24 hours (ADR 0018). With no internet they are how a
 * lecture is started; with it, they are only listed, so the rep knows the phone is ready.
 */
@Composable
private fun OfflineReady(vm: RunnerViewModel, status: BroadcastStatus, withBluetooth: (() -> Unit) -> Unit) {
    val records by vm.prepared.collectAsState()
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val serverNow = vm.serverNowFrom(now)
    val upcoming = records.filter { serverNow <= it.lectureEndsAtMillis || it.startedHere }
    if (upcoming.isEmpty()) return
    Section(if (vm.offline) "No internet: start from what was downloaded" else "Ready to start with no internet") {
        if (!vm.offline) {
            Text(
                "These lectures are saved on this phone, so you can start them even if the internet fails. " +
                    "A session started that way is always a Lecture.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        upcoming.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider()
            val times = "${clockTime(java.time.Instant.ofEpochMilli(r.lectureStartsAtMillis).toString())}–" +
                clockTime(java.time.Instant.ofEpochMilli(r.lectureEndsAtMillis).toString())
            Text(listOfNotNull(times, r.courseCode, r.venue).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
            val expires = r.expiresAtMillis()
            val runningHere = r.startedHere && r.endedAtMillis == null && expires != null && serverNow < expires
            when {
                r.reportPending -> Text("Started on this phone; the server will be told when you are online.", style = MaterialTheme.typography.bodySmall)
                else -> Text(r.courseTitle, style = MaterialTheme.typography.bodySmall)
            }
            if (vm.offline && status !is BroadcastStatus.Live) {
                val problem = if (runningHere) null else vm.problemFor(r, serverNow)
                if (runningHere) {
                    PrimaryButton(onClick = { withBluetooth { vm.resumePrepared(context, r) } }, enabled = !vm.busy) {
                        Text("Broadcast here")
                    }
                } else if (problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodySmall)
                } else if (!r.startedHere) {
                    PrimaryButton(onClick = { withBluetooth { vm.startPrepared(context, r) } }, enabled = !vm.busy) {
                        Text("Start (no internet)")
                    }
                }
            }
        }
        ErrorText(vm.message)
    }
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
    Section("Today's lectures to run") {
        if (mine.isEmpty()) {
            Text("None today. Set the timetable under Manage class, or start without the timetable below.")
        }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(30_000)
                now = System.currentTimeMillis()
            }
        }
        val serverNow = vm.serverNowFrom(now)
        mine.forEachIndexed { i, lec ->
            if (i > 0) HorizontalDivider()
            LectureLine(lec)
            val live = lec.sessionId?.let { id -> vm.running.firstOrNull { it.sessionId == id } }
            val broadcastingHere = live != null && (status as? BroadcastStatus.Live)?.sessionId == live.sessionId
            val opens = epochMillis(lec.startsAt) - EARLY_START_MILLIS
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    lec.cancelled -> Text("Cancelled", style = MaterialTheme.typography.bodySmall)
                    broadcastingHere -> Text("Live, broadcasting from this phone")
                    live != null -> {
                        PrimaryButton(
                            onClick = { withBluetooth { vm.resume(context, live) } },
                            enabled = !vm.busy && status !is BroadcastStatus.Live,
                        ) { Text("Broadcast here") }
                        SecondaryButton(onClick = { vm.end(context, live.sessionId, onScheduleChanged) }, enabled = !vm.busy) {
                            Text("End")
                        }
                    }
                    lec.sessionId != null -> Text("Attendance taken", style = MaterialTheme.typography.bodySmall)
                    serverNow > epochMillis(lec.endsAt) -> Text("Over, no attendance taken", style = MaterialTheme.typography.bodySmall)
                    serverNow < opens -> Text(
                        "You can start from ${clockTime(java.time.Instant.ofEpochMilli(opens).toString())}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> PrimaryButton(
                        onClick = { withBluetooth { vm.start(context, lec.courseId, lec.courseCode, lec.id, onScheduleChanged) } },
                        enabled = !vm.busy && status !is BroadcastStatus.Live,
                    ) { Text("Start") }
                }
            }
        }
        if (vm.busy) CircularProgressIndicator()
        ErrorText(vm.message)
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
    Section("Without the timetable") {
        liveUnplanned.forEach { live ->
            Text("${live.courseCode} · live (unscheduled)", style = MaterialTheme.typography.titleSmall)
            val here = (status as? BroadcastStatus.Live)?.sessionId == live.sessionId
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (here) {
                    Text("Broadcasting from this phone")
                } else {
                    PrimaryButton(
                        onClick = { withBluetooth { vm.resume(context, live) } },
                        enabled = !vm.busy && status !is BroadcastStatus.Live,
                    ) { Text("Broadcast here") }
                    SecondaryButton(onClick = { vm.end(context, live.sessionId, onScheduleChanged) }, enabled = !vm.busy) {
                        Text("End")
                    }
                }
            }
        }
        if (!open) {
            SecondaryButton(onClick = { open = true }) { Text("Start a session not on the timetable") }
        } else {
            Text("For a class that is not on the timetable, e.g. a make-up class.", style = MaterialTheme.typography.bodySmall)
            courses.forEach { course ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${course.code} · ${course.title}", Modifier.weight(1f))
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
                    ) { Text("Start") }
                }
            }
            QuietButton(onClick = { open = false }) { Text("Close") }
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
        Text(
            lec.courseTitle + (if (lec.extra) " · extra lecture" else "") + (if (lec.cancelled) " · cancelled" else ""),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private const val EARLY_START_MILLIS = 15 * 60 * 1000L

/** How the next session is run: its tier (ADR 0015) and whether this phone plays the sound token. */
@Composable
private fun SessionOptions(vm: RunnerViewModel) {
    val sound by vm.soundMode.collectAsState()
    Section("Next session") {
        Text("Kind of session", style = MaterialTheme.typography.labelLarge)
        Tier.entries.forEach { t ->
            ChoiceRow(selected = vm.tier == t, onSelect = { vm.chooseTier(t) }, title = t.label, detail = t.help)
        }
        SoundChoice(vm, vm.tier, sound)
    }
}

/** Off / near-ultrasound / audible. A Test cannot be run without sound. */
@Composable
private fun SoundChoice(vm: RunnerViewModel, tier: Tier, chosen: SoundMode) {
    Text("Sound token from this phone's speaker", style = MaterialTheme.typography.labelLarge)
    SoundMode.entries.forEach { m ->
        val locked = tier == Tier.TEST && m == SoundMode.OFF
        ChoiceRow(
            selected = effectiveSound(tier, chosen) == m,
            onSelect = { vm.chooseSound(m) },
            title = m.label,
            detail = if (locked) "Not for a Test: it needs sound." else null,
            enabled = !locked,
        )
    }
    Text(
        "Sound helps when Bluetooth reaches the next room. Near-ultrasound is barely audible; " +
            "if students cannot hear it on their phones, try the audible one. Keep the media volume up.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun ChoiceRow(selected: Boolean, onSelect: () -> Unit, title: String, detail: String?, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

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
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Taking attendance", style = MaterialTheme.typography.titleSmall, color = LocalContentColor.current.copy(alpha = 0.8f))
            Text(s.label, style = MaterialTheme.typography.headlineSmall)
            // The count in the middle of the broadcast's rings; it rolls up as students arrive.
            Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                SignalRings(active = s.problem == null, modifier = Modifier.matchParentSize(), color = Color.White)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AnimatedContent(
                        targetState = vm.checkedIn,
                        transitionSpec = {
                            (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
                        },
                        label = "count",
                    ) { n -> Text(n?.toString() ?: "…", style = MaterialTheme.typography.displayMedium) }
                    Text("checked in", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (vm.register.isNotEmpty()) {
                Text(
                    if (vm.notYet.isEmpty()) "Everyone has checked in." else "${vm.notYet.size} not checked in yet",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            val secondsLeft = ((s.nextChangeAtMillis - vm.serverNowFrom(now)) / 1000).coerceAtLeast(0)
            Text(
                if (s.problem == null) "Keep this phone in the room with Bluetooth on. Code ${s.shortId}, changes in $secondsLeft s."
                else "Paused.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                s.tier.label + if (s.sound != SoundMode.OFF) ", with ${s.sound.label.lowercase()} sound" else ", no sound",
                style = MaterialTheme.typography.bodySmall,
            )
            ErrorText(s.problem)
            ErrorText(s.soundProblem)
            ErrorText(s.volumeWarning)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LightButton("End session", Modifier.weight(1f), enabled = !vm.busy) { vm.end(context, s.sessionId) }
                LightButton("Show QR code", Modifier.weight(1f), filled = false, onClick = onShowQr)
            }
            LightButton("Who's missing", Modifier.fillMaxWidth(), filled = false) { showMissing = true }
            if (showMissing) {
                val info = vm.running.firstOrNull { it.sessionId == s.sessionId }
                MissingSheet(
                    vm,
                    sessionId = s.sessionId,
                    course = info?.let { "${it.courseCode}: ${it.courseTitle}" } ?: s.label,
                    whenLabel = dateTimeLabel(info?.startedAt ?: java.time.Instant.now().toString()),
                    onDismiss = { showMissing = false },
                )
            }
        }
    }
    Section("Session settings") {
        val chosen by vm.soundMode.collectAsState()
        SoundChoice(vm, s.tier, chosen)
        QuietButton(onClick = { vm.stopHere(context) }) { Text("Stop broadcasting on this phone only") }
    }
}

/** A button on the blue live card: white, or white outline. */
@Composable
private fun LightButton(text: String, modifier: Modifier, enabled: Boolean = true, filled: Boolean = true, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.95f else 1f, spring(dampingRatio = 0.5f), label = "light")
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.scale(scale),
        shape = MaterialTheme.shapes.medium,
        color = if (filled) Color.White else Color.Transparent,
        contentColor = if (filled) MaterialTheme.colorScheme.primary else Color.White,
        border = if (filled) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)),
        interactionSource = source,
    ) {
        Box(Modifier.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}
