package dev.attendanz.core

import java.nio.ByteBuffer
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Rotating session tokens, one per signal (docs/token-spec.md, section 2).
 *
 * token = HMAC-SHA256(session_secret, label || session_id (16 bytes) || window (uint64 BE))
 *         truncated to the signal's size; the label is empty for Bluetooth, "audio" or "qr".
 */
object Token {
    const val WINDOW_SECONDS = 15L
    const val WINDOW_MILLIS = WINDOW_SECONDS * 1000
    const val TOKEN_BYTES = 10
    const val SECRET_BYTES = 32

    fun windowAt(unixMillis: Long): Long =
        Math.floorDiv(Math.floorDiv(unixMillis, 1000L), WINDOW_SECONDS)

    /** Unix milliseconds at which [window] starts. */
    fun windowStartMillis(window: Long): Long = window * WINDOW_MILLIS

    fun derive(secret: ByteArray, sessionId: UUID, window: Long, signal: Signal = Signal.BLE): ByteArray {
        require(secret.size == SECRET_BYTES) { "session secret must be 32 bytes" }
        require(window >= 0) { "window must be non-negative" }
        val msg = ByteBuffer.allocate(signal.label.size + 24)
            .put(signal.label)
            .putLong(sessionId.mostSignificantBits)
            .putLong(sessionId.leastSignificantBits)
            .putLong(window)
            .array()
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return mac.doFinal(msg).copyOf(signal.tokenBytes)
    }
}
