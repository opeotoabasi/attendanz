package dev.attendanz.core

import java.nio.ByteBuffer

/**
 * The data inside the sound token (docs/token-spec.md, section 4), 13 bytes:
 *
 *   version (1) = 0x01 | short_id (4) | window low 16 bits (2) | audio token (6)
 *
 * How these bytes become sound is the modem's job ([SoundModem]); only these bytes are part
 * of the server contract.
 */
class SoundFrame(val shortId: ShortId, val windowLow: Int, token: ByteArray) {
    private val tokenBytes = token.copyOf()
    val token: ByteArray get() = tokenBytes.copyOf()

    init {
        require(windowLow in 0 until Advert.WINDOW_LOW_MODULUS) { "window_low must fit in 16 bits" }
        require(tokenBytes.size == Signal.AUDIO.tokenBytes) { "audio token must be 6 bytes" }
    }

    fun encode(): ByteArray = ByteBuffer.allocate(BYTES)
        .put(VERSION.toByte())
        .putInt(shortId.value.toInt())
        .putShort(windowLow.toShort())
        .put(tokenBytes)
        .array()

    companion object {
        const val VERSION = 0x01
        const val BYTES = 13

        fun forWindow(shortId: ShortId, window: Long, token: ByteArray): SoundFrame {
            require(window >= 0) { "window must be non-negative" }
            return SoundFrame(shortId, Math.floorMod(window, Advert.WINDOW_LOW_MODULUS.toLong()).toInt(), token)
        }

        /** Null if [data] is not an Attendanz sound frame. */
        fun decode(data: ByteArray?): SoundFrame? {
            if (data == null || data.size != BYTES || data[0].toInt() != VERSION) return null
            val buf = ByteBuffer.wrap(data, 1, BYTES - 1)
            val shortId = ShortId(buf.int.toLong() and 0xFFFF_FFFFL)
            val low = buf.short.toInt() and 0xFFFF
            val token = ByteArray(Signal.AUDIO.tokenBytes).also { buf.get(it) }
            return SoundFrame(shortId, low, token)
        }
    }
}

/**
 * The text inside the live QR code (docs/token-spec.md, section 5):
 * `ATZ1:<short_id hex>:<window>:<qr token, base64url without padding>`.
 */
class QrContent(val shortId: ShortId, val window: Long, token: ByteArray) {
    private val tokenBytes = token.copyOf()
    val token: ByteArray get() = tokenBytes.copyOf()

    init {
        require(window >= 0) { "window must be non-negative" }
        require(tokenBytes.size == Signal.QR.tokenBytes) { "qr token must be 10 bytes" }
    }

    fun text(): String =
        "$PREFIX:${shortId.hex}:$window:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)

    companion object {
        const val PREFIX = "ATZ1"
        private val PATTERN = Regex("^ATZ1:([0-9a-f]{8}):([0-9]{1,18}):([A-Za-z0-9_-]{14})$")

        /** Null for any text that is not exactly an Attendanz QR code. */
        fun parse(text: String): QrContent? {
            val m = PATTERN.matchEntire(text) ?: return null
            val token = runCatching { java.util.Base64.getUrlDecoder().decode(m.groupValues[3]) }.getOrNull()
            if (token == null || token.size != Signal.QR.tokenBytes) return null
            return QrContent(ShortId.parse(m.groupValues[1]), m.groupValues[2].toLong(), token)
        }
    }
}
