package dev.attendanz.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.attendanz.app.sound.SoundPermissions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
    Section("Check in") {
        if (!ready) {
            Text("Set up this phone first (above).")
            return@Section
        }
        if (!vm.scanning) {
            Button(onClick = {
                val missing = BlePermissions.missing(context, BlePermissions.forScan())
                if (missing.isEmpty()) vm.startScan() else permissions.launch(missing.toTypedArray())
            }, enabled = !vm.busy) { Text("Find my class") }
        } else {
            Text("Looking for your class over Bluetooth…")
            LinearProgressIndicator()
            OutlinedButton(onClick = vm::stopScan) { Text("Stop") }
        }
        if (home.consentCurrent) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.listeningForSound) {
                    OutlinedButton(onClick = vm::stopListening) { Text("Stop listening") }
                } else {
                    OutlinedButton(onClick = {
                        if (SoundPermissions.hasMicrophone(context)) vm.listenForSound()
                        else microphone.launch(Manifest.permission.RECORD_AUDIO)
                    }, enabled = !vm.busy) { Text("Listen for sound") }
                }
                OutlinedButton(onClick = {
                    if (SoundPermissions.hasCamera(context)) onScanQr()
                    else camera.launch(Manifest.permission.CAMERA)
                }, enabled = !vm.busy) { Text("Scan QR code") }
            }
            if (vm.listeningForSound) {
                Text("Listening for the lecturer's sound code (nothing is recorded)…", style = MaterialTheme.typography.bodySmall)
            }
            if (vm.soundNeeded) {
                Text("A test session needs both Bluetooth and sound. Tap Listen for sound.", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Reconsent(home)
        }
        vm.nearby.forEach { n ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(n.label, style = MaterialTheme.typography.titleSmall)
                    Text(n.signal, style = MaterialTheme.typography.bodySmall)
                    if (n.missingForTest) {
                        Text(
                            "A test needs Bluetooth and sound both heard. Checking in with less goes to a person to review.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Button(onClick = { vm.checkIn(n, home.consentCurrent) }, enabled = !vm.busy) {
                    Text(if (n.missingForTest) "Check in anyway" else "Check in")
                }
            }
        }
        if ((vm.scanning || vm.listeningForSound) && vm.nearby.isEmpty()) {
            Text("Nothing heard yet. Stay in the room; the lecturer's phone must be broadcasting.", style = MaterialTheme.typography.bodySmall)
        }
        val waiting by vm.waiting.collectAsState()
        if (waiting > 0) {
            Text(
                "$waiting check-in(s) waiting to send. They go automatically when you are online; " +
                    "they must reach the server within 24 hours of the class.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = vm::syncNow) { Text("Send now") }
        }
        if (vm.busy) CircularProgressIndicator()
        vm.outcome?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        ErrorText(vm.error)
    }
    History(vm)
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
    Button(onClick = home::agreeToConsent, enabled = checked) { Text("Agree") }
    ErrorText(home.consentError)
}

@Composable
private fun History(vm: CheckinViewModel) {
    val records by vm.recent.collectAsState()
    if (records.isEmpty()) return
    Section("Your recent check-ins") {
        records.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider()
            Column {
                Text(r.label ?: "Session ${r.shortId}", style = MaterialTheme.typography.titleSmall)
                Text("${time(r.createdAtMillis)} · ${statusWords(r)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val timeFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())

private fun time(millis: Long): String = timeFormat.format(Instant.ofEpochMilli(millis))

private fun statusWords(r: CheckinRecord): String = when {
    r.waiting -> "waiting to send (must reach the server within 24 h of the class)"
    r.status == "accepted" -> "checked in"
    r.status == "pending_review" -> "recorded, to be reviewed"
    r.reason == "replayed_nonce" -> "received earlier; the reply was lost"
    r.reason == "outdated_format" -> "not sent: saved by an older version of the app"
    r.reason == "photo_lost" -> "not sent: the saved photo could not be read"
    else -> "not recorded" + (r.reason?.let { " ($it)" } ?: "")
}
