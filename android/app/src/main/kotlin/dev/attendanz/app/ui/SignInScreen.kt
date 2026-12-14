package dev.attendanz.app.ui

import dev.attendanz.app.R
import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.sp
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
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

    /** Signing up with no school email (ADR 0027). */
    var joining by mutableStateOf(false)
        private set

    /** Trying the demo class, with no school email (ADR 0031). */
    var demo by mutableStateOf(false)
        private set

    fun startDemo() {
        demo = true
        joining = false
        consentGiven = false
        error = null
    }

    fun stopDemo() {
        demo = false
        changeEmail()
    }

    val demoReady: Boolean get() = "@" in email && name.trim().length >= 2 && consentGiven
    var name by mutableStateOf("")
    var matric by mutableStateOf("")
    var photo by mutableStateOf<ByteArray?>(null)
    var takingPhoto by mutableStateOf(false)

    fun startJoining() {
        joining = true
        consentGiven = false
        error = null
    }

    fun stopJoining() {
        joining = false
        photo = null
        changeEmail()
    }

    val formReady: Boolean
        get() = "@" in email && name.trim().length >= 2 && matric.trim().length >= 12 && photo != null && consentGiven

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

    fun join() = run {
        val taken = photo ?: return@run
        onSignedIn(auth.join(email, code, name, matric, taken))
    }

    fun sendCode() = run {
        if (demo) auth.demoRequestCode(email) else auth.requestCode(email, noSchoolEmail = joining)
        codeSent = true
        code = ""
    }

    fun verify() = run { check() }

    /**
     * A code handed over by the sign-in email's page (ADR 0029). Taken only if this phone asked
     * for one, so a link from someone else cannot sign it in to their account. A new account
     * still has to agree to the data text first.
     */
    fun useCode(fromLink: String) = run {
        if (fromLink.length != 6 || !fromLink.all(Char::isDigit)) return@run
        if (!codeSent) {
            email = auth.codeAskedFor() ?: throw ApiException(null, "Ask for a code on this phone first.")
            codeSent = true
        }
        code = fromLink
        if (!joining && (!consentNeeded || consentGiven)) check()
    }

    private suspend fun check() {
        if (demo) return onSignedIn(auth.demoStart(email, code, name))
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
fun SignInScreen(vm: SignInState, onTour: () -> Unit = {}) {
    if (vm.takingPhoto) {
        BackHandler { vm.takingPhoto = false }
        AppBackground {
            PhotoCaptureScreen(
                title = "Your photo",
                instruction = "Look straight at the camera",
                onPhoto = {
                    vm.photo = it
                    vm.takingPhoto = false
                },
                onBack = { vm.takingPhoto = false },
            )
        }
        return
    }
    AppBackground {
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!vm.codeSent && vm.demo) {
            DemoForm(vm)
        } else if (!vm.codeSent && vm.joining) {
            JoinForm(vm)
        } else if (!vm.codeSent) {
            BrandMark(Modifier.padding(top = 40.dp), big = true)
            Text("Attendanz", style = MaterialTheme.typography.headlineLarge)
            Text("Sign in with your school email. We send you a 6-digit code.", style = MaterialTheme.typography.bodyLarge, color = App.colors.inkSoft)
            LabeledField(
                "School email",
                value = vm.email,
                onValueChange = { vm.email = it },
                placeholder = "name.dept2025001@student.oauife.edu.ng",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            PrimaryButton(onClick = vm::sendCode, enabled = !vm.busy && "@" in vm.email, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel(if (vm.busy) "Sending…" else "Send code")
            }
            QuietButton(onClick = vm::startJoining, modifier = Modifier.fillMaxWidth()) { ButtonLabel("No school email?") }
            SecondaryButton(onClick = vm::startDemo, icon = R.drawable.ic_users, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Try the demo class") }
            SecondaryButton(onClick = onTour, icon = R.drawable.ic_eye, modifier = Modifier.fillMaxWidth()) { ButtonLabel("See how it works") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandMark(Modifier, big = false)
                Spacer(Modifier.weight(1f))
                Text("Attendanz", style = MaterialTheme.typography.headlineSmall)
            }
            Hint("We sent a code to ${vm.email}.")
            LabeledField(
                "6-digit code",
                value = vm.code,
                onValueChange = { v -> vm.code = v.filter(Char::isDigit).take(6) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                isError = vm.error != null,
                textStyle = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 8.sp),
            )
            ErrorText(vm.error)
            if (vm.consentNeeded) ConsentCard(vm.consentGiven) { vm.consentGiven = it }
            PrimaryButton(
                onClick = { if (vm.joining) vm.join() else vm.verify() },
                enabled = !vm.busy && vm.code.length == 6 && (!vm.consentNeeded || vm.consentGiven),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (vm.busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                    Spacer(Modifier.width(10.dp))
                    ButtonLabel("Signing in…")
                } else {
                    ButtonLabel(if (vm.demo) "Start the demo" else if (vm.joining) "Ask to join" else if (vm.consentNeeded) "Agree and sign in" else "Sign in")
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QuietButton(onClick = vm::changeEmail, enabled = !vm.busy) { ButtonLabel("Change email") }
                QuietButton(onClick = vm::sendCode, enabled = !vm.busy) { ButtonLabel("Send a new code") }
            }
        }
        if (!vm.codeSent) ErrorText(vm.error)
    }
    }
}

/** Name, matric number, any email and a photo, for the class rep to approve. */
@Composable
private fun JoinForm(vm: SignInState) {
    Text("Join without a school email", style = MaterialTheme.typography.headlineMedium)
    Text(
        "Your class rep checks these once. Until then you cannot check in.",
        style = MaterialTheme.typography.bodyLarge,
        color = App.colors.inkSoft,
    )
    LabeledField("Full name", value = vm.name, onValueChange = { vm.name = it.take(100) })
    LabeledField(
        "Matric number",
        value = vm.matric,
        onValueChange = { vm.matric = it.uppercase().take(20) },
        placeholder = "EEG/2025/045",
    )
    LabeledField(
        "Email",
        value = vm.email,
        onValueChange = { vm.email = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )
    SecondaryButton(onClick = { vm.takingPhoto = true }, icon = R.drawable.ic_camera, modifier = Modifier.fillMaxWidth()) {
        ButtonLabel(if (vm.photo == null) "Take your photo" else "Photo taken. Take again")
    }
    ConsentCard(vm.consentGiven) { vm.consentGiven = it }
    PrimaryButton(onClick = vm::sendCode, enabled = !vm.busy && vm.formReady, modifier = Modifier.fillMaxWidth()) {
        ButtonLabel(if (vm.busy) "Sending…" else "Send code")
    }
    QuietButton(onClick = vm::stopJoining, modifier = Modifier.fillMaxWidth()) { ButtonLabel("I have a school email") }
}

/** A name and any email: enough for a private class to try everything in. */
@Composable
private fun DemoForm(vm: SignInState) {
    Text("Try Attendanz", style = PageTitle)
    Hint("No school email needed. You get your own class with made-up classmates, and can be its rep or a student.")
    LabeledField("Your name", value = vm.name, onValueChange = { vm.name = it.take(100) })
    LabeledField(
        "Your email",
        value = vm.email,
        onValueChange = { vm.email = it.trim() },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )
    Section("Before you start") {
        ConsentParagraph(R.drawable.ic_lock, "What the demo keeps", DEMO_CONSENT_TEXT)
        ConsentParagraph(R.drawable.ic_speaker, "Sound and camera", CONSENT_SOUND_QR_TEXT)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = vm.consentGiven, onCheckedChange = { vm.consentGiven = it }, colors = CheckboxDefaults.colors(checkedColor = App.colors.signal))
        Text("I agree", style = MaterialTheme.typography.bodyLarge)
    }
    ErrorText(vm.error)
    PrimaryButton(onClick = vm::sendCode, enabled = !vm.busy && vm.demoReady, modifier = Modifier.fillMaxWidth()) {
        ButtonLabel(if (vm.busy) "Sending…" else "Send code")
    }
    QuietButton(onClick = vm::stopDemo, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Back") }
}

/** The app's mark: a dot sending out rings, as a session phone does in a lecture room. */
@Composable
private fun BrandMark(modifier: Modifier, big: Boolean) {
    val size = if (big) 120.dp else 48.dp
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        SignalRings(active = big, modifier = Modifier.matchParentSize())
        Box(Modifier.size(size * 0.28f).clip(CircleShape).background(App.colors.signal))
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

/** First sign-in only: the consent text, in three parts that can be scanned. Wording unchanged. */
@Composable
private fun ConsentCard(checked: Boolean, onChecked: (Boolean) -> Unit) {
    Section("Before you start") {
        ConsentParagraph(R.drawable.ic_lock, "Data we keep", CONSENT_TEXT)
        ConsentParagraph(R.drawable.ic_speaker, "Sound and camera", CONSENT_SOUND_QR_TEXT)
        ConsentParagraph(R.drawable.ic_image, "Photos of your face", CONSENT_PHOTO_TEXT)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChecked, colors = CheckboxDefaults.colors(checkedColor = App.colors.signal))
        Text("I agree to Attendanz keeping this data", style = MaterialTheme.typography.bodyLarge)
    }
}
