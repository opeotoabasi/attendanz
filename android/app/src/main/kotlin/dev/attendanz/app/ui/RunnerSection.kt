package dev.attendanz.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.background
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
fun SessionStatus(vm: RunnerViewModel, onOpen: () -> Unit) {
    val context = LocalContext.current
    when (val s = vm.broadcast.collectAsState().value) {
        is BroadcastStatus.Live -> LiveSummary(s.label, vm.checkedIn, vm.students, onOpen)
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
fun ColumnScope.StartSession(vm: RunnerViewModel, lectures: List<LectureDto>?, onScheduleChanged: () -> Unit) {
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

    var tries by remember { mutableIntStateOf(0) }

    /** Ask for Bluetooth permissions if needed, check the radio, then run [action]. */
    fun withBluetooth(action: () -> Unit) {
        tries++
        val missing = BlePermissions.missing(context, BlePermissions.forBroadcast())
        if (missing.isNotEmpty()) {
            pendingAction = action
            permissions.launch(missing.toTypedArray())
            return
        }
        problem = vm.broadcastProblem(context)
        if (problem == null) action()
    }

    BluetoothGate(
        if (status is BroadcastStatus.Live) BROADCAST_NEEDS_BLUETOOTH else "Your classmates' phones find yours by Bluetooth.",
        again = tries,
    ) { problem = null }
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
    if (!vm.offline) Hint("Saved on this phone, so you can start them even if the internet fails. A session started that way is always an Open class.")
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
fun ticking(millis: Long): Long {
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
    PrimaryButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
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

/** How the next session is run: its kind (ADR 0015) and which signals this phone sends. */
@Composable
private fun ColumnScope.SessionOptions(vm: RunnerViewModel) {
    val sound by vm.soundMode.collectAsState()
    var aboutSound by rememberSaveable { mutableStateOf(false) }
    Text("What kind of class", style = MaterialTheme.typography.titleSmall)
    SegmentedChoice(Tier.offered.map { it.label }, Tier.offered.indexOf(vm.tier)) { vm.chooseTier(Tier.offered[it]) }
    Hint(vm.tier.help)
    Text("Keep it open for", style = MaterialTheme.typography.titleSmall)
    val now = vm.serverNowFrom(ticking(10_000))
    TimerDial(vm.minutes, vm::chooseMinutes, Modifier.align(Alignment.CenterHorizontally), detail = "until ${millisClock(now + vm.minutes * 60_000L)}")
    val quick = listOf(5, 10, 15, 30)
    SegmentedChoice(quick.map { "$it min" }, quick.indexOf(vm.minutes)) { vm.chooseMinutes(quick[it]) }
    Hint("It closes by itself. You can add time or end it early while it runs.")
    Text("How students check in", style = MaterialTheme.typography.titleSmall)
    GroupCard {
        SignalRow(R.drawable.ic_bluetooth, "Bluetooth", "Phones near you") { Pill("Always on", App.colors.ink, tint = App.colors.sunken) }
        RowDivider()
        SoundRow(vm, vm.tier, sound) { aboutSound = !aboutSound }
        RowDivider()
        SignalRow(R.drawable.ic_qr, "QR code", "Show it any time during the session") {}
    }
    if (aboutSound) SoundKind(vm, vm.tier, sound)
    Hint("Bluetooth and sound together make it hard to check in from outside the room.")
}

/** Sound on or off, and which sound. A Test cannot be run without it. */
@Composable
fun SoundChoice(vm: RunnerViewModel, tier: Tier, chosen: SoundMode) {
    var about by rememberSaveable { mutableStateOf(false) }
    GroupCard { SoundRow(vm, tier, chosen) { about = !about } }
    if (about) SoundKind(vm, tier, chosen)
}

@Composable
private fun SoundRow(vm: RunnerViewModel, tier: Tier, chosen: SoundMode, onInfo: () -> Unit) {
    val on = effectiveSound(tier, chosen) != SoundMode.OFF
    val locked = tier == Tier.TEST
    val c = App.colors
    SignalRow(R.drawable.ic_wave, "Sound", if (locked) "A test always needs it" else "A tone that stays in the room") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (on) IconAction(R.drawable.ic_info, "About the sound", onInfo)
            Switch(
                checked = on,
                onCheckedChange = { vm.chooseSound(if (it) SoundMode.NEAR_ULTRASOUND else SoundMode.OFF) },
                enabled = !locked,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = c.signal, checkedTrackColor = c.ink, checkedBorderColor = c.ink,
                    disabledCheckedThumbColor = c.signal, disabledCheckedTrackColor = c.inkSoft,
                    uncheckedThumbColor = c.surface, uncheckedTrackColor = c.hairline, uncheckedBorderColor = c.hairline,
                ),
            )
        }
    }
}

@Composable
private fun SoundKind(vm: RunnerViewModel, tier: Tier, chosen: SoundMode) {
    val now = effectiveSound(tier, chosen)
    if (now == SoundMode.OFF) return
    val kinds = listOf(SoundMode.NEAR_ULTRASOUND to "Quiet tone", SoundMode.AUDIBLE to "Chirping")
    SegmentedChoice(kinds.map { it.second }, kinds.indexOfFirst { it.first == now }) { vm.chooseSound(kinds[it].first) }
    Hint("Most people cannot hear the quiet tone. Chirping is audible and carries further. Keep the media volume up for both.")
}

/** A way of checking in: its icon on black, what it is, and its switch. */
@Composable
private fun SignalRow(icon: Int, title: String, detail: String, trailing: @Composable () -> Unit) {
    ListRow(title = title, subtitle = detail, leading = { IconBadge(icon, tint = App.colors.page, background = App.colors.ink) }, trailing = trailing)
}

/** One of a few choices side by side; the chosen one is a white tile that slides across. */
@Composable
fun SegmentedChoice(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = App.colors
    val at by animateFloatAsState(
        selected.coerceAtLeast(0).toFloat(),
        if (LocalReducedMotion.current) tween(0) else spring(dampingRatio = 0.75f, stiffness = 500f),
        label = "segment",
    )
    // Nothing chosen (the dial is between them): the tile fades out.
    val there by animateFloatAsState(if (selected < 0) 0f else 1f, tween(180), label = "chosen")
    BoxWithConstraints(Modifier.fillMaxWidth().height(54.dp).clip(ButtonShape).background(c.sunken).padding(4.dp)) {
        val one = maxWidth / options.size
        Box(Modifier.offset { IntOffset((one * at).roundToPx(), 0) }.size(one, 46.dp).clip(RoundedCornerShape(14.dp)).background(c.surface.copy(alpha = there)))
        Row {
            options.forEachIndexed { i, text ->
                Box(
                    Modifier.size(one, 46.dp).clip(RoundedCornerShape(14.dp)).selectable(selected = i == selected, role = Role.RadioButton) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalTextStyle provides if (i == selected) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge) {
                        ButtonLabel(text, Modifier.padding(horizontal = 6.dp))
                    }
                }
            }
        }
    }
}

/** The running session in one black card: the count, and a tap to open the live screen. */
@Composable
fun LiveSummary(label: String, checkedIn: Int?, students: Int?, onOpen: () -> Unit) {
    val c = App.colors
    Surface(onClick = onOpen, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.hero, contentColor = c.onHero) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiveDot()
                Mono("Live · $label", Modifier.weight(1f), color = c.onHero, caps = true)
                Icon(painterResource(R.drawable.ic_arrow_right), "Open the live screen", Modifier.size(22.dp), tint = c.signal)
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(checkedIn?.toString() ?: "–", style = MaterialTheme.typography.displayMedium)
                Text(if (students == null) "checked in" else "of $students checked in", Modifier.padding(bottom = 8.dp), color = c.heroSoft)
            }
            Progress(if (students == null || students == 0) 0f else (checkedIn ?: 0) / students.toFloat(), track = c.heroLine)
        }
    }
}

/** Said to a rep whose running session cannot be heard. */
const val BROADCAST_NEEDS_BLUETOOTH = "Your class cannot check in by Bluetooth while it is off."
