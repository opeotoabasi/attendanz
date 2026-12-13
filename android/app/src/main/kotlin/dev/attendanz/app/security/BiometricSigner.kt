package dev.attendanz.app.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.attendanz.core.CheckinSigner
import dev.attendanz.core.SigningCancelled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The activity currently on screen, for BiometricPrompt. Set by MainActivity. */
class ForegroundActivity {
    @Volatile
    var current: FragmentActivity? = null
}

/**
 * Signs check-ins after the student's biometric, through BiometricPrompt.
 *
 * - [KeyMode.BIOMETRIC]: the prompt unlocks the hardware key for exactly one signature
 *   (CryptoObject); without the student's finger the key cannot sign at all.
 * - [KeyMode.PLAIN] (ADR 0010): the key needs no unlock; a weak biometric prompt (e.g. face
 *   unlock) is shown as a presence check where the phone has one. Never a PIN or pattern.
 */
class BiometricSigner(
    private val keys: DeviceKeyManager,
    private val foreground: ForegroundActivity,
    private val mode: suspend () -> KeyMode,
    /** True once the server holds this phone's key for Open classes (ADR 0024). */
    private val openKeyRegistered: suspend () -> Boolean = { false },
) : CheckinSigner {
    @Volatile
    var subtitle: String = "Check in"

    /** Set for a check-in to an Open class: no fingerprint is asked for. */
    @Volatile
    var open: Boolean = false

    /** Whether the last signature was unlocked by a fingerprint. */
    @Volatile
    var usedFingerprint: Boolean = false
        private set

    override suspend fun sign(message: ByteArray): ByteArray {
        val keyMode = mode()
        // Always prepared first: a changed fingerprint set wipes the Open key too (ADR 0005).
        val signature = keys.signatureForSigning() // throws KeyInvalidated
        usedFingerprint = false
        if (open) {
            val silent = when {
                keyMode == KeyMode.PLAIN -> signature
                openKeyRegistered() -> keys.openSignature()
                else -> null // not set up yet (or offline): the fingerprint key works too
            }
            if (silent != null) {
                silent.update(message)
                return silent.sign()
            }
        }
        return withContext(Dispatchers.Main) {
            val activity = foreground.current ?: throw SigningCancelled("Open Attendanz to check in.")
            when (keyMode) {
                KeyMode.BIOMETRIC -> {
                    val result = prompt(activity, BIOMETRIC_STRONG, BiometricPrompt.CryptoObject(signature))
                    val unlocked = result.cryptoObject?.signature ?: throw SigningCancelled("Fingerprint not confirmed.")
                    usedFingerprint = true
                    unlocked.update(message)
                    unlocked.sign()
                }
                KeyMode.PLAIN -> {
                    if (BiometricManager.from(activity).canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS) {
                        prompt(activity, BIOMETRIC_WEAK, null)
                    }
                    signature.update(message)
                    signature.sign()
                }
            }
        }
    }

    private suspend fun prompt(
        activity: FragmentActivity,
        authenticators: Int,
        crypto: BiometricPrompt.CryptoObject?,
    ): BiometricPrompt.AuthenticationResult = suspendCancellableCoroutine { cont ->
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (cont.isActive) cont.resume(result)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val message = when (errorCode) {
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_CANCELED,
                    -> "Check-in cancelled."
                    BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                        "Too many tries. Unlock your phone, then try again."
                    else -> errString.toString()
                }
                if (cont.isActive) cont.resumeWithException(SigningCancelled(message))
            }
            // onAuthenticationFailed: one unrecognised finger; the prompt stays open.
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Confirm it's you")
            .setSubtitle(subtitle)
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(authenticators)
            .setConfirmationRequired(false)
            .build()
        if (crypto != null) prompt.authenticate(info, crypto) else prompt.authenticate(info)
        cont.invokeOnCancellation { prompt.cancelAuthentication() }
    }
}
