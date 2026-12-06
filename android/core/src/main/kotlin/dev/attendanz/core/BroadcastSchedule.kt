package dev.attendanz.core

import java.util.UUID

/** What the broadcasting phone advertises, plays and shows right now, and until when. */
class BroadcastFrame(
    val window: Long,
    val advert: Advert,
    val sound: SoundFrame,
    val qr: QrContent,
    val validUntilMillis: Long,
) {
    val payload: ByteArray get() = advert.encode()
}

/**
 * Turns a session's secret into the advert, sound and QR for each 15-second window, by server time.
 * Never logs or exposes the secret.
 */
class BroadcastSchedule(
    private val sessionId: UUID,
    private val shortId: ShortId,
    secret: ByteArray,
    private val clock: ServerClock,
) {
    private val secret = secret.copyOf()

    init {
        require(secret.size == Token.SECRET_BYTES) { "session secret must be 32 bytes" }
    }

    fun frameAt(serverMillis: Long): BroadcastFrame {
        val window = Token.windowAt(serverMillis)
        return BroadcastFrame(
            window,
            Advert.forWindow(shortId, window, Token.derive(secret, sessionId, window)),
            SoundFrame.forWindow(shortId, window, Token.derive(secret, sessionId, window, Signal.AUDIO)),
            QrContent(shortId, window, Token.derive(secret, sessionId, window, Signal.QR)),
            Token.windowStartMillis(window + 1),
        )
    }

    fun current(): BroadcastFrame = frameAt(clock.nowMillis())

    /** Milliseconds of wall time to wait before the advert must change. */
    fun millisUntilNextFrame(): Long = Token.windowStartMillis(clock.window() + 1) - clock.nowMillis()
}
