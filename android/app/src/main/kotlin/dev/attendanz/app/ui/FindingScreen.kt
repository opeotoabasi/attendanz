package dev.attendanz.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableIntStateOf
import dev.attendanz.app.R
import dev.attendanz.app.ble.BlePermissions
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.security.KeyMode
import dev.attendanz.app.sound.SoundPermissions
import dev.attendanz.core.Signal
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** How to look for the class. [NONE]: something was already heard (a QR code), so do not start again. */
enum class FindMode { AUTO, BLUETOOTH, SOUND, NONE }

/**
 * Finding the class, then the result, on one page. [mode] starts the search once; the caller
 * sets it to [FindMode.NONE] on [onBegan], so coming back from the selfie does not restart it.
 */
@Composable
fun FindingScreen(vm: CheckinViewModel, home: HomeViewModel, mode: FindMode, onBegan: () -> Unit, onScanQr: () -> Unit, onBack: () -> Unit) {
    val result = vm.outcome
    if (result != null && !vm.busy) {
        ResultScreen(vm.outcomeKind, result, vm.receipt, home.me.matricNo, home.name, vm.outcomeCount, onDone = onBack)
        return
    }
    val context = LocalContext.current
    fun look(bluetooth: Boolean, sound: Boolean) {
        // Sound first: starting the scan then has the last word on what went wrong.
        if (sound && home.consentCurrent && SoundPermissions.hasMicrophone(context)) vm.listenForSound()
        if (bluetooth) vm.startScan()
    }
    // Asked for at the moment of use, never at install (ADR 0019).
    val both = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { look(bluetooth = true, sound = true) }
    val bluetoothOnly = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { look(bluetooth = true, sound = false) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) look(bluetooth = false, sound = true) else vm.say("Without the microphone permission only Bluetooth and QR work.")
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onScanQr() else vm.say("Without the camera permission you cannot scan the QR code.")
    }
    var tries by remember { mutableIntStateOf(0) }
    fun begin(how: FindMode) {
        tries++
        val wantsMicrophone = home.consentCurrent && !SoundPermissions.hasMicrophone(context)
        val radio = BlePermissions.missing(context, BlePermissions.forScan())
        when (how) {
            FindMode.AUTO -> (radio + if (wantsMicrophone) listOf(Manifest.permission.RECORD_AUDIO) else emptyList()).let {
                if (it.isEmpty()) look(bluetooth = true, sound = true) else both.launch(it.toTypedArray())
            }
            FindMode.BLUETOOTH -> if (radio.isEmpty()) look(bluetooth = true, sound = false) else bluetoothOnly.launch(radio.toTypedArray())
            FindMode.SOUND -> when {
                !home.consentCurrent -> Unit
                wantsMicrophone -> microphone.launch(Manifest.permission.RECORD_AUDIO)
                else -> look(bluetooth = false, sound = true)
            }
            FindMode.NONE -> Unit
        }
    }
    LaunchedEffect(Unit) {
        if (mode != FindMode.NONE) {
            begin(mode)
            onBegan()
        }
    }
    // Sound and QR still work, so "Not now" leaves the search running.
    BluetoothGate("So your phone can hear the class. You can also use sound or QR.", again = tries) { begin(FindMode.AUTO) }
    Page("", onBack, trailing = { Mono(if (vm.scanning && vm.listeningForSound) "Bluetooth + sound" else if (vm.listeningForSound) "Sound" else "Bluetooth", caps = true) }) {
        FindingView(
            scanning = vm.scanning,
            listening = vm.listeningForSound,
            nearby = vm.nearby,
            busy = vm.busy,
            fingerprint = (home.device as? DeviceState.Bound)?.mode == KeyMode.BIOMETRIC,
            soundAllowed = home.consentCurrent,
            soundNeeded = vm.soundNeeded,
            error = vm.error,
            onCheckIn = { vm.checkIn(it, home.consentCurrent) },
            onAgain = { begin(FindMode.AUTO) },
            onSound = { begin(FindMode.SOUND) },
            onQr = { if (SoundPermissions.hasCamera(context)) onScanQr() else camera.launch(Manifest.permission.CAMERA) },
        )
        if (!home.consentCurrent) Reconsent(home)
    }
}

/** The search from plain values (so it can be drawn in tests too). */
@Composable
fun FindingView(
    scanning: Boolean,
    listening: Boolean,
    nearby: List<Nearby>,
    busy: Boolean,
    fingerprint: Boolean,
    soundAllowed: Boolean,
    soundNeeded: Boolean,
    error: String?,
    onCheckIn: (Nearby) -> Unit,
    onAgain: () -> Unit,
    onSound: () -> Unit,
    onQr: () -> Unit,
) {
    val looking = scanning || listening
    Text(
        when {
            nearby.isNotEmpty() -> "Found your class."
            looking -> "Finding your class…"
            else -> "Nothing heard yet."
        },
        style = PageTitle,
    )
    Text(
        when {
            nearby.isNotEmpty() -> "Check the course, then confirm it is you."
            looking -> "Stay in the room and keep the app open."
            else -> "Your class rep's phone must be taking attendance. Move closer and try again."
        },
        style = MaterialTheme.typography.bodyLarge,
        color = App.colors.inkSoft,
    )
    Box(Modifier.fillMaxWidth().padding(top = if (nearby.isEmpty()) 8.dp else 22.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        val size by animateDpAsState(if (nearby.isEmpty()) 280.dp else 220.dp, tween(if (LocalReducedMotion.current) 0 else 350), label = "radarSize")
        Radar(sweeping = looking, icon = if (listening && !scanning) R.drawable.ic_wave else R.drawable.ic_bluetooth, modifier = Modifier.size(size)) {
            nearby.take(3).forEach { n ->
                // A stronger signal is drawn nearer. It is a feel for it, not a measured distance.
                val reach = when {
                    n.signal.startsWith("strong") -> 0.58f
                    n.signal.startsWith("weak") -> 0.84f
                    else -> 0.72f
                }
                androidx.compose.runtime.key(n.shortId) { RadarFind(shortCode(n.label), RadarSpot(spotFor(n.shortId.hex).angle.upper(), reach), size / 2) }
            }
        }
    }
    GroupCard {
        val ble = nearby.firstOrNull { Signal.BLE in it.heard }
        val tone = nearby.any { Signal.AUDIO in it.heard }
        FindRow(
            R.drawable.ic_bluetooth, "Bluetooth", done = ble != null, working = scanning,
            text = when {
                ble != null -> "Rep's phone found · ${ble.signal.substringBefore(" · ")}"
                scanning -> "Looking for the rep's phone…"
                else -> "Not heard"
            },
        ) {}
        RowDivider()
        FindRow(
            R.drawable.ic_wave, "Sound", done = tone, working = listening,
            text = when {
                tone -> "Heard the room's tone"
                listening -> "Listening. Nothing is recorded."
                !soundAllowed -> "Needs your agreement below"
                else -> "Not listening"
            },
        ) {
            if (listening && !tone) SoundBars() else if (!listening && !tone && soundAllowed) QuietButton(onClick = onSound) { ButtonLabel("Listen") }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
    ErrorText(error)
    if (soundNeeded && nearby.none { Signal.AUDIO in it.heard }) Notice("This is a test: it needs both Bluetooth and sound.", NoticeKind.INFO, icon = R.drawable.ic_wave)
    nearby.forEach { FoundCard(it, busy, fingerprint && !it.isOpen, onCheckIn) }
    if (nearby.isEmpty() && !looking) {
        PrimaryButton(onClick = onAgain, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Look again") }
    }
    QuietButton(onClick = onQr, modifier = Modifier.fillMaxWidth()) {
        ButtonLabel(if (nearby.isEmpty()) "Scan the QR code instead" else "Wrong class? Scan the QR instead")
    }
}

/** Keeps a found class in the top half of the radar, where its label has room. */
private fun Float.upper(): Float = 205f + (this % 130f)

/** "EEE101 · Circuits" is "EEE101"; a class with no known name keeps its session code. */
private fun shortCode(label: String): String = if (" · " in label) label.substringBefore(" · ") else label.substringAfter("(").substringBefore(")").ifEmpty { label }

@Composable
private fun FindRow(icon: Int, title: String, done: Boolean, working: Boolean, text: String, trailing: @Composable () -> Unit) {
    val c = App.colors
    ListRow(
        title = title,
        subtitle = text,
        leading = {
            val tint = if (done) c.presentTint else if (working) c.signalTint else c.sunken
            Box(Modifier.size(42.dp).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) {
                Icon(painterResource(if (done) R.drawable.ic_check else icon), null, Modifier.size(20.dp), tint = if (done) c.present else if (working) c.signalText else c.inkSoft)
            }
        },
        trailing = trailing,
    )
}

/** Six bars moving like sound while the phone listens. Still when animations are off. */
@Composable
private fun SoundBars() {
    val c = App.colors
    val phase by if (LocalReducedMotion.current) {
        remember { mutableFloatStateOf(0.2f) }
    } else {
        rememberInfiniteTransition(label = "bars").animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "bars")
    }
    Box(
        Modifier.width(44.dp).height(28.dp).drawBehind {
            val w = size.width / 11
            for (i in 0 until 6) {
                val h = size.height * (0.35f + 0.65f * kotlin.math.abs(sin((phase * 2 + i * 0.37f) * PI.toFloat())))
                drawRoundRect(c.signal, Offset(i * 2 * w, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
            }
        },
    )
}

/** The class that was heard, on black, with the one button that matters. */
@Composable
private fun FoundCard(n: Nearby, busy: Boolean, fingerprint: Boolean, onCheckIn: (Nearby) -> Unit) {
    val c = App.colors
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.hero, contentColor = c.onHero) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Mono("Found nearby", color = c.heroSoft, caps = true)
            Text(n.label.substringBefore(" · "), style = MaterialTheme.typography.titleLarge)
            Text(n.label.substringAfter(" · ", n.signal), style = MaterialTheme.typography.bodyLarge, color = c.heroSoft)
            if (n.missingForTest) {
                Text("A test needs Bluetooth and sound together. With less, a person reviews it.", style = MaterialTheme.typography.bodyMedium, color = c.signal)
            }
            PrimaryButton(
                onClick = { onCheckIn(n) },
                enabled = !busy,
                icon = if (fingerprint) R.drawable.ic_fingerprint else R.drawable.ic_check,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                ButtonLabel(if (n.missingForTest) "Check in anyway" else if (fingerprint) "Confirm with fingerprint" else "Check in")
            }
        }
    }
}

/** How long a saved check-in has to reach the server: 24 hours from checking in (ADR 0008). */
private const val SEND_WITHIN_MILLIS = 24L * 60 * 60 * 1000

/** Check-ins kept on this phone until it is online, with the time left to send them. */
@Composable
fun WaitingScreen(vm: CheckinViewModel, onBack: () -> Unit) {
    val all by vm.recent.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            now = System.currentTimeMillis()
        }
    }
    val waiting = all.filter { it.waiting }
    Page("", onBack, trailing = { Mono(if (waiting.isEmpty()) "All sent" else "Waiting to send", caps = true, color = App.colors.signalText) }) {
        if (waiting.isEmpty()) {
            EmptyState(R.drawable.ic_check, "Everything is sent", "Nothing is waiting on this phone.")
            return@Page
        }
        val deadline = waiting.minOf { it.createdAtMillis } + SEND_WITHIN_MILLIS
        Text("Saved on your phone.", style = PageTitle)
        Text("Your check-in is signed and safe here. It sends by itself as soon as you are back online.", style = MaterialTheme.typography.bodyLarge, color = App.colors.inkSoft)
        TimeLeftCard(deadline - now, dateTimeLabel(java.time.Instant.ofEpochMilli(deadline).toString()))
        CheckinHistory(vm, limit = 5)
        PrimaryButton(onClick = vm::syncNow, tone = Tone.INK, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Try sending now") }
    }
}

@Composable
fun TimeLeftCard(leftMillis: Long, until: String) {
    val c = App.colors
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.hero, contentColor = c.onHero) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Mono("Time left to send", color = c.heroSoft, caps = true)
            Text(timeLeft(leftMillis), style = MaterialTheme.typography.displaySmall)
            Progress(leftMillis / SEND_WITHIN_MILLIS.toFloat(), track = c.heroLine)
            Text("Get online before $until, or it may not count.", style = MaterialTheme.typography.bodyMedium, color = c.heroSoft)
        }
    }
}
