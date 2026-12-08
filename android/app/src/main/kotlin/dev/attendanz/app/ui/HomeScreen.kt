package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.attendanz.app.device.DeviceState

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    runner: RunnerViewModel,
    checkin: CheckinViewModel,
    klass: ClassViewModel,
    onManageClass: () -> Unit,
    onShowQr: () -> Unit,
    onScanQr: () -> Unit,
    onSignOut: () -> Unit,
    photo: PhotoViewModel,
    review: ReviewViewModel,
    onRegister: () -> Unit,
    onReview: () -> Unit,
    onTakePhoto: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    val me = vm.me
    LifecycleResumeEffect(Unit) {
        klass.refreshIfStale()
        onPauseOrDispose {}
    }
    // Made an assistant rep since the app started: load the courses they now run.
    val runs = klass.klass?.runs == true
    LaunchedEffect(runs) {
        if (runs) {
            runner.refresh()
            review.load()
        }
    }
    LaunchedEffect(Unit) { if (me.isStudent) photo.load() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Attendanz", style = MaterialTheme.typography.headlineMedium)
        if (klass.klass?.runs == true) {
            RunnerSection(runner, klass.week, onShowQr) {
                klass.refreshSchedule()
                runner.refresh()
            }
            Section("Attendance and review") {
                Button(onClick = onRegister) { Text("Attendance register") }
                Button(onClick = onReview) {
                    Text(if (review.waiting > 0) "Review (${review.waiting} waiting)" else "Review")
                }
            }
        }
        if (me.isStudent) {
            ClassCard(klass, onManageClass)
            CheckinSection(checkin, home = vm, ready = vm.device is DeviceState.Bound, onScanQr = onScanQr)
            WeekSection(klass)
            DeviceSection(vm)
            PhotoSection(photo, consented = vm.consentCurrent, onTake = onTakePhoto)
        }
        Section("Signed in") {
            NameRow(vm)
            Text(me.email)
            me.matricNo?.let { Text("Matric number: $it") }
            TextButton(onClick = onSignOut) { Text("Sign out") }
        }
        extra()
    }
}

/** The name lecturers and class reps see. Suggested from the email; the person may change it. */
@Composable
private fun NameRow(vm: HomeViewModel) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    if (!editing) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(vm.name ?: "No name yet", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { draft = vm.name.orEmpty(); editing = true }) { Text("Change name") }
        }
        return
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it.take(100) },
        label = { Text("Your name, as lecturers and class reps will see it") },
        singleLine = true,
        enabled = !saving,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            saving = true
            vm.rename(draft) { ok -> saving = false; if (ok) editing = false }
        }, enabled = !saving) { Text("Save") }
        TextButton(onClick = { editing = false }, enabled = !saving) { Text("Cancel") }
    }
    ErrorText(vm.nameError)
}
