package dev.attendanz.core

/**
 * When the session of a planned lecture may be started: from 15 minutes before it begins
 * until it ends. The server enforces the same rule (`_check_lecture`); a phone starting a
 * prepared session with no internet applies it itself (ADR 0018).
 */
object LectureWindow {
    const val EARLY_START_MILLIS: Long = 15 * 60 * 1000

    /** Why the lecture cannot be started at [nowMillis] (server time), or null if it can. */
    fun problem(nowMillis: Long, startsAtMillis: Long, endsAtMillis: Long): String? = when {
        nowMillis < startsAtMillis - EARLY_START_MILLIS ->
            "Too early: you can start ${EARLY_START_MILLIS / 60_000} minutes before the lecture."
        nowMillis > endsAtMillis -> "That lecture is over."
        else -> null
    }
}
