package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.attendanz.app.device.DeviceState

@Composable
fun HomeScreen(vm: HomeViewModel, runner: RunnerViewModel, checkin: CheckinViewModel, onSignOut: () -> Unit) {
    val me = vm.me
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Attendanz", style = MaterialTheme.typography.headlineMedium)
        if (me.isStudent) {
            CheckinSection(checkin, ready = vm.device is DeviceState.Bound)
            DeviceSection(vm)
        }
        RunnerSection(runner)
        Section("Signed in") {
            Text(me.email)
            me.matricNo?.let { Text("Matric number: $it") }
            TextButton(onClick = onSignOut) { Text("Sign out") }
        }
    }
}
