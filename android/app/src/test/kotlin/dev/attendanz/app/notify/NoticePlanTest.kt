package dev.attendanz.app.notify

import dev.attendanz.app.net.SessionDto
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class NoticePlanTest {
    private val now = 1_800_000_000_000L

    private fun session(id: String, minutesLeft: Int, myStatus: String? = null, shortId: String = "s$id") = SessionDto(
        sessionId = id,
        courseId = "c",
        courseCode = "EEE101",
        courseTitle = "Circuits",
        shortId = shortId,
        tier = "open",
        startedAt = "2027-01-15T08:00:00+00:00",
        expiresAt = java.time.Instant.ofEpochMilli(now + minutesLeft * 60_000L).toString(),
        myStatus = myStatus,
    )

    @Test
    fun `an open class the student is not in is shown once`() {
        val first = NoticePlan.make(listOf(session("a", 5)), emptySet(), emptySet(), appOpen = false, nowMillis = now)
        assertEquals(listOf("a"), first.show.map { it.sessionId })
        val again = NoticePlan.make(listOf(session("a", 5)), setOf("a"), emptySet(), appOpen = false, nowMillis = now)
        assertTrue(again.show.isEmpty() && again.cancel.isEmpty())
    }

    @Test
    fun `whoever started the class is already in it and gets none`() {
        val step = NoticePlan.make(listOf(session("a", 5, myStatus = "accepted")), emptySet(), emptySet(), false, now)
        assertTrue(step.show.isEmpty())
    }

    @Test
    fun `a notice goes when the student is in, or the class has closed`() {
        val in1 = NoticePlan.make(listOf(session("a", 5, myStatus = "pending_review")), setOf("a"), emptySet(), false, now)
        assertEquals(setOf("a"), in1.cancel)
        val closed = NoticePlan.make(listOf(session("b", 0)), setOf("b"), emptySet(), false, now)
        assertEquals(setOf("b"), closed.cancel)
        val gone = NoticePlan.make(emptyList(), setOf("c"), emptySet(), false, now)
        assertEquals(setOf("c"), gone.cancel)
    }

    @Test
    fun `a rejected check-in is not being in, so the notice stays`() {
        val step = NoticePlan.make(listOf(session("a", 5, myStatus = "rejected")), setOf("a"), emptySet(), false, now)
        assertTrue(step.show.isEmpty() && step.cancel.isEmpty())
    }

    @Test
    fun `a check-in saved on this phone to send later keeps the notice away`() {
        val step = NoticePlan.make(listOf(session("a", 5)), emptySet(), setOf("a"), false, now)
        assertTrue(step.show.isEmpty())
    }

    @Test
    fun `nothing is shown while the app is open, and what is up goes`() {
        val step = NoticePlan.make(listOf(session("a", 5), session("b", 5)), setOf("b"), emptySet(), appOpen = true, nowMillis = now)
        assertTrue(step.show.isEmpty())
        assertEquals(setOf("b"), step.cancel)
    }
}
