package dev.attendanz.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.attendanz.app.R

/**
 * A dialog that will not be missed while Bluetooth is off and [why] says it is needed, with one
 * button that turns it on. "Not now" hides it until [why] changes or [again] is bumped (the
 * person tried again). [onTurnedOn] runs when Bluetooth comes on while this is shown.
 */
@Composable
fun BluetoothGate(why: String?, again: Int = 0, onTurnedOn: () -> Unit = {}) {
    val context = LocalContext.current
    val adapter = remember { context.getSystemService(BluetoothManager::class.java)?.adapter } ?: return
    var on by remember { mutableStateOf(adapter.isEnabled) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                on = adapter.isEnabled
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    LifecycleResumeEffect(Unit) {
        on = adapter.isEnabled
        onPauseOrDispose {}
    }

    var dismissed by remember(why, again) { mutableStateOf(false) }
    var wasOff by remember { mutableStateOf(false) }
    val turnedOn by rememberUpdatedState(onTurnedOn)
    LaunchedEffect(on) {
        if (!on) {
            wasOff = true
        } else if (wasOff) {
            wasOff = false
            dismissed = false
            turnedOn()
        }
    }

    fun openSettings() = context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { on = adapter.isEnabled }

    /** Android's own "turn on Bluetooth?" box. */
    @SuppressLint("MissingPermission") // asked for below on Android 12+
    fun ask() = try {
        enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    } catch (e: RuntimeException) { // no permission, or a phone without the box
        openSettings()
    }
    // Part of "Nearby devices": no second question for someone who has already allowed that.
    val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ask() else openSettings()
    }

    if (why == null || on || dismissed) return
    AlertDialog(
        onDismissRequest = { dismissed = true },
        icon = { IconBadge(R.drawable.ic_bluetooth, size = 64.dp) },
        title = { Text("Turn on Bluetooth") },
        text = { Text(why) },
        containerColor = App.colors.surface,
        confirmButton = {
            PrimaryButton(
                onClick = {
                    val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                    if (needsPermission) permit.launch(Manifest.permission.BLUETOOTH_CONNECT) else ask()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { ButtonLabel("Turn on Bluetooth") }
        },
        dismissButton = { QuietButton(onClick = { dismissed = true }, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Not now") } },
    )
}
