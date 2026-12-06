package dev.attendanz.core

/** One signal's proof as heard: which signal, for which session, in which window. */
class HeardSignal(
    val signal: Signal,
    val shortId: ShortId,
    val window: Long,
    token: ByteArray,
    /** Server-time estimate of when it was heard. */
    val heardAtMillis: Long,
) {
    private val tokenBytes = token.copyOf()
    val token: ByteArray get() = tokenBytes.copyOf()

    fun proof(): Proof = Proof(signal, window, tokenBytes)

    companion object {
        /** A decoded sound frame: its window is recovered from the phone's clock, as for adverts. */
        fun fromSound(frame: SoundFrame, clock: ServerClock): HeardSignal {
            val now = clock.nowMillis()
            val window = Advert.recoverWindow(frame.windowLow, Token.windowAt(now))
            return HeardSignal(Signal.AUDIO, frame.shortId, window, frame.token, now)
        }

        fun fromQr(qr: QrContent, clock: ServerClock): HeardSignal =
            HeardSignal(Signal.QR, qr.shortId, qr.window, qr.token, clock.nowMillis())
    }
}

/** One Attendanz advert heard by the scanner, with its full window recovered. */
class HeardAdvert(
    val shortId: ShortId,
    val window: Long,
    token: ByteArray,
    val rssi: Int,
    /** Server-time estimate of when it was heard. */
    val heardAtMillis: Long,
) {
    private val tokenBytes = token.copyOf()
    val token: ByteArray get() = tokenBytes.copyOf()

    fun toSignal(): HeardSignal = HeardSignal(Signal.BLE, shortId, window, tokenBytes, heardAtMillis)

    companion object {
        /** Decode a Manufacturer Specific Data payload; null if it is not ours. */
        fun from(payload: ByteArray?, rssi: Int, clock: ServerClock): HeardAdvert? {
            val advert = Advert.decode(payload) ?: return null
            val now = clock.nowMillis()
            val window = Advert.recoverWindow(advert.windowLow, Token.windowAt(now))
            return HeardAdvert(advert.shortId, window, advert.token, rssi, now)
        }
    }
}

/**
 * Collects adverts while the student's scan runs and says which sessions are in range.
 * One entry per session: its newest advert (stronger signal wins within a window).
 */
class AdvertCollector(private val maxAgeMillis: Long = 20_000) {
    private val latest = LinkedHashMap<ShortId, HeardAdvert>()

    @Synchronized
    fun add(advert: HeardAdvert) {
        val old = latest[advert.shortId]
        if (old == null || advert.window > old.window ||
            (advert.window == old.window && advert.rssi > old.rssi) ||
            advert.heardAtMillis - old.heardAtMillis > Token.WINDOW_MILLIS
        ) {
            latest[advert.shortId] = advert
        }
    }

    /**
     * Sessions heard recently, strongest first. If [known] is given (the student's live
     * sessions, when online), adverts from other sessions are left out.
     */
    @Synchronized
    fun inRange(nowMillis: Long, known: Set<ShortId>? = null): List<HeardAdvert> =
        latest.values
            .filter { nowMillis - it.heardAtMillis <= maxAgeMillis }
            .filter { known == null || it.shortId in known }
            .sortedByDescending { it.rssi }

    @Synchronized
    fun clear() = latest.clear()
}
