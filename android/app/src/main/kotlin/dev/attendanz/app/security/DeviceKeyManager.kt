package dev.attendanz.app.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import dev.attendanz.core.KeyInvalidated
import java.security.InvalidKeyException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** How the check-in key is protected (ADR 0010). */
enum class KeyMode(val stored: String) {
    /** Needs a strong biometric for every signature; wiped if fingerprints change. */
    BIOMETRIC("biometric"),

    /** Phones without a strong biometric: hardware key, no user authentication. Reviewed. */
    PLAIN("plain"),
    ;

    companion object {
        fun from(stored: String?) = entries.firstOrNull { it.stored == stored } ?: BIOMETRIC
    }
}

/** What the phone can do for the check-in key. */
enum class BiometricStatus {
    /** A strong biometric is set up: use [KeyMode.BIOMETRIC]. */
    READY,

    /** The sensor exists but no fingerprint is enrolled: ask the student to add one. */
    NONE_ENROLLED,

    /** Temporarily unavailable (busy sensor, pending update): try again later. */
    TEMPORARILY_UNAVAILABLE,

    /** No strong biometric on this phone: [KeyMode.PLAIN], check-ins reviewed (ADR 0010). */
    NO_STRONG_BIOMETRIC,
}

class CreatedKey(val publicKeySpki: ByteArray, val attestationChain: List<ByteArray>, val strongBox: Boolean)

/**
 * The phone's check-in signing key in the Android Keystore. The private key never leaves
 * secure hardware. Never logs key material.
 */
class DeviceKeyManager(private val context: Context) {
    private fun keyStore() = KeyStore.getInstance(KeystoreCipher.ANDROID_KEYSTORE).apply { load(null) }

    fun biometricStatus(): BiometricStatus = when (BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.READY
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NONE_ENROLLED
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
        -> BiometricStatus.TEMPORARILY_UNAVAILABLE
        else -> BiometricStatus.NO_STRONG_BIOMETRIC
    }

    fun hasKey(): Boolean = keyStore().containsAlias(ALIAS)

    fun deleteKey() {
        val ks = keyStore()
        for (alias in listOf(ALIAS, OPEN_ALIAS)) if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }

    /**
     * The key for Open classes (ADR 0024): in secure hardware, but usable without a
     * fingerprint. Returns its public half.
     */
    fun createOpenKey(): ByteArray {
        val spec = KeyGenParameterSpec.Builder(OPEN_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KeystoreCipher.ANDROID_KEYSTORE).run {
            initialize(spec.build())
            generateKeyPair()
        }
        return keyStore().getCertificate(OPEN_ALIAS).publicKey.encoded
    }

    /** A signature ready to use with the Open key, or null if this phone has none. */
    fun openSignature(): Signature? {
        val key = keyStore().getKey(OPEN_ALIAS, null) as PrivateKey? ?: return null
        return Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }

    /**
     * Create (replacing any old one) the check-in key, attested with the server's
     * [challenge]. Tries StrongBox, then the TEE, then without attestation (some phones
     * cannot attest; the server then flags the phone for review instead of refusing it).
     * Slow on some phones: call off the main thread.
     */
    fun createKey(challenge: ByteArray, mode: KeyMode): CreatedKey {
        deleteKey()
        val strongBoxPossible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val attempts = buildList {
            if (strongBoxPossible) add(true to challenge)
            add(false to challenge)
            add(false to null)
        }
        var last: Exception? = null
        for ((strongBox, attest) in attempts) {
            try {
                generate(mode, strongBox, attest)
                val ks = keyStore()
                val chain = if (attest != null) ks.getCertificateChain(ALIAS).orEmpty().map { it.encoded } else emptyList()
                return CreatedKey(ks.getCertificate(ALIAS).publicKey.encoded, chain, strongBox)
            } catch (e: ProviderException) { // includes StrongBoxUnavailableException
                last = e
                deleteKey()
            }
        }
        throw IllegalStateException("this phone could not create a hardware key", last)
    }

    private fun generate(mode: KeyMode, strongBox: Boolean, challenge: ByteArray?) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (challenge != null) spec.setAttestationChallenge(challenge)
        if (mode == KeyMode.BIOMETRIC) {
            spec.setUserAuthenticationRequired(true)
            spec.setInvalidatedByBiometricEnrollment(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Every signature needs a fresh strong biometric; never a PIN or pattern.
                spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            } else {
                @Suppress("DEPRECATION")
                spec.setUserAuthenticationValidityDurationSeconds(-1)
            }
        }
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) spec.setIsStrongBoxBacked(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KeystoreCipher.ANDROID_KEYSTORE).run {
            initialize(spec.build())
            generateKeyPair()
        }
    }

    /**
     * A signature object for the key, ready to be unlocked by BiometricPrompt.
     * Throws [KeyInvalidated] if the key is gone or was wiped by a fingerprint change.
     */
    /**
     * A Signature ready for the fingerprint prompt. A key that Android has invalidated (the
     * phone's fingerprints changed) can never sign again: it is deleted here, so the app
     * shows "Set up again" and the student rebinds (ADR 0005).
     */
    fun signatureForSigning(): Signature {
        val key = keyStore().getKey(ALIAS, null) as PrivateKey? ?: throw KeyInvalidated()
        return try {
            Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
        } catch (e: InvalidKeyException) { // includes KeyPermanentlyInvalidatedException
            deleteKey()
            throw KeyInvalidated()
        }
    }

    /**
     * False if the key is gone or invalidated (and then deleted). Preparing a signature needs
     * no fingerprint, so this can run when the app opens.
     */
    fun keyUsable(): Boolean = try {
        signatureForSigning()
        true
    } catch (e: KeyInvalidated) {
        false
    }

    companion object {
        const val ALIAS = "attendanz-checkin-v1"
        const val OPEN_ALIAS = "attendanz-open-v1"
    }
}
