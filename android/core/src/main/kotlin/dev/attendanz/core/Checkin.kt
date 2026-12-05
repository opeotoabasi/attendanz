package dev.attendanz.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Base64
import java.util.UUID

/** Room signals a check-in can carry. Wire names are the spec's. */
enum class Signal(val wire: String) {
    AUDIO("audio"),
    BLE("ble"),
    GPS("gps"),
    QR("qr"),
    ;

    companion object {
        fun fromWire(name: String): Signal =
            entries.firstOrNull { it.wire == name } ?: throw IllegalArgumentException("unknown signal $name")
    }
}

/** Everything the device key signs (docs/token-spec.md, section 4). */
class CheckinFields(
    val shortId: ShortId,
    val window: Long,
    token: ByteArray,
    val deviceId: UUID,
    val clientTimestampMillis: Long,
    val signals: Set<Signal>,
    val gps: String?,
    val queued: Boolean,
    nonce: ByteArray,
) {
    private val tokenBytes = token.copyOf()
    private val nonceBytes = nonce.copyOf()

    init {
        require(tokenBytes.size == Token.TOKEN_BYTES) { "token must be 10 bytes" }
        require(nonceBytes.size == NONCE_BYTES) { "nonce must be 16 bytes" }
        require((Signal.GPS in signals) == (gps != null)) { "gps given exactly when GPS is a signal" }
        require(window >= 0 && clientTimestampMillis >= 0)
    }

    /** The exact UTF-8 bytes that are signed. Must match the backend byte for byte. */
    fun canonicalMessage(): ByteArray = listOf(
        HEADER,
        "short_id=${shortId.hex}",
        "window=$window",
        "token=${b64(tokenBytes)}",
        "device_id=${deviceId.toString().lowercase()}",
        "client_timestamp=$clientTimestampMillis",
        "signals=${signals.map { it.wire }.sorted().joinToString(",")}",
        "gps=${gps ?: ""}",
        "queued=${if (queued) 1 else 0}",
        "nonce=${b64(nonceBytes)}",
    ).joinToString("\n").toByteArray(Charsets.UTF_8)

    fun toPayload(signature: ByteArray): CheckinPayload = CheckinPayload(
        shortId = shortId.hex,
        window = window,
        token = b64(tokenBytes),
        deviceId = deviceId.toString().lowercase(),
        clientTimestamp = clientTimestampMillis,
        signals = signals.map { it.wire }.sorted(),
        gps = gps,
        queued = queued,
        nonce = b64(nonceBytes),
        signature = b64(signature),
    )

    companion object {
        const val HEADER = "attendanz-checkin-v2"
        const val NONCE_BYTES = 16

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    }
}

/** One check-in as sent in POST /checkins. */
@Serializable
data class CheckinPayload(
    @SerialName("short_id") val shortId: String,
    val window: Long,
    val token: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("client_timestamp") val clientTimestamp: Long,
    val signals: List<String>,
    val gps: String? = null,
    val queued: Boolean,
    val nonce: String,
    val signature: String,
) {
    /** The signed fields, rebuilt from the wire form (as the server does). */
    fun fields(): CheckinFields {
        val d = Base64.getDecoder()
        return CheckinFields(
            shortId = ShortId.parse(shortId),
            window = window,
            token = d.decode(token),
            deviceId = UUID.fromString(deviceId),
            clientTimestampMillis = clientTimestamp,
            signals = signals.map(Signal::fromWire).toSet(),
            gps = gps,
            queued = queued,
            nonce = d.decode(nonce),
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
