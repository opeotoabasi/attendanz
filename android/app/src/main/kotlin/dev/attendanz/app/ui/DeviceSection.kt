package dev.attendanz.app.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.attendanz.app.device.DeviceRepository
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.security.BiometricStatus
import dev.attendanz.app.security.KeyMode

/** "This phone" card: bind it, or explain why its check-ins are reviewed. */
@Composable
fun DeviceSection(vm: HomeViewModel) {
    Section("This phone") {
        when (val d = vm.device) {
            null -> CircularProgressIndicator()
            DeviceState.NotBound -> {
                Text("Set up this phone to check in. It creates a key in the phone's secure hardware that only your fingerprint can use.")
                SetUpButton(vm, "Set up this phone")
            }
            DeviceState.KeyLost -> {
                Text(
                    "This phone's check-in key was wiped, usually because its fingerprints changed. " +
                        "Set it up again. Until you are re-verified, a person reviews your check-ins.",
                )
                SetUpButton(vm, "Set up again")
            }
            DeviceState.Replaced -> {
                Text(
                    "Another phone is now your check-in phone, so this one cannot check in. " +
                        "Use this phone instead? Your other phone stops working, and your check-ins " +
                        "are reviewed until you are re-verified.",
                )
                SetUpButton(vm, "Use this phone")
            }
            is DeviceState.Bound -> {
                Text(if (d.mode == KeyMode.BIOMETRIC) "Ready: check-ins need your fingerprint." else "Ready.")
                val server = d.server
                if (server?.status == "pending_reverification") {
                    Text(
                        "This phone is new to your account. Your next check-in asks for a selfie; " +
                            "once your class rep accepts it, this phone is trusted.",
                    )
                }
                server?.trustFlags?.forEach { Text("• " + DeviceRepository.explain(it)) }
                if (server == null) Text("Offline: could not confirm with the server.")
            }
        }
        if (vm.busy) CircularProgressIndicator()
        ErrorText(vm.message)
    }
}

@Composable
private fun SetUpButton(vm: HomeViewModel, label: String) {
    val context = LocalContext.current
    when (vm.biometric) {
        BiometricStatus.READY -> Button(onClick = vm::setUpPhone, enabled = !vm.busy) { Text(label) }
        BiometricStatus.NO_STRONG_BIOMETRIC -> {
            Text(
                "This phone has no fingerprint sensor that Android trusts to protect the key. " +
                    "You can still check in: each time you take a selfie and a person reviews it.",
            )
            Button(onClick = vm::setUpPhone, enabled = !vm.busy) { Text(label) }
        }
        BiometricStatus.NONE_ENROLLED -> {
            Text("Add a fingerprint to this phone first (Settings → Security).")
            OutlinedButton(onClick = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                } else {
                    Intent(Settings.ACTION_SECURITY_SETTINGS)
                }
                context.startActivity(intent)
            }) { Text("Open settings") }
            OutlinedButton(onClick = vm::refresh) { Text("I've added one") }
        }
        BiometricStatus.TEMPORARILY_UNAVAILABLE -> {
            Text("The fingerprint sensor is busy or needs a security update. Try again shortly.")
            OutlinedButton(onClick = vm::refresh) { Text("Try again") }
        }
    }
}
