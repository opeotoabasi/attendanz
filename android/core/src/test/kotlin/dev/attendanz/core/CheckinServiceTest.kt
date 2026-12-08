package dev.attendanz.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

class CheckinServiceTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val device = UUID.fromString("9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3")
    private var online = true
    private val clock = ServerClock { 1_764_752_403_250L }
    private val heard = HeardAdvert(ShortId(0x1A2B3C4DL), 117_650_160, ByteArray(10) { 1 }, -60, 0)

    private val signer = CheckinSigner { msg ->
        Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(msg)
            sign()
        }
    }

    private class FakeQueue : CheckinQueue {
        val items = mutableListOf<QueuedCheckin>()
        val done = mutableMapOf<String, CheckinResult>()
        val sent = mutableListOf<QueuedCheckin>()

        override suspend fun add(item: QueuedCheckin) {
            items += item
        }

        override suspend fun pending() = items.toList()

        override suspend fun complete(id: String, result: CheckinResult) {
            items.removeAll { it.id == id }
            done[id] = result
        }

        override suspend fun recordSent(item: QueuedCheckin, result: CheckinResult) {
            sent += item
            done[item.id] = result
        }
    }

    private class FakeServer : CheckinTransport {
        var reachable = true
        var failWith: Int? = null
        var answerAfterMillis = 0L
        val received = mutableListOf<List<CheckinPayload>>()

        override suspend fun send(items: List<CheckinPayload>): List<CheckinResult> {
            if (!reachable) throw Unreachable()
            delay(answerAfterMillis)
            failWith?.let { throw ServerRefused(it, "boom") }
            received += items
            return items.indices.map { CheckinResult(index = it, status = "accepted") }
        }
    }

    private val queue = FakeQueue()
    private val server = FakeServer()
    private var ids = 0

    private fun service(bound: Boolean = true) = CheckinService(
        deviceId = { if (bound) device else null },
        signer = signer,
        transport = server,
        queue = queue,
        isOnline = { online },
        clock = clock,
        newId = { "q${ids++}" },
    )

    private fun verifies(p: CheckinPayload): Boolean = Signature.getInstance("SHA256withECDSA").run {
        initVerify(keys.public)
        update(p.fields().canonicalMessage())
        verify(p.signatureBytes())
    }

    @Test
    fun everySignalHeardBecomesAProofInOneSignedCheckin() = runTest {
        val sound = HeardSignal(Signal.AUDIO, ShortId(0x1A2B3C4DL), 117_650_161, ByteArray(6) { 2 }, 0)
        val attempt = service().checkIn(listOf(heard.toSignal(), sound))
        assertTrue(attempt is CheckinAttempt.Done)
        val sent = server.received.single().single()
        assertEquals(listOf("audio", "ble"), sent.proofs.map { it.signal })
        assertEquals(listOf(117_650_161L, 117_650_160L), sent.proofs.map { it.window })
        assertTrue(verifies(sent))
    }

    @Test
    fun signalsFromDifferentSessionsAreRefused() = runTest {
        val other = HeardSignal(Signal.QR, ShortId(5), 117_650_160, ByteArray(10), 0)
        val e = runCatching { service().checkIn(listOf(heard.toSignal(), other)) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(server.received.isEmpty())
    }

    @Test
    fun onlineCheckinIsSignedAndSent() = runTest {
        val attempt = service().checkIn(heard)
        assertTrue(attempt is CheckinAttempt.Done)
        val sent = server.received.single().single()
        assertFalse(sent.queued)
        assertEquals("1a2b3c4d", sent.shortId)
        assertEquals(listOf(ProofPayload("ble", 117_650_160L, "AQEBAQEBAQEBAQ==")), sent.proofs)
        assertEquals(1_764_752_403_250L, sent.clientTimestamp)
        assertTrue(verifies(sent))
        assertEquals("kept for the student's history", sent, queue.sent.single().payload)
        assertTrue(queue.items.isEmpty())
    }

    @Test
    fun offlineCheckinIsMarkedQueuedAndStored() = runTest {
        online = false
        val attempt = service().checkIn(heard, "CSC 401")
        assertEquals(CheckinAttempt.Queued("q0"), attempt)
        val item = queue.items.single()
        assertTrue(item.payload.queued)
        assertEquals("CSC 401", item.label)
        assertTrue(verifies(item.payload))
        assertTrue(server.received.isEmpty())
    }

    @Test
    fun failedSendIsQueuedWithoutResigning() = runTest {
        server.reachable = false
        val attempt = service().checkIn(heard)
        assertEquals(CheckinAttempt.QueuedAfterFailure("q0"), attempt)
        assertFalse(queue.items.single().payload.queued) // as signed
    }

    @Test
    fun serverErrorIsQueuedButClientErrorSurfaces() = runTest {
        server.failWith = 503
        assertTrue(service().checkIn(heard) is CheckinAttempt.QueuedAfterFailure)
        server.failWith = 401
        var thrown: ServerRefused? = null
        try {
            service().checkIn(heard)
        } catch (e: ServerRefused) {
            thrown = e
        }
        assertEquals(401, thrown?.code)
    }

    @Test
    fun unboundPhoneCannotCheckIn() = runTest {
        assertEquals(CheckinAttempt.NotBound, service(bound = false).checkIn(heard))
    }

    @Test
    fun noncesAreFresh() = runTest {
        service().checkIn(heard)
        service().checkIn(heard)
        val (a, b) = server.received.flatten()
        assertTrue(a.nonce != b.nonce)
    }

    @Test
    fun syncSendsInBatchesAndCompletes() = runTest {
        online = false
        val s = service()
        repeat(5) { s.checkIn(heard) }
        online = true
        val summary = s.sync(batchSize = 2)
        assertEquals(SyncSummary(sent = 5, remaining = 0), summary)
        assertEquals(listOf(2, 2, 1), server.received.map { it.size })
        assertTrue(queue.items.isEmpty())
        assertEquals(5, queue.done.size)
    }

    @Test
    fun syncStopsWhenOffline() = runTest {
        online = false
        val s = service()
        repeat(3) { s.checkIn(heard) }
        server.reachable = false
        assertEquals(SyncSummary(0, 3, "offline"), s.sync())
        assertEquals(3, queue.items.size)
    }

    @Test
    fun signingCancelledLeavesNothingBehind() = runTest {
        val s = CheckinService({ device }, { throw SigningCancelled() }, server, queue, { true }, clock)
        var cancelled = false
        try {
            s.checkIn(heard)
        } catch (e: SigningCancelled) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertTrue(queue.items.isEmpty() && server.received.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class) // currentTime: the virtual clock
    @Test
    fun slowServerMeansSavedAndSentLaterWithinTheTimeout() = runTest {
        server.answerAfterMillis = 60_000 // a weak connection
        val attempt = service().checkIn(heard)
        assertEquals(CheckinAttempt.QueuedAfterFailure("q0"), attempt)
        assertEquals(ANSWER_TIMEOUT_MILLIS, currentTime) // the student waited 8 s, not 60
        // Signed while online, so not marked queued; the server judges its freshness.
        assertFalse(queue.items.single().payload.queued)

        server.answerAfterMillis = 0
        assertEquals(SyncSummary(sent = 1, remaining = 0), service().sync())
    }

    @Test
    fun slowButInTimeAnswerIsUsed() = runTest {
        server.answerAfterMillis = ANSWER_TIMEOUT_MILLIS - 1_000
        assertTrue(service().checkIn(heard) is CheckinAttempt.Done)
        assertTrue(queue.items.isEmpty())
    }

    @Test
    fun aSelfieTravelsWithTheCheckinAndIsSigned() = runTest {
        val photo = byteArrayOf(-1, -40, -1, 1, 2, 3, -1, -39)
        val attempt = service().checkIn(listOf(heard.toSignal()), "CSC 401", selfie = photo)
        assertTrue(attempt is CheckinAttempt.Done)
        val sent = server.received.single().single()
        assertArrayEquals(photo, java.util.Base64.getDecoder().decode(sent.selfie))
        assertTrue(verifies(sent))
        assertTrue(String(sent.fields().canonicalMessage()).lines().last().startsWith("selfie="))
        // Swapping the photo afterwards breaks the signature.
        assertFalse(verifies(sent.copy(selfie = java.util.Base64.getEncoder().encodeToString(byteArrayOf(9)))))
        assertTrue("photo stays out of logs", "-1" !in sent.toString() && sent.selfie!! !in sent.toString())
    }
}
