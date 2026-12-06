package dev.attendanz.app.checkin

import dev.attendanz.app.net.apiJson
import dev.attendanz.core.CheckinPayload
import dev.attendanz.core.ProofPayload
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The queue's handling of check-ins saved by an older version of the app. */
class RoomCheckinQueueTest {
    private class FakeDao : CheckinDao {
        val rows = LinkedHashMap<String, CheckinRecord>()

        override suspend fun upsert(record: CheckinRecord) {
            rows[record.id] = record
        }

        override suspend fun waiting() = rows.values.filter { it.waiting }.sortedBy { it.createdAtMillis }

        override fun waitingCount(): Flow<Int> = flowOf(rows.values.count { it.waiting })

        override suspend fun complete(id: String, status: String, reason: String?, sessionId: String?, at: Long) {
            rows[id] = rows.getValue(id).copy(
                payloadJson = null, status = status, reason = reason, sessionId = sessionId, completedAtMillis = at,
            )
        }

        override fun recent(): Flow<List<CheckinRecord>> = flowOf(rows.values.toList())

        override suspend fun pruneDone(before: Long) {}
    }

    private val v2Json = """{"short_id":"1a2b3c4d","window":5,"token":"AAAAAAAAAAAAAA==",
        "device_id":"9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3","client_timestamp":1,"signals":["ble"],
        "queued":true,"nonce":"AAAAAAAAAAAAAAAAAAAAAA==","signature":"AA=="}"""

    private val v3 = CheckinPayload(
        shortId = "1a2b3c4d",
        proofs = listOf(ProofPayload("ble", 5, "AAAAAAAAAAAAAA==")),
        deviceId = "9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3",
        clientTimestamp = 2,
        queued = true,
        nonce = "AAAAAAAAAAAAAAAAAAAAAA==",
        signature = "AA==",
    )

    @Test
    fun anOldFormatCheckinIsSetAsideAndDoesNotBlockTheOthers() = runBlocking {
        val dao = FakeDao()
        dao.upsert(CheckinRecord("old", "CSC 401", "1a2b3c4d", 1, v2Json))
        val queue = RoomCheckinQueue(dao) { 99 }
        queue.add(dev.attendanz.core.QueuedCheckin("new", v3, "CSC 401", 2))

        assertEquals(listOf("new"), queue.pending().map { it.id })
        val old = dao.rows.getValue("old")
        assertEquals(listOf("rejected", OUTDATED_FORMAT, null), listOf(old.status, old.reason, old.payloadJson))
        assertEquals(listOf("new"), dao.waiting().map { it.id }) // it will not be tried again
    }

    @Test
    fun aCheckinInTheCurrentFormatSurvivesTheRoundTrip() = runBlocking {
        val dao = FakeDao()
        val queue = RoomCheckinQueue(dao)
        queue.add(dev.attendanz.core.QueuedCheckin("a", v3, null, 1))
        assertEquals(v3, queue.pending().single().payload)
        assertEquals(apiJson.encodeToString(CheckinPayload.serializer(), v3), dao.rows.getValue("a").payloadJson)
    }
}
