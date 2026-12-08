package dev.attendanz.app.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.attendanz.app.auth.AuthRepository
import dev.attendanz.app.auth.VerifyOutcome
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.MeDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Sign-in form state. Lives in [MainViewModel]'s scope; a fresh one per sign-in. */
class SignInState(
    private val scope: CoroutineScope,
    private val auth: AuthRepository,
    private val onSignedIn: (MeDto) -> Unit,
) {
    var email by mutableStateOf("")
    var code by mutableStateOf("")
    var codeSent by mutableStateOf(false)
        private set
    var consentNeeded by mutableStateOf(false)
        private set
    var consentGiven by mutableStateOf(false)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: ApiException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    fun sendCode() = run {
        auth.requestCode(email)
        codeSent = true
        code = ""
    }

    fun verify() = run {
        when (val r = auth.verify(email, code, consent = consentNeeded && consentGiven)) {
            VerifyOutcome.ConsentRequired -> consentNeeded = true
            is VerifyOutcome.SignedIn -> onSignedIn(r.me)
        }
    }

    fun changeEmail() {
        codeSent = false
        consentNeeded = false
        consentGiven = false
        error = null
    }
}

@Composable
fun SignInScreen(vm: SignInState, extra: @Composable () -> Unit = {}) {
    AppBackground {
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BrandMark()
        Text("Attendanz", style = MaterialTheme.typography.headlineLarge)
        Hint("Sign in with your school email. We send you a 6-digit code.")
        OutlinedTextField(
            value = vm.email,
            onValueChange = { vm.email = it },
            label = { Text("School email") },
            singleLine = true,
            enabled = !vm.codeSent,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!vm.codeSent) {
            PrimaryButton(onClick = vm::sendCode, enabled = !vm.busy && "@" in vm.email) { Text("Send code") }
        } else {
            OutlinedTextField(
                value = vm.code,
                onValueChange = { v -> vm.code = v.filter(Char::isDigit).take(6) },
                label = { Text("6-digit code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            if (vm.consentNeeded) ConsentCard(vm.consentGiven) { vm.consentGiven = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(
                    onClick = vm::verify,
                    enabled = !vm.busy && vm.code.length == 6 && (!vm.consentNeeded || vm.consentGiven),
                ) { Text(if (vm.consentNeeded) "Agree and sign in" else "Sign in") }
                QuietButton(onClick = vm::changeEmail, enabled = !vm.busy) { Text("Change email") }
            }
            QuietButton(onClick = vm::sendCode, enabled = !vm.busy) { Text("Send a new code") }
        }
        if (vm.busy) CircularProgressIndicator()
        ErrorText(vm.error)
        extra()
    }
    }
}

/** The app's mark: a dot sending out rings, as a session phone does in a lecture room. */
@Composable
private fun BrandMark() {
    Box(Modifier.padding(top = 32.dp).size(96.dp), contentAlignment = Alignment.Center) {
        SignalRings(active = true, modifier = Modifier.matchParentSize())
        Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    }
}

/** The consent text. Summarises docs/data-inventory.md; the server records the consent. */
internal const val CONSENT_TEXT =
    "Attendanz records your attendance. To do that it keeps:\n" +
        "• your school email, and the matric number in it;\n" +
        "• your phone's check-in key and what its hardware reports about that key " +
        "(security level, whether the bootloader is locked, the Android patch level);\n" +
        "• each check-in: session, time, how it was made, its score and status;\n" +
        "• the IP address and app version of each check-in, deleted after 90 days.\n\n" +
        "Your fingerprint never leaves your phone. Bluetooth is used only while you " +
        "check in or run a session. Location is never tracked."

/** Added in the 2026-12-sound-qr version (ADR 0019). */
internal const val CONSENT_SOUND_QR_TEXT =
    "Sound and camera: to prove you are in the room, the microphone listens for the lecturer " +
        "phone's sound code only while you search for your class (up to a minute), and the camera " +
        "is on only while you scan a QR code. Nothing is recorded, saved or sent: the phone " +
        "keeps the sound and pictures in memory just long enough to read the code, then drops " +
        "them. You can still check in by Bluetooth without either."

/** Added in the 2026-12-photos version (ADR 0020). */
internal const val CONSENT_PHOTO_TEXT =
    "Photos of your face: you may be asked to add one photo of yourself, which your class rep " +
        "approves, and to take a selfie at some check-ins (tests, some tutorials, a new phone, or a " +
        "phone with no fingerprint sensor). Your class rep and assistant reps compare them by eye; " +
        "no software recognises faces. Both are stored encrypted. A selfie is deleted once reviewed, " +
        "or after 7 days. Your photo is kept until you delete it."

/** First sign-in only. */
@Composable
private fun ConsentCard(checked: Boolean, onChecked: (Boolean) -> Unit) {
    Section("Before you start") {
        Text(
            listOf(CONSENT_TEXT, CONSENT_SOUND_QR_TEXT, CONSENT_PHOTO_TEXT).joinToString("\n\n"),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = onChecked)
            Text("I agree to Attendanz keeping this data")
        }
    }
}
