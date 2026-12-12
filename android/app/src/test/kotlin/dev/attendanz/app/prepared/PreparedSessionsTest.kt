package dev.attendanz.app.prepared

import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.PreparedDto
import dev.attendanz.app.net.ReportBody
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/** Prepared sessions on the phone (ADR 0018): download, offline start, report, clean-up. */
class PreparedSessionsTest {
    private class FakeDao : PreparedDao {
        val rows = LinkedHashMap<String, PreparedRecord>()

        override fun all(): Flow<List<PreparedRecord>> = flowOf(rows.values.toList())

        override suspend fun list() = rows.values.sortedBy { it.lectureStartsAtMillis }

        override suspend fun get(id: String) = rows[id]

        override suspend fun upsert(record: PreparedRecord) {
            rows[record.sessionId] = record
        }

        override suspend fun delete(id: String) {
            rows.remove(id)
        }

        override suspend fun clear() = rows.clear()
    }

    private class FakeRemote : PreparedRemote {
        var listed: List<PreparedDto> = emptyList()
        var failure: ApiException? = null
        val reports = mutableListOf<Pair<String, ReportBody>>()

        override suspend fun list(): List<PreparedDto> = failure?.let { throw it } ?: listed

        override suspend fun report(sessionId: String, body: ReportBody) {
            failure?.let { throw it }
            reports += sessionId to body
        }
    }

    /** "Encryption" that visibly changes the bytes, so a test notices a secret stored in the clear. */
    private object FlipSealer : Sealer {
        override fun encrypt(plain: ByteArray) = plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()

        override fun decrypt(data: ByteArray) = encrypt(data)
    }

    private val secret = ByteArray(32) { it.toByte() }
    private var now = HOUR * 9 // 09:00 server time, an hour before the lecture
    private val dao = FakeDao()
    private val remote = FakeRemote()
    private val sessions = PreparedSessions(dao, remote, FlipSealer) { now }

    private fun dto(id: String = "s1", lecture: String = "l1", startHour: Int = 10) = PreparedDto(
        sessionId = id,
        shortId = "0a0b0c0d",
        secret = Base64.getEncoder().encodeToString(secret),
        courseId = "c1",
        courseCode = "CSC401",
        courseTitle = "Compilers",
        lectureId = lecture,
        lectureStartsAt = java.time.Instant.ofEpochMilli(HOUR * startHour).toString(),
        lectureEndsAt = java.time.Instant.ofEpochMilli(HOUR * (startHour + 2)).toString(),
        venue = "LT1",
        maxSessionSeconds = 4 * 3600,
    )

    @Test
    fun downloadKeepsTheSecretEncrypted() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        val r = dao.rows.getValue("s1")
        assertFalse(r.secretEnc.contentEquals(secret))
        assertEquals(HOUR * 10, r.lectureStartsAtMillis)
        assertFalse(r.toString().contains("secret=[")) // never printed
        assertNull(sessions.local("s1")) // not started here: nothing to broadcast
    }

    @Test
    fun aDownloadReplacesWhatTheServerNoLongerListsButKeepsUnreportedStarts() = runBlocking {
        remote.listed = listOf(dto("old"), dto("kept", lecture = "l2"))
        sessions.download()
        sessions.start(dao.rows.getValue("kept"))
        remote.listed = listOf(dto("new", lecture = "l3"))
        sessions.download()
        assertEquals(setOf("new", "kept"), dao.rows.keys) // "old" is gone; "kept" still has to be reported
    }

    @Test
    fun theTimerStandsThroughDownloadsAndCanBeExtended() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        assertNull(sessions.extend("s1", 5 * MINUTE)) // not running here
        now = HOUR * 10
        sessions.start(dao.rows.getValue("s1"), lastsMillis = 5 * MINUTE)
        assertEquals(HOUR * 10 + 5 * MINUTE, dao.rows.getValue("s1").expiresAtMillis())
        sessions.download() // the server's own limit is four hours
        assertEquals(HOUR * 10 + 5 * MINUTE, dao.rows.getValue("s1").expiresAtMillis())
        assertEquals(HOUR * 10 + 10 * MINUTE, sessions.extend("s1", 5 * MINUTE))
        assertEquals(HOUR * 10 + 10 * MINUTE, dao.rows.getValue("s1").expiresAtMillis())
        sessions.end("s1")
        assertNull(sessions.extend("s1", 5 * MINUTE))
    }

    @Test
    fun startingNeedsTheLecturesWindow() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        now = HOUR * 9 + 44 * MINUTE // 16 minutes before 10:00
        assertNull(sessions.startable("l1"))
        assertEquals("Too early: you can start 15 minutes before the lecture.", sessions.problem(dao.rows.getValue("s1")))
        now = HOUR * 9 + 45 * MINUTE
        assertNotNull(sessions.startable("l1"))
        now = HOUR * 12 + 1
        assertNull(sessions.startable("l1"))
        assertNull(sessions.startable("another-lecture"))
    }

    @Test
    fun aStartedSessionCanBeBroadcastFromStorage() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        now = HOUR * 10
        val started = sessions.start(sessions.startable("l1")!!)
        assertEquals(HOUR * 10, started.startedAtMillis)
        assertNull(sessions.startable("l1")) // already started here
        val local = sessions.local("s1")!!
        assertArrayEquals(secret, local.secret)
        assertEquals(HOUR * 14, local.expiresAtMillis) // 4 hours after the start, as online
        assertEquals("0a0b0c0d", local.shortId)
    }

    @Test
    fun reportingTellsTheServerOnceAndKeepsWorkingOffline() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        now = HOUR * 10
        sessions.start(dao.rows.getValue("s1"))
        now = HOUR * 11
        sessions.end("s1")

        remote.failure = ApiException(null, "offline")
        try {
            sessions.report()
            fail("expected an offline failure")
        } catch (e: ApiException) {
            assertTrue(e.offline)
        }
        assertTrue(dao.rows.getValue("s1").reportPending) // nothing lost

        remote.failure = null
        sessions.report()
        val (id, body) = remote.reports.single()
        assertEquals("s1", id)
        assertEquals(java.time.Instant.ofEpochMilli(HOUR * 10).toString(), body.startedAt)
        assertEquals(java.time.Instant.ofEpochMilli(HOUR * 11).toString(), body.endedAt)
        assertFalse(dao.rows.getValue("s1").reportPending)
        sessions.report()
        assertEquals(1, remote.reports.size) // not twice
    }

    @Test
    fun aRefusedReportDropsTheRecord() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        sessions.start(dao.rows.getValue("s1"))
        remote.failure = ApiException(409, "that session was replaced after the timetable changed")
        sessions.report()
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun finishedLecturesAreCleanedUpButNeverBeforeTheServerIsTold() = runBlocking {
        remote.listed = listOf(dto("told", lecture = "l1"), dto("untold", lecture = "l2"), dto("unused", lecture = "l3"))
        sessions.download()
        now = HOUR * 10
        sessions.start(dao.rows.getValue("told"))
        sessions.start(dao.rows.getValue("untold"))
        sessions.report() // both reported...
        dao.upsert(dao.rows.getValue("untold").copy(startReported = false)) // ...but pretend one was not

        now = HOUR * 12 + 4 * HOUR + 1 // past the lecture's end and the longest session
        sessions.download()
        assertEquals(setOf("untold"), dao.rows.keys)
    }

    @Test
    fun signingOutRemovesEverything() = runBlocking {
        remote.listed = listOf(dto())
        sessions.download()
        sessions.clear()
        assertTrue(dao.rows.isEmpty())
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 3_600_000L
    }
}
