package dev.attendanz.core

/**
 * Counts quick taps on one spot, for the hidden stats screen (ADR 0035): [needed] taps, each
 * no more than [gapMillis] after the one before. A slower tap starts the count again. This only
 * hides the way in; the server decides who may see anything.
 */
class TapSequence(private val needed: Int = 5, private val gapMillis: Long = 1_500) {
    private var count = 0
    private var last = Long.MIN_VALUE

    /** Call on every tap with the time in milliseconds. True on the tap that completes it. */
    fun tap(nowMillis: Long): Boolean {
        count = if (last != Long.MIN_VALUE && nowMillis - last <= gapMillis) count + 1 else 1
        last = nowMillis
        if (count < needed) return false
        count = 0
        last = Long.MIN_VALUE
        return true
    }
}
