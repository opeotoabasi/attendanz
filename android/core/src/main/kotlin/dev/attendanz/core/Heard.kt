package dev.attendanz.core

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
