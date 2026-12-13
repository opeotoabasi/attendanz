package dev.attendanz.app.device

import android.util.Base64
import dev.attendanz.app.data.Store
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.AttendanzApi
import dev.attendanz.app.net.BindDeviceBody
import dev.attendanz.app.net.DeviceDto
import dev.attendanz.app.net.OpenKeyBody
import dev.attendanz.app.net.api
import dev.attendanz.app.security.DeviceKeyManager
import dev.attendanz.app.security.KeyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** This phone's binding as the app sees it. */
sealed interface DeviceState {
    data object NotBound : DeviceState

    /** The key is gone, usually because fingerprints changed: bind again (goes to review). */
    data object KeyLost : DeviceState

    /** The student bound another phone since; this one can no longer check in. */
    data object Replaced : DeviceState

    data class Bound(val deviceId: UUID, val mode: KeyMode, val server: DeviceDto?) : DeviceState
}

/** Binding the phone's hardware key to the student's account (ADR 0005, 0010, 0011). */
class DeviceRepository(private val api: AttendanzApi, private val keys: DeviceKeyManager, private val store: Store) {
    suspend fun deviceId(userId: String): UUID? = store.device(userId)?.let { UUID.fromString(it.first) }

    suspend fun keyMode(userId: String): KeyMode = KeyMode.from(store.device(userId)?.second)

    /** Local binding, checked against the server when it can be reached. */
    suspend fun state(userId: String): DeviceState {
        val (id, mode) = store.device(userId) ?: return DeviceState.NotBound
        if (!keys.keyUsable()) return DeviceState.KeyLost
        val server = try {
            val r = api { api.currentDevice() }
            when {
                r.code() == 404 -> return DeviceState.Replaced
                !r.isSuccessful -> null
                else -> r.body()
            }
        } catch (e: ApiException) {
            null // offline: trust the local binding
        }
        if (server != null && server.deviceId != id) return DeviceState.Replaced
        if (server != null) {
            remember(server)
            store.setOpenKey(server.hasOpenKey && keys.openSignature() != null)
        }
        return DeviceState.Bound(UUID.fromString(id), KeyMode.from(mode), server)
    }

    /**
     * Create a fresh hardware key with the server's challenge and bind it. Replaces any
     * earlier binding: the server marks the new one pending re-verification (ADR 0005).
     */
    suspend fun bind(userId: String, mode: KeyMode): DeviceDto {
        val challenge = Base64.decode(api { api.deviceChallenge() }.challenge, Base64.NO_WRAP)
        val created = withContext(Dispatchers.Default) { keys.createKey(challenge, mode) }
        val openKey = if (mode == KeyMode.BIOMETRIC) {
            withContext(Dispatchers.Default) { runCatching { keys.createOpenKey() }.getOrNull() }
        } else {
            null
        }
        val body = BindDeviceBody(
            publicKey = b64(created.publicKeySpki),
            attestation = created.attestationChain.map(::b64).ifEmpty { null },
            openPublicKey = openKey?.let(::b64),
        )
        val device = try {
            api { api.bindDevice(body) }
        } catch (e: ApiException) {
            keys.deleteKey() // not bound: do not leave an orphan key behind
            throw e
        }
        store.setDevice(userId, device.deviceId, mode.stored)
        remember(device)
        store.setOpenKey(device.hasOpenKey)
        return device
    }

    /** Whether this phone still has to hand its Open-class key to the server. */
    suspend fun openKeyMissing(userId: String): Boolean =
        store.device(userId) != null && keyMode(userId) == KeyMode.BIOMETRIC && !store.openKey(userId)

    /**
     * For a phone bound before Open classes existed: add their key, once. [sign] uses the
     * check-in key, so the student confirms with a fingerprint this one time.
     */
    suspend fun addOpenKey(userId: String, sign: suspend (ByteArray) -> ByteArray) {
        val id = deviceId(userId) ?: return
        val public = b64(withContext(Dispatchers.Default) { keys.createOpenKey() })
        val signature = sign("attendanz-open-key-v1\n$id\n$public".toByteArray(Charsets.UTF_8))
        remember(api { api.addOpenKey(OpenKeyBody(id.toString(), public, b64(signature))) })
        store.setOpenKey(true)
    }

    private suspend fun remember(device: DeviceDto) {
        store.setDeviceNeedsSelfie(device.needsSelfie())
        store.setDeviceIsNew(device.status == "pending_reverification")
    }

    suspend fun isNewPhone(userId: String): Boolean = store.deviceIsNew(userId)

    /** A new or replaced phone, or one with no fingerprint key: every check-in needs a selfie. */
    suspend fun needsSelfie(userId: String): Boolean =
        keyMode(userId) == KeyMode.PLAIN || store.deviceNeedsSelfie(userId)

    private fun DeviceDto.needsSelfie() =
        status == "pending_reverification" || "device_key_not_biometric" in trustFlags

    suspend fun forgetLocal(userId: String) {
        keys.deleteKey()
        store.setDevice(userId, null, null)
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    companion object {
        /** Plain-language reasons for the device's trust flags (server: attestation.TrustFlag). */
        fun explain(flag: String): String = when (flag) {
            "device_key_not_biometric" ->
                "This phone has no fingerprint sensor that Android trusts to protect the key, so a person reviews your check-ins."
            "device_integrity_doubtful" ->
                "This phone's system software is unlocked or modified, so a person reviews your check-ins."
            "device_attestation_invalid", "device_attestation_missing" ->
                "This phone could not prove its key is held in secure hardware, so a person reviews your check-ins."
            else -> "A person reviews this phone's check-ins ($flag)."
        }
    }
}
