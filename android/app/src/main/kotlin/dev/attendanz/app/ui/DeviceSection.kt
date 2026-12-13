package dev.attendanz.app.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import dev.attendanz.app.R
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.CircularProgressIndicator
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
    Section("") {
        when (val d = vm.device) {
            null -> CircularProgressIndicator(color = App.colors.signal)
            DeviceState.NotBound -> {
                PhoneHeader(R.drawable.ic_phone, "This phone", null, App.colors.review, App.colors.reviewTint)
                Text("Set up this phone to check in. It creates a key in the phone's secure hardware that only your fingerprint can use.")
                SetUpButton(vm, "Set up this phone")
            }
            DeviceState.KeyLost -> {
                Notice("This phone's check-in key was wiped, usually because its fingerprints changed.", NoticeKind.WARNING)
                Hint("Set it up again. Until you are re-verified, a person reviews your check-ins.")
                SetUpButton(vm, "Set up again")
            }
            DeviceState.Replaced -> {
                PhoneHeader(R.drawable.ic_phone, "Another phone is now your check-in phone.", null, App.colors.review, App.colors.reviewTint)
                Hint("Use this phone instead? Your other phone stops working, and your check-ins are reviewed until you are re-verified.")
                SetUpButton(vm, "Use this phone")
            }
            is DeviceState.Bound -> {
                val server = d.server
                val pending = server?.status == "pending_reverification"
                if (pending) {
                    StatusPill("Selfie to check", Status.REVIEW)
                    Text("This phone is new to your account. Your next check-in asks for a selfie; once your class rep accepts it, this phone is trusted.")
                } else {
                    PhoneHeader(
                        R.drawable.ic_fingerprint,
                        "Ready",
                        if (d.mode == KeyMode.BIOMETRIC) "Open classes need no fingerprint; the others do." else "Each check-in is reviewed by a person.",
                        App.colors.present,
                        App.colors.presentTint,
                    )
                }
                server?.trustFlags?.forEach { Hint("• " + DeviceRepository.explain(it)) }
                if (server == null) Notice("Could not confirm this phone.", NoticeKind.OFFLINE, title = "Offline.")
            }
        }
        if (vm.busy) CircularProgressIndicator(color = App.colors.signal)
        ErrorText(vm.message)
    }
}

@Composable
private fun PhoneHeader(icon: Int, title: String, detail: String?, color: androidx.compose.ui.graphics.Color, tint: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
        IconBadge(icon, tint = color, background = tint)
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
            if (detail != null) Hint(detail)
        }
    }
}

@Composable
private fun SetUpButton(vm: HomeViewModel, label: String) {
    val context = LocalContext.current
    when (vm.biometric) {
        BiometricStatus.READY -> PrimaryButton(onClick = vm::setUpPhone, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { ButtonLabel(label) }
        BiometricStatus.NO_STRONG_BIOMETRIC -> {
            Text(
                "This phone has no fingerprint sensor that Android trusts to protect the key. " +
                    "You can still check in: each time you take a selfie and a person reviews it.",
            )
            PrimaryButton(onClick = vm::setUpPhone, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { ButtonLabel(label) }
        }
        BiometricStatus.NONE_ENROLLED -> {
            Notice("Add a fingerprint to this phone first (Settings → Security).", NoticeKind.WARNING, icon = R.drawable.ic_fingerprint)
            SecondaryButton(onClick = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                } else {
                    Intent(Settings.ACTION_SECURITY_SETTINGS)
                }
                context.startActivity(intent)
            }, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Open settings") }
            QuietButton(onClick = vm::refresh) { ButtonLabel("I've added one") }
        }
        BiometricStatus.TEMPORARILY_UNAVAILABLE -> {
            Text("The fingerprint sensor is busy or needs a security update. Try again shortly.")
            SecondaryButton(onClick = vm::refresh) { ButtonLabel("Try again") }
        }
    }
}
