package dev.attendanz.app.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The message as backend/src/attendanz/notifier.py builds it. */
class SessionNoticeTest {
    private val closes = java.time.Instant.parse("2026-12-12T09:14:00Z").toEpochMilli()
    private val data = mapOf(
        "type" to "session_open", "session_id" to "s-1", "course_code" to "eee101",
        "course_title" to "Circuits", "closes_at_ms" to closes.toString(),
    )

    @Test
    fun saysWhatIsOpenAndUntilWhen() {
        val n = SessionNotice.from(data, closes - 1)!!
        assertEquals("EEE101 is open", n.title)
        assertEquals("Circuits. Check in before 10:14.", n.text)
    }

    @Test
    fun ignoresWhatIsLateOrNotANotice() {
        assertNull(SessionNotice.from(data, closes))
        assertNull(SessionNotice.from(data + ("type" to "other"), 0))
        assertNull(SessionNotice.from(data - "course_code", 0))
        assertNull(SessionNotice.from(emptyMap(), 0))
    }
}
