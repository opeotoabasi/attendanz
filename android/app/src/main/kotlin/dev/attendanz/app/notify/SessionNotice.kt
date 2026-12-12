package dev.attendanz.app.notify

import dev.attendanz.app.ui.millisClock

/** A class has opened, as the server's message says it (backend notifier.py). */
data class SessionNotice(val sessionId: String, val courseCode: String, val courseTitle: String, val closesAtMillis: Long) {
    val title: String get() = "${courseCode.uppercase()} is open"
    val text: String get() = "$courseTitle. Check in before ${millisClock(closesAtMillis)}."

    /** One notification for each session; a repeat replaces it. */
    val id: Int get() = sessionId.hashCode()

    companion object {
        /** Null if it is some other message, or it arrived after the session closed. */
        fun from(data: Map<String, String>, nowMillis: Long): SessionNotice? {
            if (data["type"] != "session_open") return null
            val closes = data["closes_at_ms"]?.toLongOrNull() ?: return null
            if (closes <= nowMillis) return null
            return SessionNotice(
                sessionId = data["session_id"] ?: return null,
                courseCode = data["course_code"] ?: return null,
                courseTitle = data["course_title"].orEmpty(),
                closesAtMillis = closes,
            )
        }
    }
}
