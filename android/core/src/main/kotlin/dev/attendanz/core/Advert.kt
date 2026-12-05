package dev.attendanz.core

import java.nio.ByteBuffer

/**
 * Bluetooth advert payload v2 (docs/token-spec.md, section 3), carried as Manufacturer
 * Specific Data under [MANUFACTURER_ID]:
 *
 *   version (1) = 0x02 | short_id (4) | window low 16 bits (2) | token (10)  -> 17 bytes
 */
class Advert(val shortId: ShortId, val windowLow: Int, token: ByteArray) {
    private val tokenBytes = token.copyOf()
    val token: ByteArray get() = tokenBytes.copyOf()

    init {
        require(windowLow in 0 until WINDOW_LOW_MODULUS) { "window_low must fit in 16 bits" }
        require(token.size == Token.TOKEN_BYTES) { "token must be 10 bytes" }
    }

    fun encode(): ByteArray = ByteBuffer.allocate(BYTES)
        .put(VERSION.toByte())
        .putInt(shortId.value.toInt())
        .putShort(windowLow.toShort())
        .put(tokenBytes)
        .array()

    companion object {
        const val VERSION = 0x02
        const val BYTES = 17

        /** Bluetooth SIG test company id, until a real one is registered (ADR 0009). */
        const val MANUFACTURER_ID = 0xFFFF
        const val WINDOW_LOW_MODULUS = 1 shl 16

        fun forWindow(shortId: ShortId, window: Long, token: ByteArray): Advert {
            require(window >= 0) { "window must be non-negative" }
            return Advert(shortId, Math.floorMod(window, WINDOW_LOW_MODULUS.toLong()).toInt(), token)
        }

        /** Null if [payload] is not an Attendanz v2 advert. */
        fun decode(payload: ByteArray?): Advert? {
            if (payload == null || payload.size != BYTES || payload[0].toInt() != VERSION) return null
            val buf = ByteBuffer.wrap(payload, 1, BYTES - 1)
            val shortId = ShortId(buf.int.toLong() and 0xFFFF_FFFFL)
            val low = buf.short.toInt() and 0xFFFF
            val token = ByteArray(Token.TOKEN_BYTES).also { buf.get(it) }
            return Advert(shortId, low, token)
        }

        /**
         * The full window whose low 16 bits are [windowLow], nearest to [estimate] (the
         * listening phone's own guess). On a tie the smaller window wins; never negative.
         * Right while the phone's clock is within ~5.6 days of the truth.
         */
        fun recoverWindow(windowLow: Int, estimate: Long): Long {
            require(windowLow in 0 until WINDOW_LOW_MODULUS) { "window_low must fit in 16 bits" }
            val m = WINDOW_LOW_MODULUS.toLong()
            val base = estimate - Math.floorMod(estimate, m) + windowLow
            val best = listOf(base - m, base, base + m)
                .minWith(compareBy<Long>({ Math.abs(it - estimate) }, { it }))
            return maxOf(best, windowLow.toLong())
        }
    }
}
