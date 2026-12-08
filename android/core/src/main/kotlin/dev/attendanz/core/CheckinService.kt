package dev.attendanz.core

import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.util.UUID

/** Signs with the hardware key after the student's biometric (Android: BiometricPrompt). */
fun interface CheckinSigner {
    /**
     * Throws [SigningCancelled] if the student backs out, [KeyInvalidated] if the key was
     * wiped (fingerprints changed) and the phone must be bound again.
     */
    suspend fun sign(message: ByteArray): ByteArray
}

class SigningCancelled(message: String = "signing cancelled") : Exception(message)

class KeyInvalidated : Exception("the signing key was invalidated; bind this phone again")

/** Sends check-ins to the server. */
fun interface CheckinTransport {
    /** Throws [Unreachable] when the server cannot be reached; other failures as [ServerRefused]. */
    suspend fun send(items: List<CheckinPayload>): List<CheckinResult>
}

class Unreachable(cause: Throwable? = null) : Exception("server unreachable", cause)

class ServerRefused(val code: Int, message: String) : Exception(message)

/** A signed check-in waiting for the network. */
data class QueuedCheckin(val id: String, val payload: CheckinPayload, val label: String?, val createdAtMillis: Long)

/** The offline queue (Android: Room). */
interface CheckinQueue {
    suspend fun add(item: QueuedCheckin)

    suspend fun pending(): List<QueuedCheckin>

    /** The server has judged [id]: drop it from the queue and keep the result for display. */
    suspend fun complete(id: String, result: CheckinResult)

    /** A check-in sent straight away (never queued), kept for display. */
    suspend fun recordSent(item: QueuedCheckin, result: CheckinResult) {}
}

sealed interface CheckinAttempt {
    data class Done(val result: CheckinResult) : CheckinAttempt

    /** Offline: signed and stored; it is sent when the network returns. */
    data class Queued(val id: String) : CheckinAttempt

    /** Looked online, but the send failed: stored and sent later (it may go to review). */
    data class QueuedAfterFailure(val id: String) : CheckinAttempt

    data object NotBound : CheckinAttempt
}

data class SyncSummary(val sent: Int, val remaining: Int, val error: String? = null)

/**
 * The student's check-in, start to finish, with no Android code:
 * heard signals -> signed fields -> sign (biometric) -> send, or queue if offline.
 */
class CheckinService(
    private val deviceId: suspend () -> UUID?,
    private val signer: CheckinSigner,
    private val transport: CheckinTransport,
    private val queue: CheckinQueue,
    private val isOnline: () -> Boolean,
    private val clock: ServerClock,
    private val random: SecureRandom = SecureRandom(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /**
     * How long a student waits for the server before the check-in is saved and sent later.
     * On a weak connection that is better than a minute of spinning; the background sync
     * then retries with patient timeouts.
     */
    private val answerTimeoutMillis: Long = ANSWER_TIMEOUT_MILLIS,
) {
    /** Check in with a Bluetooth advert alone. */
    suspend fun checkIn(heard: HeardAdvert, label: String? = null): CheckinAttempt =
        checkIn(listOf(heard.toSignal()), label)

    /**
     * Check in to the session behind [heard], with a proof for every signal heard (at most
     * one per signal, all for the same session). `queued` is decided before signing, because
     * it is signed: offline now means queued.
     */
    suspend fun checkIn(
        heard: List<HeardSignal>,
        label: String? = null,
        selfie: ByteArray? = null,
    ): CheckinAttempt {
        require(heard.isNotEmpty()) { "nothing was heard" }
        require(heard.map { it.shortId }.toSet().size == 1) { "signals from different sessions" }
        val device = deviceId() ?: return CheckinAttempt.NotBound
        val online = isOnline()
        val fields = CheckinFields(
            shortId = heard.first().shortId,
            proofs = heard.map(HeardSignal::proof),
            deviceId = device,
            clientTimestampMillis = clock.nowMillis(),
            gps = null,
            queued = !online,
            nonce = ByteArray(CheckinFields.NONCE_BYTES).also(random::nextBytes),
            selfie = selfie,
        )
        val payload = fields.toPayload(signer.sign(fields.canonicalMessage()))
        val item = QueuedCheckin(newId(), payload, label, clock.nowMillis())
        if (!online) {
            queue.add(item)
            return CheckinAttempt.Queued(item.id)
        }
        return try {
            // If the server got it but the answer was too slow, the later sync is told
            // "replayed_nonce", which the app shows as "received earlier".
            val result = withTimeoutOrNull(answerTimeoutMillis) { transport.send(listOf(payload)).single() }
                ?: throw Unreachable()
            queue.recordSent(item, result)
            CheckinAttempt.Done(result)
        } catch (e: Unreachable) {
            queue.add(item)
            CheckinAttempt.QueuedAfterFailure(item.id)
        } catch (e: ServerRefused) {
            if (e.code < 500) throw e // e.g. signed out: the caller must act
            queue.add(item)
            CheckinAttempt.QueuedAfterFailure(item.id)
        }
    }

    /**
     * Send everything in the queue, in batches (small, as a selfie is a couple of hundred
     * kilobytes). Stops at the first network failure.
     */
    suspend fun sync(batchSize: Int = 10): SyncSummary {
        val pending = queue.pending()
        var sent = 0
        for (batch in pending.chunked(batchSize)) {
            val results = try {
                transport.send(batch.map { it.payload })
            } catch (e: Unreachable) {
                return SyncSummary(sent, pending.size - sent, "offline")
            } catch (e: ServerRefused) {
                return SyncSummary(sent, pending.size - sent, "server error ${e.code}")
            }
            for (result in results) {
                queue.complete(batch[result.index].id, result)
            }
            sent += batch.size
        }
        return SyncSummary(sent, 0)
    }
}

/** See [CheckinService]'s answerTimeoutMillis. */
const val ANSWER_TIMEOUT_MILLIS = 8_000L
