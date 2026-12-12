package dev.attendanz.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.attendanz.app.R
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.net.ArrivalDto
import dev.attendanz.app.sound.SoundMode
import kotlinx.coroutines.delay

/** White clock and battery icons while a dark page is open, then back to what they were. */
@Composable
fun LightStatusIcons() {
    val view = LocalView.current
    val window = LocalContext.current.activity()?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, view)
        val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = false
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
}

/** The rep's live screen: who is in, as it happens. */
@Composable
fun LiveScreen(vm: RunnerViewModel, onShowQr: () -> Unit, onReview: () -> Unit, onRegister: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val status by vm.broadcast.collectAsState()
    val s = status as? BroadcastStatus.Live
    if (s == null) {
        val closed = status as? BroadcastStatus.Stopped
        if (closed != null) return ClosedPage(closed.label, closed.reason, vm.lastCount, onRegister) {
            vm.dismissStopped()
            onBack()
        }
        Page("Session", onBack) {
            SessionStatus(vm, onOpen = {})
            if (status is BroadcastStatus.Idle) {
                EmptyState(R.drawable.ic_broadcast, "No session is running", "Start one from Today.", action = {
                    SecondaryButton(onClick = onBack) { ButtonLabel("Back to Today") }
                })
            }
        }
        return
    }
    // Whoever came in while this screen was closed is already in the count.
    LaunchedEffect(Unit) { vm.landing.clear() }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(vm.landing.size, reduced) {
        if (reduced) vm.landing.clear()
        while (vm.landing.size > MOST_WAITING) vm.landing.removeAt(vm.landing.lastIndex)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    var showMissing by remember { mutableStateOf(false) }
    var showSound by remember { mutableStateOf(false) }
    val info = vm.running.firstOrNull { it.sessionId == s.sessionId }
    val closesIn = (s.closesAtMillis - vm.serverNowFrom(now)).coerceAtLeast(0)
    // Found running after a restart: the most it can have been given is from its start.
    val whole = vm.openForMillis ?: info?.let { s.closesAtMillis - epochMillis(it.startedAt) } ?: closesIn
    val secondsLeft = ((s.nextChangeAtMillis - vm.serverNowFrom(now)) / 1000).coerceAtLeast(0)
    LightStatusIcons()
    DarkScope {
        LiveView(
            course = info?.courseCode?.uppercase() ?: s.label,
            tier = s.tier.label,
            checkedIn = vm.checkedIn,
            students = vm.students,
            toReview = vm.toReview,
            flights = vm.landing.map { Flight(it.checkinId, firstName(it.name), it.state == "to_review") },
            latest = vm.latest,
            codeLine = "code ${s.shortId} · new in $secondsLeft s",
            soundLine = when (s.sound) {
                SoundMode.OFF -> "off"
                SoundMode.NEAR_ULTRASOUND -> "quiet tone"
                SoundMode.AUDIBLE -> "chirping"
            },
            closesIn = closesIn,
            left = if (whole <= 0) 0f else closesIn / whole.toFloat(),
            problem = s.problem,
            warning = s.soundProblem ?: s.volumeWarning,
            busy = vm.busy,
            onLanded = { f -> vm.landing.removeAll { it.checkinId == f.id } },
            onBack = onBack,
            onSound = { showSound = true },
            onMissing = { showMissing = true },
            onShowQr = onShowQr,
            onReview = onReview,
            onMore = { vm.extend(s.sessionId, 5) },
            onEnd = { vm.end(context, s.sessionId) },
        )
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
    if (showSound) {
        AppSheet(onDismiss = { showSound = false }) {
            Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Session settings", style = PageTitle)
                val chosen by vm.soundMode.collectAsState()
                SoundChoice(vm, s.tier, chosen)
                SecondaryButton(onClick = { showSound = false; vm.stopHere(context) }, modifier = Modifier.fillMaxWidth(), danger = true) {
                    ButtonLabel("Stop broadcasting here")
                }
                Hint("The session stays open; carry on from another phone, or come back to it here.")
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

/** The live screen from plain values (so it can be drawn in tests too). */
@Composable
fun LiveView(
    course: String,
    tier: String,
    checkedIn: Int?,
    students: Int?,
    toReview: Int,
    flights: List<Flight>,
    latest: List<ArrivalDto>,
    codeLine: String,
    soundLine: String,
    closesIn: Long,
    left: Float,
    problem: String?,
    warning: String?,
    busy: Boolean,
    onLanded: (Flight) -> Unit,
    onBack: () -> Unit,
    onSound: () -> Unit,
    onMissing: () -> Unit,
    onShowQr: () -> Unit,
    onReview: () -> Unit,
    onMore: () -> Unit,
    onEnd: () -> Unit,
    /** What is drawn over the radar; tests put circles frozen in mid-flight here. */
    overlay: @Composable (centre: Offset, radius: Float, target: Offset) -> Unit = { centre, radius, target ->
        ArrivalFlights(flights, centre, radius, target, onLanded)
    },
) {
    val c = App.colors
    // Between the seconds it glides; "+5 min" makes it sweep back up.
    val ring by animateFloatAsState(left, tween(if (LocalReducedMotion.current) 0 else 900, easing = LinearEasing), label = "left")
    // The number waits for the circles: it counts up as each one lands.
    val shown = checkedIn?.let { (it - flights.size).coerceAtLeast(0) }
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var centre by remember { mutableStateOf(Offset.Unspecified) }
    var radius by remember { mutableFloatStateOf(0f) }
    var target by remember { mutableStateOf(Offset.Unspecified) }
    fun middleOf(it: LayoutCoordinates): Offset =
        root?.takeIf { r -> r.isAttached }?.localPositionOf(it, Offset(it.size.width / 2f, it.size.height / 2f)) ?: Offset.Unspecified

    Box(Modifier.fillMaxSize().background(c.page).onGloballyPositioned { root = it }) {
        Column(Modifier.fillMaxSize().topClearance().navigationBarsPadding()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassIconButton(R.drawable.ic_back, "Back", onBack)
                    LiveDot(on = problem == null)
                    Mono("Live · $course", Modifier.weight(1f), color = c.ink, size = 14.sp, caps = true)
                    Countdown(closesIn)
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LandingCount(shown, Modifier.onGloballyPositioned { target = middleOf(it) })
                    Text(
                        if (students == null) "checked in" else "of $students\nchecked in",
                        Modifier.padding(bottom = 10.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = c.inkSoft,
                    )
                }
                Progress(if (students == null || students == 0) 0f else (shown ?: 0) / students.toFloat())
                Radar(
                    sweeping = problem == null,
                    icon = R.drawable.ic_broadcast,
                    left = { ring },
                    modifier = Modifier.align(Alignment.CenterHorizontally).size(268.dp).onGloballyPositioned {
                        centre = middleOf(it)
                        radius = it.size.width / 2f
                    },
                )
                Mono("$tier · $codeLine", Modifier.align(Alignment.CenterHorizontally))
                problem?.let { Notice(it, NoticeKind.ERROR, icon = R.drawable.ic_bluetooth) }
                warning?.let { Notice(it, NoticeKind.WARNING, icon = R.drawable.ic_speaker) }
                if (toReview > 0) {
                    Notice(
                        if (toReview == 1) "1 check-in to look at" else "$toReview check-ins to look at",
                        NoticeKind.WARNING,
                        icon = R.drawable.ic_eye,
                        action = { QuietButton(onClick = onReview, color = c.review) { ButtonLabel("Review") } },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SignalTile(R.drawable.ic_bluetooth, "Bluetooth", if (problem == null) "broadcasting" else "paused", Modifier.weight(1f), null)
                    SignalTile(R.drawable.ic_wave, "Sound", soundLine, Modifier.weight(1f), onSound)
                }
                if (latest.isNotEmpty()) {
                    GroupLabel("Just arrived")
                    Column {
                        // Someone still in the air is not in the list yet.
                        val flying = flights.mapTo(HashSet()) { it.id }
                        latest.filter { it.checkinId !in flying }.take(6).forEachIndexed { i, a ->
                            if (i > 0) RowDivider()
                            ArrivedRow(a)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(onClick = onMissing, modifier = Modifier.weight(1f)) { ButtonLabel("Who's missing") }
                    SecondaryButton(onClick = onShowQr, icon = R.drawable.ic_qr, modifier = Modifier.weight(1f)) { ButtonLabel("Show QR") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(onClick = onMore, enabled = !busy, modifier = Modifier.weight(1f)) { ButtonLabel("+5 min") }
                    PrimaryButton(onClick = onEnd, enabled = !busy, modifier = Modifier.weight(1.5f)) { ButtonLabel("End session") }
                }
            }
        }
        overlay(centre, radius, target)
    }
}

/** The big number. Each landing gives it a push, and it springs back. */
@Composable
private fun LandingCount(count: Int?, modifier: Modifier) {
    val reduced = LocalReducedMotion.current
    val bump = remember { Animatable(1f) }
    var before by remember { mutableStateOf(count) }
    LaunchedEffect(count) {
        val rose = count != null && before != null && count > before!!
        before = count
        if (rose && !reduced) {
            bump.snapTo(1.16f)
            bump.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 380f))
        }
    }
    val c = App.colors
    Text(
        count?.toString() ?: "–",
        modifier.graphicsLayer {
            scaleX = bump.value
            scaleY = bump.value
            transformOrigin = TransformOrigin(0.3f, 0.7f)
        },
        style = MaterialTheme.typography.displayLarge,
        color = if (bump.value > 1.04f) c.signal else c.ink,
    )
}

/** "04:12 left", turning orange and beating in the last half minute. */
@Composable
private fun Countdown(millis: Long) {
    val c = App.colors
    val soon = millis in 1..30_000
    val beat = remember { Animatable(1f) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(millis / 1000) {
        if (soon && !reduced) {
            beat.snapTo(1.14f)
            beat.animateTo(1f, tween(450))
        }
    }
    Mono(
        "${clockLeft(millis)} left",
        Modifier.graphicsLayer {
            scaleX = beat.value
            scaleY = beat.value
            transformOrigin = TransformOrigin(1f, 0.5f)
        },
        color = if (soon) c.signalText else c.ink,
        size = 15.sp,
    )
}

/** Attendance has closed: how many came, and the way to the register. */
@Composable
fun ClosedPage(label: String, reason: String, count: Pair<Int, Int>?, onRegister: () -> Unit, onDone: () -> Unit) {
    Page("", onDone, trailing = { Mono("$label · closed", caps = true) }) {
        Text(if (reason.startsWith("Time is up")) "Time is up." else "Broadcast stopped.", style = PageTitle)
        if (!reason.startsWith("Time is up")) Notice(reason, NoticeKind.WARNING)
        if (count != null) {
            val c = App.colors
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.hero, contentColor = c.onHero) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Mono("Checked in", color = c.heroSoft, caps = true)
                    Text("${count.first}", style = MaterialTheme.typography.displayLarge)
                    if (count.second > 0) {
                        Progress(count.first / count.second.toFloat(), track = c.heroLine)
                        Text("of ${count.second} students", color = c.heroSoft)
                    }
                }
            }
        }
        PrimaryButton(onClick = onRegister, modifier = Modifier.fillMaxWidth()) { ButtonLabel("See the register") }
        SecondaryButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Done") }
    }
}

/** A thin bar that fills with [part], 0 to 1. */
@Composable
fun Progress(part: Float, modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = App.colors.signal, track: androidx.compose.ui.graphics.Color = App.colors.sunken) {
    val p by animateFloatAsState(part.coerceIn(0f, 1f), tween(500), label = "progress")
    Box(modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
        Box(Modifier.fillMaxWidth(p).fillMaxHeight().background(color))
    }
}

/** The orange dot that says something is live, with its soft edge. */
@Composable
fun LiveDot(on: Boolean = true) {
    val c = App.colors
    val color = if (on) c.signal else c.inkSoft
    Box(Modifier.size(20.dp).clip(CircleShape).background(color.copy(alpha = 0.28f)), contentAlignment = Alignment.Center) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
    }
}

@Composable
private fun SignalTile(icon: Int, title: String, detail: String, modifier: Modifier, onClick: (() -> Unit)?) {
    val c = App.colors
    val inside = @Composable {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.signal)
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Mono(detail)
            }
        }
    }
    val shape = MaterialTheme.shapes.medium
    val edge = BorderStroke(1.dp, c.hairline)
    if (onClick == null) {
        Surface(modifier, shape = shape, color = c.page, border = edge) { inside() }
    } else {
        Surface(onClick, modifier, shape = shape, color = c.page, border = edge) { inside() }
    }
}

@Composable
private fun ArrivedRow(a: ArrivalDto) {
    val c = App.colors
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(c.sunken), contentAlignment = Alignment.Center) { Mono(initials(a.name), color = c.ink) }
        Column(Modifier.weight(1f)) {
            Text(a.name ?: "No name yet", style = MaterialTheme.typography.titleSmall)
            a.matricNo?.let { Mono(it) }
        }
        if (a.state == "to_review") StatusPill("To review", Status.REVIEW) else Mono(clockTime(a.receivedAt))
    }
}

/** "Ada Obi" is "AO"; one name gives one letter. */
fun initials(name: String?): String =
    name?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.take(2)?.joinToString("") { it.take(1).uppercase() }?.ifEmpty { null } ?: "?"
