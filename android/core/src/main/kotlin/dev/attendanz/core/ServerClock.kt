package dev.attendanz.core

/**
 * The phone's best estimate of server time: its own clock plus an offset learned from the
 * server (the start-session `server_time_ms`, or any response's Date header).
 *
 * Broadcasting phones must use it, or every token is wrong (threat model #5). Students'
 * phones use it for `client_timestamp` (ADR 0009).
 */
class ServerClock(
    initialOffsetMillis: Long = 0,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    var offsetMillis: Long = initialOffsetMillis
        private set

    fun nowMillis(): Long = wallClock() + offsetMillis

    /** The phone's own clock (time requests against this, then call [observe]). */
    fun wallMillis(): Long = wallClock()

    fun window(): Long = Token.windowAt(nowMillis())

    /**
     * Learn the offset from a server timestamp, taken to be the midpoint of the request.
     * [precisionMillis] is how coarse the server value is (1000 for a Date header, which is
     * truncated to whole seconds); half of it is added to centre the estimate.
     */
    fun observe(serverMillis: Long, sentAtMillis: Long, receivedAtMillis: Long, precisionMillis: Long = 0) {
        val midpoint = sentAtMillis + (receivedAtMillis - sentAtMillis) / 2
        offsetMillis = serverMillis + precisionMillis / 2 - midpoint
    }

    fun restore(offset: Long) {
        offsetMillis = offset
    }
}
