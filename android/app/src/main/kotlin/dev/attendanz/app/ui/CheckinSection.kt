package dev.attendanz.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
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
fun CheckinSection(vm: CheckinViewModel, ready: Boolean) {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.startScan()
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
        vm.nearby.forEach { n ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(n.label, style = MaterialTheme.typography.titleSmall)
                    Text(n.signal, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { vm.checkIn(n) }, enabled = !vm.busy) { Text("Check in") }
            }
        }
        if (vm.scanning && vm.nearby.isEmpty()) {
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
    else -> "not recorded" + (r.reason?.let { " ($it)" } ?: "")
}
