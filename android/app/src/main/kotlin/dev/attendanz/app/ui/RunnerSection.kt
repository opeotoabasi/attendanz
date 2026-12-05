package dev.attendanz.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.attendanz.app.ble.BlePermissions
import dev.attendanz.app.broadcast.BroadcastStatus
import kotlinx.coroutines.delay

/** Sessions for courses this user runs: start, broadcast, watch attendance, end. */
@Composable
fun RunnerSection(vm: RunnerViewModel) {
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

    when (val s = status) {
        is BroadcastStatus.Live -> LiveCard(s, vm)
        is BroadcastStatus.Starting -> Section("Starting ${s.label}") {
            Text(s.note ?: "Getting the session from the server…")
            CircularProgressIndicator()
            OutlinedButton(onClick = { vm.stopHere(context) }) { Text("Cancel") }
        }
        is BroadcastStatus.Stopped -> Section("Broadcast stopped: ${s.label}") {
            Text(s.reason)
            TextButton(onClick = vm::dismissStopped) { Text("OK") }
        }
        BroadcastStatus.Idle -> Unit
    }

    Section("Courses you run") {
        val courses = vm.courses
        when {
            courses == null -> CircularProgressIndicator()
            courses.isEmpty() -> Text("None yet. Courses you lecture or are class rep for appear here.")
            else -> courses.forEachIndexed { i, course ->
                if (i > 0) HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${course.code.uppercase()} · ${course.title}", style = MaterialTheme.typography.titleSmall)
                    if (course.myRole == "class_rep" && course.confirmed == false) {
                        Text(
                            "You are not yet confirmed by the lecturer: your sessions are marked unconfirmed.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val live = vm.runningFor(course)
                    val broadcastingThis = (status as? BroadcastStatus.Live)?.sessionId == live?.sessionId
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            live == null -> Button(
                                onClick = { withBluetooth { vm.start(context, course) } },
                                enabled = !vm.busy && status !is BroadcastStatus.Live,
                            ) { Text("Start session") }
                            broadcastingThis -> Text("Live, broadcasting from this phone")
                            else -> {
                                Button(
                                    onClick = { withBluetooth { vm.resume(context, live) } },
                                    enabled = !vm.busy && status !is BroadcastStatus.Live,
                                ) { Text("Broadcast here") }
                                OutlinedButton(onClick = { vm.end(context, live.sessionId) }, enabled = !vm.busy) {
                                    Text("End session")
                                }
                            }
                        }
                    }
                }
            }
        }
        if (vm.busy) CircularProgressIndicator()
        ErrorText(problem)
        ErrorText(vm.message)
        TextButton(onClick = vm::refresh) { Text("Refresh") }
    }
}

@Composable
private fun LiveCard(s: BroadcastStatus.Live, vm: RunnerViewModel) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.window) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Section("Taking attendance: ${s.label}") {
        if (s.problem == null) Text("Broadcasting. Keep this phone in the room, with Bluetooth on.")
        ErrorText(s.problem)
        if (!s.confirmed) Text("Unconfirmed session: the lecturer has not confirmed you as class rep yet.")
        val secondsLeft = ((s.nextChangeAtMillis - vm.serverNowFrom(now)) / 1000).coerceAtLeast(0)
        Text("Session code ${s.shortId} · next code in $secondsLeft s")
        Text("Checked in so far: ${vm.checkedIn?.toString() ?: "…"}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.end(context, s.sessionId) }, enabled = !vm.busy) { Text("End session") }
            OutlinedButton(onClick = { vm.stopHere(context) }) { Text("Stop on this phone") }
        }
    }
}
