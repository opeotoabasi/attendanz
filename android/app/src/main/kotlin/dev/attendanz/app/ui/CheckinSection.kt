package dev.attendanz.app.ui

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.attendanz.app.sound.SoundPermissions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.attendanz.app.ble.BlePermissions
import dev.attendanz.app.checkin.CheckinRecord
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Check in", style = MaterialTheme.typography.titleMedium)
        if (!ready) {
            Hint("Set up this phone first (above).")
            return@Column
        }
        // The radar: one big button that sends out rings while the phone listens.
        Box(Modifier.fillMaxWidth().height(232.dp), contentAlignment = Alignment.Center) {
            SignalRings(active = listening, modifier = Modifier.matchParentSize())
            RadarButton(
                label = if (vm.scanning) "Stop" else "Find my class",
                active = vm.scanning,
                enabled = !vm.busy,
                onClick = {
                    if (vm.scanning) {
                        vm.stopScan()
                    } else {
                        val missing = BlePermissions.missing(context, BlePermissions.forScan())
                        if (missing.isEmpty()) vm.startScan() else permissions.launch(missing.toTypedArray())
                    }
                },
            )
        }
        Text(
            when {
                vm.scanning && vm.listeningForSound -> "Listening over Bluetooth and for sound…"
                vm.scanning -> "Looking for your class over Bluetooth…"
                vm.listeningForSound -> "Listening for the sound code. Nothing is recorded."
                else -> "Tap when you are in the lecture room."
            },
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (home.consentCurrent) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.listeningForSound) {
                    SecondaryButton(onClick = vm::stopListening, modifier = Modifier.weight(1f)) { Text("Stop sound") }
                } else {
                    SecondaryButton(onClick = {
                        if (SoundPermissions.hasMicrophone(context)) vm.listenForSound()
                        else microphone.launch(Manifest.permission.RECORD_AUDIO)
                    }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("Listen for sound") }
                }
                SecondaryButton(onClick = {
                    if (SoundPermissions.hasCamera(context)) onScanQr()
                    else camera.launch(Manifest.permission.CAMERA)
                }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("Scan QR") }
            }
            if (vm.soundNeeded) Hint("A test needs both Bluetooth and sound. Tap Listen for sound too.")
        } else {
            Reconsent(home)
        }
        vm.nearby.forEach { n -> NearbyRow(n, enabled = !vm.busy) { vm.checkIn(n, home.consentCurrent) } }
        if (listening && vm.nearby.isEmpty()) {
            Hint("Nothing heard yet. Stay in the room; the class rep's phone must be taking attendance.")
        }
        val waiting by vm.waiting.collectAsState()
        if (waiting > 0) {
            Hint(
                "$waiting check-in(s) waiting to send. They go by themselves when you are online, " +
                    "and must reach the server within 24 hours of the class.",
            )
            SecondaryButton(onClick = vm::syncNow) { Text("Send now") }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        vm.outcome?.let { CheckinOutcome(vm.outcomeKind, it, vm.outcomeCount) }
        ErrorText(vm.error)
      }
    }
}

/** The big round button at the heart of the check-in card. */
@Composable
private fun RadarButton(label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(
        when {
            reduced -> 1f
            pressed -> 0.92f
            active -> 0.88f
            else -> 1f
        },
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "radar",
    )
    val color by animateColorAsState(
        if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary,
        label = "radarColor",
    )
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = color,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary,
        shadowElevation = if (active) 0.dp else 6.dp,
        interactionSource = source,
        modifier = Modifier.size(136.dp).scale(scale),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(12.dp))
        }
    }
}

/** A class heard nearby, with what was heard and the button to check in. */
@Composable
private fun NearbyRow(n: Nearby, enabled: Boolean, onCheckIn: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(n.label, style = MaterialTheme.typography.titleSmall)
            Hint(n.signal)
            if (n.missingForTest) {
                Text(
                    "A test needs Bluetooth and sound both heard. Checking in with less goes to a person to review.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            PrimaryButton(onClick = onCheckIn, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(if (n.missingForTest) "Check in anyway" else "Check in")
            }
        }
    }
}

/** The consent text changed (microphone, camera, photos): read and agree before using them. */
@Composable
private fun Reconsent(home: HomeViewModel) {
    var checked by remember { mutableStateOf(false) }
    Text("The consent text changed", style = MaterialTheme.typography.titleSmall)
    Text(CONSENT_SOUND_QR_TEXT + "\n\n" + CONSENT_PHOTO_TEXT, style = MaterialTheme.typography.bodySmall)
    Text("Bluetooth check-ins keep working meanwhile.", style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = { checked = it })
        Text("I agree to Attendanz using the microphone, camera and photos like this")
    }
    PrimaryButton(onClick = home::agreeToConsent, enabled = checked) { Text("Agree") }
    ErrorText(home.consentError)
}

@Composable
fun CheckinHistory(vm: CheckinViewModel) {
    val records by vm.recent.collectAsState()
    Section("Your recent check-ins") {
        if (records.isEmpty()) Hint("Nothing yet. Each check-in appears here, with whether it was accepted.")
        records.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor(r)))
                Column(Modifier.weight(1f)) {
                    Text(r.label ?: "Session ${r.shortId}", style = MaterialTheme.typography.titleSmall)
                    Hint("${time(r.createdAtMillis)}: ${statusWords(r)}")
                }
            }
        }
    }
}

private val timeFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())

private fun time(millis: Long): String = timeFormat.format(Instant.ofEpochMilli(millis))

@Composable
private fun dotColor(r: CheckinRecord) = when {
    r.waiting -> MaterialTheme.colorScheme.primary
    r.status == "accepted" -> Leaf
    r.status == "pending_review" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}

private fun statusWords(r: CheckinRecord): String = when {
    r.waiting -> "waiting to send (must reach the server within 24 h of the class)"
    r.status == "accepted" -> "checked in"
    r.status == "pending_review" -> "recorded, to be reviewed"
    r.reason == "replayed_nonce" -> "received earlier; the reply was lost"
    r.reason == "outdated_format" -> "not sent: saved by an older version of the app"
    r.reason == "photo_lost" -> "not sent: the saved photo could not be read"
    else -> "not recorded" + (r.reason?.let { " ($it)" } ?: "")
}
