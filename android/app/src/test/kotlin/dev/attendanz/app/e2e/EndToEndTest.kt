package dev.attendanz.app.e2e

import dev.attendanz.app.checkin.ApiTransport
import dev.attendanz.app.net.AttendanzApi
import dev.attendanz.app.net.BindDeviceBody
import dev.attendanz.app.net.EmailBody
import dev.attendanz.app.net.StartSessionBody
import dev.attendanz.app.net.Tokens
import dev.attendanz.app.net.VerifyCodeBody
import dev.attendanz.app.net.buildApi
import dev.attendanz.core.BroadcastSchedule
import dev.attendanz.core.CheckinAttempt
import dev.attendanz.core.CheckinQueue
import dev.attendanz.core.CheckinResult
import dev.attendanz.core.CheckinService
import dev.attendanz.core.CheckinSigner
import dev.attendanz.core.HeardAdvert
import dev.attendanz.core.QueuedCheckin
import dev.attendanz.core.ServerClock
import dev.attendanz.core.ShortId
import dev.attendanz.core.SyncSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import kotlin.random.Random

/**
 * Opt-in: the app's own client code against a live local backend (development settings,
 * console mailer). Skipped unless given a server:
 *
 *   ./gradlew :app:testDebugUnitTest --tests '*EndToEndTest' \
 *       -Pattendanz.e2e.url=http://127.0.0.1:8765/ -Pattendanz.e2e.log=/path/to/uvicorn.log
 *
 * A software key stands in for the Keystore (so the server flags the phone
 * device_attestation_missing: that flag, and only that flag, is expected). The student's
 * phone clock is deliberately 3 days wrong.
 */
class EndToEndTest {
    private val url: String? = System.getProperty("attendanz.e2e.url")
    private val log: String? = System.getProperty("attendanz.e2e.log")
    private val tag = Random.nextInt(1000, 9999)

    private inner class User(val email: String, wallClock: () -> Long = System::currentTimeMillis) {
        val clock = ServerClock(wallClock = wallClock)
        val tokens = Tokens(persist = {}, onSignedOut = {})
        val api: AttendanzApi = buildApi(url!!, tokens, clock) {}

        suspend fun signIn() {
            api.requestCode(EmailBody(email))
            val code = codeFromLog(email)
            val r = api.verifyCode(VerifyCodeBody(email, code, consent = true))
            assertEquals(r.errorBody()?.string(), 200, r.code())
            tokens.set(r.body()!!)
        }

        fun post(path: String, json: String): String {
            val req = Request.Builder().url(url + path)
                .header("Authorization", "Bearer ${tokens.access}")
                .post(json.toRequestBody("application/json".toMediaType()))
                .build()
            OkHttpClient().newCall(req).execute().use { r ->
                val body = r.body.string()
                check(r.isSuccessful) { "$path -> ${r.code}: $body" }
                return body
            }
        }
    }

    private suspend fun codeFromLog(email: String): String {
        val pattern = Regex("sign-in code for ${Regex.escape(email)}: (\\d{6})")
        repeat(50) {
            pattern.findAll(File(log!!).readText()).lastOrNull()?.let { return it.groupValues[1] }
            delay(100)
        }
        error("no code for $email in $log")
    }

    private class MemoryQueue : CheckinQueue {
        val items = mutableListOf<QueuedCheckin>()
        val results = mutableMapOf<String, CheckinResult>()

        override suspend fun add(item: QueuedCheckin) {
            items += item
        }

        override suspend fun pending() = items.toList()

        override suspend fun complete(id: String, result: CheckinResult) {
            items.removeAll { it.id == id }
            results[id] = result
        }
    }

    private fun softwareSigner(): Pair<CheckinSigner, ByteArray> {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val signer = CheckinSigner { msg ->
            Signature.getInstance("SHA256withECDSA").run {
                initSign(pair.private)
                update(msg)
                sign()
            }
        }
        return signer to pair.public.encoded
    }

    private suspend fun bindStudent(student: User): Pair<CheckinSigner, UUID> {
        val (signer, spki) = softwareSigner()
        student.api.deviceChallenge()
        val device = student.api.bindDevice(BindDeviceBody(Base64.getEncoder().encodeToString(spki), null))
        assertEquals(listOf("device_attestation_missing"), device.trustFlags)
        return signer to UUID.fromString(device.deviceId)
    }

    @Test
    fun repBroadcastsStudentsCheckInOnlineAndOffline() = runBlocking {
        assumeTrue("set -Pattendanz.e2e.url and -Pattendanz.e2e.log to run", url != null && log != null)
        val threeDays = 3L * 24 * 3600 * 1000
        // A class rep runs the session (staff sign-in is off for now). Made-up OAU-style
        // addresses; the department codes keep the three matric numbers apart.
        val rep = User("e2e.rep.aaa2026$tag@student.oauife.edu.ng")
        val online = User("a.online.bbb2026$tag@student.oauife.edu.ng") { System.currentTimeMillis() - threeDays }
        val offline = User("b.offline.ccc2026$tag@student.oauife.edu.ng") { System.currentTimeMillis() + threeDays }
        listOf(rep, online, offline).forEach { it.signIn() }

        val courseId = Regex("\"id\":\"([^\"]+)\"").find(rep.post("courses", """{"code":"e2e$tag","title":"End to end"}"""))!!
            .groupValues[1]
        rep.post(
            "courses/$courseId/enrolments",
            """{"students":[{"email":"${online.email}"},{"email":"${offline.email}"}]}""",
        )

        // Class rep's phone: start, then broadcast by server time, as BroadcastService does.
        val sent = rep.clock.wallMillis()
        val b = rep.api.startSession(StartSessionBody(courseId))
        rep.clock.observe(b.serverTimeMs, sent, rep.clock.wallMillis())
        val schedule = BroadcastSchedule(UUID.fromString(b.sessionId), ShortId.parse(b.shortId), Base64.getDecoder().decode(b.secret), rep.clock)
        val payload = schedule.current().payload

        // Student online. Its wrong clock was corrected by the Date headers of its calls.
        val (signer1, device1) = bindStudent(online)
        val heard1 = HeardAdvert.from(payload, -60, online.clock)!!
        val service1 = CheckinService({ device1 }, signer1, ApiTransport(online.api), MemoryQueue(), { true }, online.clock)
        val attempt = service1.checkIn(heard1, "E2E") as CheckinAttempt.Done
        assertEquals(b.sessionId, attempt.result.sessionId)
        assertEquals("pending_review", attempt.result.status) // only because of the software key

        // Student offline: signed as queued, synced later.
        val (signer2, device2) = bindStudent(offline)
        val heard2 = HeardAdvert.from(payload, -70, offline.clock)!!
        val queue = MemoryQueue()
        val service2 = CheckinService({ device2 }, signer2, ApiTransport(offline.api), queue, { false }, offline.clock)
        assertEquals(CheckinAttempt.Queued::class, service2.checkIn(heard2, "E2E")::class)
        delay(35_000) // back online only after the token's window has passed
        assertEquals(SyncSummary(sent = 1, remaining = 0), service2.sync())
        val synced = queue.results.values.single()
        assertEquals(b.sessionId, synced.sessionId)
        assertEquals("pending_review", synced.status)

        // The class rep sees both, each flagged for the software key and nothing else: no
        // stale token, no token mismatch, and no phone-clock mismatch for the late offline
        // one, although its phone clock is 3 days off (client_timestamp is corrected).
        val rows = rep.api.sessionCheckins(b.sessionId).sortedBy { it.email }
        assertEquals(listOf(online.email, offline.email).sorted(), rows.map { it.email })
        rows.forEach { assertEquals(it.email, listOf("device_attestation_missing"), it.flags) }
        assertEquals(listOf(false, true), rows.map { it.offline })

        rep.api.endSession(b.sessionId)
        assertEquals(emptyList<Any>(), rep.api.runningSessions().filter { it.sessionId == b.sessionId })
    }
}
