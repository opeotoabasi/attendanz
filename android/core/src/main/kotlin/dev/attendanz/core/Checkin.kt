package dev.attendanz.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** One room signal heard: its token for the window it was heard in (token-spec v3). */
class Proof(val signal: Signal, val window: Long, token: ByteArray) {
    private val tokenBytes = token.copyOf()
    val token: ByteArray get() = tokenBytes.copyOf()

    init {
        require(window >= 0) { "window must be non-negative" }
        require(tokenBytes.size == signal.tokenBytes) { "${signal.wire} token must be ${signal.tokenBytes} bytes" }
    }

    internal fun line(): String = "proof=${signal.wire},$window,${CheckinFields.b64(tokenBytes)}"
}

/** Everything the device key signs (docs/token-spec.md, section 6). */
class CheckinFields(
    val shortId: ShortId,
    proofs: List<Proof>,
    val deviceId: UUID,
    val clientTimestampMillis: Long,
    val gps: String?,
    val queued: Boolean,
    nonce: ByteArray,
    /** The JPEG sent with the check-in, if one is needed; its hash is signed. */
    selfie: ByteArray? = null,
) {
    private val selfieBytes = selfie?.copyOf()

    /** Sorted by signal name, one per signal, as signed. */
    val proofs: List<Proof> = proofs.sortedBy { it.signal.wire }
    private val nonceBytes = nonce.copyOf()

    init {
        require(this.proofs.isNotEmpty()) { "at least one proof is needed" }
        require(this.proofs.map { it.signal }.toSet().size == this.proofs.size) { "one proof per signal" }
        require(nonceBytes.size == NONCE_BYTES) { "nonce must be 16 bytes" }
        require(clientTimestampMillis >= 0)
    }

    /** The exact UTF-8 bytes that are signed. Must match the backend byte for byte. */
    fun canonicalMessage(): ByteArray = (
        listOf(HEADER, "short_id=${shortId.hex}") +
            proofs.map(Proof::line) +
            listOf(
                "device_id=${deviceId.toString().lowercase()}",
                "client_timestamp=$clientTimestampMillis",
                "gps=${gps ?: ""}",
                "queued=${if (queued) 1 else 0}",
                "nonce=${b64(nonceBytes)}",
            ) +
            listOfNotNull(selfieBytes?.let { "selfie=${sha256Hex(it)}" })
        ).joinToString("\n").toByteArray(Charsets.UTF_8)

    fun toPayload(signature: ByteArray): CheckinPayload = CheckinPayload(
        shortId = shortId.hex,
        proofs = proofs.map { ProofPayload(it.signal.wire, it.window, b64(it.token)) },
        deviceId = deviceId.toString().lowercase(),
        clientTimestamp = clientTimestampMillis,
        gps = gps,
        queued = queued,
        nonce = b64(nonceBytes),
        signature = b64(signature),
        selfie = selfieBytes?.let(::b64),
    )

    companion object {
        const val HEADER = "attendanz-checkin-v3"
        const val NONCE_BYTES = 16

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

@Serializable
data class ProofPayload(val signal: String, val window: Long, val token: String)

/** One check-in as sent in POST /checkins. */
@Serializable
data class CheckinPayload(
    @SerialName("short_id") val shortId: String,
    val proofs: List<ProofPayload>,
    @SerialName("device_id") val deviceId: String,
    @SerialName("client_timestamp") val clientTimestamp: Long,
    val gps: String? = null,
    val queued: Boolean,
    val nonce: String,
    val signature: String,
    /** A JPEG, base64, when the check-in needs one (ADR 0020). */
    val selfie: String? = null,
) {
    override fun toString(): String =
        "CheckinPayload(shortId=$shortId, queued=$queued, selfie=${if (selfie == null) "none" else "<hidden>"})"

    /** The signed fields, rebuilt from the wire form (as the server does). */
    fun fields(): CheckinFields {
        val d = Base64.getDecoder()
        return CheckinFields(
            shortId = ShortId.parse(shortId),
            proofs = proofs.map { Proof(Signal.fromWire(it.signal), it.window, d.decode(it.token)) },
            deviceId = UUID.fromString(deviceId),
            clientTimestampMillis = clientTimestamp,
            gps = gps,
            queued = queued,
            nonce = d.decode(nonce),
            selfie = selfie?.let(d::decode),
        )
    }

    fun signatureBytes(): ByteArray = Base64.getDecoder().decode(signature)
}

/** The server's verdict on one check-in. */
@Serializable
data class CheckinResult(
    val index: Int,
    val status: String,
    val reason: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("checkin_id") val checkinId: String? = null,
    val score: Int? = null,
    val offline: Boolean? = null,
) {
    val accepted: Boolean get() = status == "accepted"
    val pendingReview: Boolean get() = status == "pending_review"
    val rejected: Boolean get() = status == "rejected"
}
