package dev.attendanz.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R
import dev.attendanz.app.ble.BlePermissions
import dev.attendanz.app.checkin.CheckinRecord
import dev.attendanz.app.sound.SoundPermissions
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The check-in stage: one loud moment on a calm page. The big round button sends out rings while
 * the phone listens; classes heard appear below it; and the result takes the radar's place in
 * the same card, which turns the result's colour.
 */
@Composable
fun CheckinSection(vm: CheckinViewModel, home: HomeViewModel, ready: Boolean, onScanQr: () -> Unit) {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.startScan()
    }
    // Microphone and camera are asked for at the moment of use, never at install (ADR 0019).
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.listenForSound() else vm.say("Without the microphone permission only Bluetooth and QR work.")
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onScanQr() else vm.say("Without the camera permission you cannot scan the QR code.")
    }
    val listening = vm.scanning || vm.listeningForSound
    CheckinStage(
        ready = ready,
        scanning = vm.scanning,
        listeningForSound = vm.listeningForSound,
        busy = vm.busy,
        consent = home.consentCurrent,
        result = vm.outcome,
        kind = vm.outcomeKind,
        resultKey = vm.outcomeCount,
        onRadar = {
            if (vm.scanning) {
                vm.stopScan()
            } else {
                val missing = BlePermissions.missing(context, BlePermissions.forScan())
                if (missing.isEmpty()) vm.startScan() else permissions.launch(missing.toTypedArray())
            }
        },
        onListen = {
            if (SoundPermissions.hasMicrophone(context)) vm.listenForSound()
            else microphone.launch(Manifest.permission.RECORD_AUDIO)
        },
        onStopListening = vm::stopListening,
        onScanQr = {
            if (SoundPermissions.hasCamera(context)) onScanQr()
            else camera.launch(Manifest.permission.CAMERA)
        },
        onDone = vm::clearOutcome,
    )
    if (!ready) return
    if (vm.soundNeeded && home.consentCurrent) {
        Notice("A test needs both Bluetooth and sound. Tap Listen for sound too.", NoticeKind.INFO, icon = R.drawable.ic_speaker)
    }
    if (vm.nearby.isNotEmpty()) FoundClasses(vm.nearby, vm.busy) { vm.checkIn(it, home.consentCurrent) }
    if (listening && vm.nearby.isEmpty()) {
        Notice("Nothing heard yet. Stay in the room; the class rep's phone must be taking attendance.", NoticeKind.QUIET)
    }
    if (!home.consentCurrent) Reconsent(home)
    val waiting by vm.waiting.collectAsState()
    if (waiting > 0) {
        Notice(
            if (waiting == 1) "1 check-in is waiting to send." else "$waiting check-ins are waiting to send.",
            NoticeKind.INFO,
            icon = R.drawable.ic_upload,
            action = { QuietButton(onClick = vm::syncNow, color = App.colors.waiting) { ButtonLabel("Send now") } },
        )
    }
    ErrorText(vm.error)
}

/** The stage itself, from plain values (so it can be drawn in tests too). */
@Composable
fun CheckinStage(
    ready: Boolean,
    scanning: Boolean,
    listeningForSound: Boolean,
    busy: Boolean,
    consent: Boolean,
    result: String?,
    kind: OutcomeKind,
    resultKey: Int,
    onRadar: () -> Unit,
    onListen: () -> Unit,
    onStopListening: () -> Unit,
    onScanQr: () -> Unit,
    onDone: () -> Unit,
) {
    val listening = scanning || listeningForSound
    val shown = result?.takeIf { !listening }
    val resultLook = shown?.let { outcomeLook(kind) }
    val stageColor by animateColorAsState(resultLook?.tint ?: App.colors.surface, tween(400), label = "stage")
    val stageEdge by animateColorAsState(resultLook?.color?.copy(alpha = 0.6f) ?: App.colors.hairline, tween(400), label = "edge")
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = stageColor,
        contentColor = App.colors.ink,
        border = BorderStroke(1.dp, stageEdge),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                if (ready) "Check in" else "Set up this phone to check in",
                style = MaterialTheme.typography.titleMedium,
                color = resultLook?.color ?: App.colors.ink,
            )
            AnimatedContent(
                targetState = shown != null,
                transitionSpec = { (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.96f)) togetherWith fadeOut(tween(150)) },
                label = "stage",
            ) { showing ->
                if (showing && shown != null) {
                    CheckinOutcome(kind, shown, resultKey, onDone = onDone)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.fillMaxWidth().height(236.dp), contentAlignment = Alignment.Center) {
                            SignalRings(active = listening, modifier = Modifier.size(236.dp), color = if (ready) App.colors.signal else App.colors.inkSoft)
                            RadarButton(
                                label = if (scanning) "Stop" else "Find my class",
                                active = scanning,
                                enabled = ready && !busy,
                                onClick = onRadar,
                            )
                        }
                        if (ready) {
                            Text(
                                when {
                                    scanning && listeningForSound -> "Listening over Bluetooth and for sound…"
                                    scanning -> "Looking for your class over Bluetooth…"
                                    listeningForSound -> "Listening for the sound code. Nothing is recorded."
                                    else -> "Tap when you are in the lecture room."
                                },
                                Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodyMedium,
                                color = App.colors.inkSoft,
                            )
                            if (consent) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (listeningForSound) {
                                        SecondaryButton(onClick = onStopListening, modifier = Modifier.weight(1f)) { ButtonLabel("Stop sound") }
                                    } else {
                                        SecondaryButton(onClick = onListen, enabled = !busy, modifier = Modifier.weight(1f)) { ButtonLabel("Listen for sound") }
                                    }
                                    SecondaryButton(onClick = onScanQr, enabled = !busy, modifier = Modifier.weight(1f)) { ButtonLabel("Scan QR") }
                                }
                            }
                        }
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
        }
    }
}

/** The big round button at the heart of the stage. */
@Composable
private fun RadarButton(label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(
        when {
            reduced -> 1f
            pressed -> 0.94f
            active -> 0.82f
            else -> 1f
        },
        spring(dampingRatio = 0.55f, stiffness = 300f),
        label = "radar",
    )
    val c = App.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) c.signal else c.sunken,
        contentColor = if (enabled) c.onSignal else c.inkSoft,
        interactionSource = source,
        modifier = Modifier.size(156.dp).scale(scale),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (!active) Icon(painterResource(R.drawable.ic_broadcast), null, Modifier.size(30.dp))
            Text(
                label,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }
    }
}

/** Classes heard nearby, each with what was heard and its Check in button. */
@Composable
fun FoundClasses(nearby: List<Nearby>, busy: Boolean, onCheckIn: (Nearby) -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = App.colors.surface,
        border = BorderStroke(1.dp, App.colors.signal.copy(alpha = 0.7f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GroupLabel("Found classes", Modifier.padding(start = 0.dp))
            nearby.forEachIndexed { i, n ->
                if (i > 0) RowDivider()
                Text(n.label, style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_signal), null, Modifier.size(16.dp), tint = if (n.missingForTest) App.colors.review else App.colors.present)
                    Hint(n.signal)
                }
                if (n.missingForTest) {
                    Notice("This is a test and both Bluetooth and sound are needed. Checking in with less goes to a person to review.", NoticeKind.ERROR)
                    SecondaryButton(onClick = { onCheckIn(n) }, enabled = !busy, danger = true, modifier = Modifier.fillMaxWidth()) {
                        ButtonLabel("Check in anyway")
                    }
                } else {
                    PrimaryButton(onClick = { onCheckIn(n) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        ButtonLabel("Check in")
                    }
                }
            }
        }
    }
}

/** The privacy text changed (microphone, camera, photos): read and agree before using them. */
@Composable
private fun Reconsent(home: HomeViewModel) {
    var checked by remember { mutableStateOf(false) }
    Section("The privacy text has changed") {
        ConsentParagraph(R.drawable.ic_speaker, "Sound and camera", CONSENT_SOUND_QR_TEXT)
        ConsentParagraph(R.drawable.ic_image, "Photos of your face", CONSENT_PHOTO_TEXT)
        Hint("Bluetooth check-ins keep working meanwhile.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { checked = it }, colors = CheckboxDefaults.colors(checkedColor = App.colors.signal))
            Text("I agree to Attendanz using the microphone, camera and photos like this", style = MaterialTheme.typography.bodyMedium)
        }
        PrimaryButton(onClick = home::agreeToConsent, enabled = checked, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Agree") }
        ErrorText(home.consentError)
    }
}

/** One part of a consent text, with an icon and a short title so it can be scanned. */
@Composable
fun ConsentParagraph(icon: Int, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconBadge(icon, size = 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = App.colors.inkSoft)
        }
    }
}

/** The student's own check-ins, newest first; [limit] for the short list on Home. */
@Composable
fun CheckinHistory(vm: CheckinViewModel, limit: Int? = null, onSeeAll: (() -> Unit)? = null) {
    val all by vm.recent.collectAsState()
    val records = limit?.let { all.take(it) } ?: all
    if (limit != null && records.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        GroupLabel("Recent check-ins", Modifier.weight(1f))
        if (onSeeAll != null && all.size > records.size) QuietButton(onClick = onSeeAll) { ButtonLabel("See all") }
    }
    if (records.isEmpty()) {
        EmptyState(R.drawable.ic_clock, "No check-ins yet", "When you check in to a lecture, it shows here.")
        return
    }
    GroupCard {
        records.forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            val status = statusOf(r)
            ListRow(
                title = r.label ?: "Session ${r.shortId}",
                subtitle = when (status) {
                    Status.WAITING -> "${time(r.createdAtMillis)}\nWaiting to send (must reach the server within 24 h of the class)"
                    Status.REFUSED -> "${time(r.createdAtMillis)}\n${statusWords(r)}"
                    else -> time(r.createdAtMillis)
                },
                leading = { Box(Modifier.size(10.dp).clip(CircleShape).background(look(status).color)) },
                trailing = { StatusPill(pillWords(status), status) },
            )
        }
    }
}

private fun statusOf(r: CheckinRecord): Status = when {
    r.waiting -> Status.WAITING
    r.status == "accepted" -> Status.PRESENT
    r.status == "pending_review" -> Status.REVIEW
    else -> Status.REFUSED
}

private fun pillWords(s: Status): String = when (s) {
    Status.PRESENT -> "checked in"
    Status.REVIEW -> "to review"
    Status.WAITING -> "waiting"
    else -> "refused"
}

private val dayTime = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.UK)

private fun time(millis: Long): String {
    val t = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    return if (t.toLocalDate() == LocalDate.now()) "Today, ${t.toLocalTime().toString().take(5)}" else dayTime.format(t)
}

private fun statusWords(r: CheckinRecord): String = when {
    r.waiting -> "waiting to send (must reach the server within 24 h of the class)"
    r.status == "accepted" -> "checked in"
    r.status == "pending_review" -> "recorded, to be reviewed"
    r.reason == "replayed_nonce" -> "Received earlier; the reply was lost."
    r.reason == "outdated_format" -> "Not sent: saved by an older version of the app."
    r.reason == "photo_lost" -> "Not sent: the saved photo could not be read."
    else -> "Not recorded" + (r.reason?.let { " ($it)." } ?: ".")
}
