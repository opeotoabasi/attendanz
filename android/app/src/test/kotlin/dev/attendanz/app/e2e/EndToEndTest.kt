package dev.attendanz.app.e2e

import dev.attendanz.app.checkin.ApiTransport
import dev.attendanz.app.net.AttendanzApi
import dev.attendanz.app.net.BindDeviceBody
import dev.attendanz.app.net.JoinBody
import dev.attendanz.app.net.MarkBody
import dev.attendanz.app.net.OpenKeyBody
import dev.attendanz.app.net.ClaimBody
import dev.attendanz.app.net.CourseBody
import dev.attendanz.app.net.EmailBody
import dev.attendanz.app.net.ExtraLectureBody
import dev.attendanz.app.net.ReportBody
import dev.attendanz.app.net.ExtendBody
import dev.attendanz.app.net.StartSessionBody
import dev.attendanz.app.net.StudentEmail
import dev.attendanz.app.net.StudentsBody
import dev.attendanz.app.net.Tokens
import dev.attendanz.app.net.VerifyCodeBody
import dev.attendanz.app.net.buildApi
import dev.attendanz.app.ui.LAGOS
import dev.attendanz.app.ui.todayInLagos
import dev.attendanz.core.BroadcastSchedule
import dev.attendanz.core.CheckinAttempt
import dev.attendanz.core.CheckinQueue
import dev.attendanz.core.CheckinResult
import dev.attendanz.core.CheckinService
import dev.attendanz.core.CheckinSigner
import dev.attendanz.core.HeardAdvert
import dev.attendanz.core.HeardSignal
import dev.attendanz.core.QueuedCheckin
import dev.attendanz.core.ServerClock
import dev.attendanz.core.ShortId
import dev.attendanz.core.SyncSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import dev.attendanz.app.net.DecisionBody
import dev.attendanz.app.net.PhotoBody
import dev.attendanz.app.net.VerdictBody
import dev.attendanz.app.net.download
import dev.attendanz.core.Selfies
import org.junit.Assert.assertArrayEquals
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.LocalTime
import java.util.Base64
import java.util.UUID
import kotlin.random.Random

/**
 * Opt-in: the app's own client code against a live local backend (development settings,
 * console mailer). Skipped unless given a server, its log (for sign-in codes) and the backend
 * folder (to issue a rep code with scripts/rep_codes.py, on the same database):
 *
 *   ./gradlew :app:testDebugUnitTest --tests '*EndToEndTest' \
 *       -Pattendanz.e2e.url=http://127.0.0.1:8765/ -Pattendanz.e2e.log=/path/to/uvicorn.log \
 *       -Pattendanz.e2e.backend=/path/to/backend
 *
 * A software key stands in for the Keystore (so the server flags the phone
 * device_attestation_missing: that flag, and only that flag, is expected). The student's
 * phone clock is deliberately 3 days wrong.
 */
class EndToEndTest {
    private val url: String? = System.getProperty("attendanz.e2e.url")
    private val log: String? = System.getProperty("attendanz.e2e.log")
    private val backend: String? = System.getProperty("attendanz.e2e.backend")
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

    /** Issues a rep code the way the admin does (backend/scripts/rep_codes.py). */
    private fun issueRepCode(cls: String): String {
        val process = ProcessBuilder("uv", "run", "python", "scripts/rep_codes.py", "issue", cls)
            .directory(File(backend!!))
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "rep_codes.py failed" }
        return out.lines()[1].split(",")[1]
    }

    /** The server checks only that it starts and ends like a JPEG. */
    private fun fakeJpeg(name: String): ByteArray =
        byteArrayOf(-1, -40, -1, -32) + name.toByteArray() + byteArrayOf(-1, -39)

    @Test
    fun repBroadcastsStudentsCheckInOnlineAndOffline() = runBlocking {
        assumeTrue(
            "set -Pattendanz.e2e.url, -Pattendanz.e2e.log and -Pattendanz.e2e.backend to run",
            url != null && log != null && backend != null,
        )
        val threeDays = 3L * 24 * 3600 * 1000
        // Made-up OAU-style addresses. The rep and the online student are in class AAA/2026;
        // the offline student is a carry-over from class CCC/2026.
        val rep = User("e2e.rep.aaa2026${tag}0@student.oauife.edu.ng")
        val online = User("a.online.aaa2026${tag}1@student.oauife.edu.ng") { System.currentTimeMillis() - threeDays }
        val offline = User("b.offline.ccc2026${tag}2@student.oauife.edu.ng") { System.currentTimeMillis() + threeDays }
        listOf(rep, online, offline).forEach { it.signIn() }

        // The admin gives the rep a code; the rep claims the class and sets up a course.
        val klass = rep.api.claimClass(ClaimBody(issueRepCode("AAA/2026")))
        assertEquals("AAA", klass.dept)
        assertEquals(klass.id, online.api.myClass().body()!!.id) // joined automatically
        val course = rep.api.createCourse(klass.id, CourseBody("E2E$tag", "End to end"))
        val added = rep.api.addCourseStudents(course.id, StudentsBody(listOf(StudentEmail(offline.email))))
        assertEquals(1, added.added)
        assertEquals(true, online.api.courses().single { it.id == course.id }.takes)
        assertEquals(true, offline.api.courses().single { it.id == course.id }.takes)
        val students = rep.api.courseStudents(course.id).map { it.email }.filter { "2026$tag" in it }
        assertEquals(setOf(rep.email, online.email, offline.email), students.toSet())

        // A lecture going on now (unless it is too close to midnight in Lagos): the rep starts
        // the session from it. Otherwise an unscheduled session.
        val nowLagos = LocalTime.now(LAGOS)
        val lecture = if (nowLagos.isAfter(LocalTime.of(0, 5)) && nowLagos.isBefore(LocalTime.of(23, 30))) {
            val start = nowLagos.minusMinutes(1).withSecond(0).withNano(0)
            rep.api.addExtraLecture(course.id, ExtraLectureBody(todayInLagos().toString(), start.toString(), "23:59"))
        } else {
            null
        }
        if (lecture != null) {
            val seen = offline.api.lectures().single { it.id == lecture.id }
            assertEquals(true, seen.takes)
            assertEquals(false, seen.runs)
        }

        // The rep's phone has downloaded the session made ahead for this lecture (ADR 0018);
        // starting the lecture online then uses that same session.
        val prepared = lecture?.let { l -> rep.api.preparedSessions().single { it.lectureId == l.id } }

        // Class rep's phone: start, then broadcast by server time, as BroadcastService does.
        val sent = rep.clock.wallMillis()
        val b = rep.api.startSession(StartSessionBody(course.id, lectureId = lecture?.id, tier = "test", minutes = 5))
        assertEquals(lecture?.id, b.lectureId)
        assertEquals(true, rep.api.activeSessions().single { it.sessionId == b.sessionId }.checkedIn)
        // "+5 min" on the live screen.
        val longer = rep.api.extendSession(b.sessionId, ExtendBody(5))
        assertEquals(5L, java.time.Duration.between(OffsetDateTime.parse(b.expiresAt), OffsetDateTime.parse(longer.expiresAt)).toMinutes())
        if (prepared != null) {
            assertEquals(prepared.sessionId, b.sessionId)
            assertEquals(prepared.secret, b.secret)
            assertEquals(prepared.shortId, b.shortId)
        }
        rep.clock.observe(b.serverTimeMs, sent, rep.clock.wallMillis())
        val schedule = BroadcastSchedule(UUID.fromString(b.sessionId), ShortId.parse(b.shortId), Base64.getDecoder().decode(b.secret), rep.clock)
        val broadcast = schedule.current()
        val payload = broadcast.payload
        if (lecture != null) {
            val live = online.api.lectures().single { it.id == lecture.id }
            assertEquals(b.sessionId, live.sessionId)
            assertEquals(true, live.live)
        }

        // Student online. Its wrong clock was corrected by the Date headers of its calls.
        val (signer1, device1) = bindStudent(online)
        // A Test session needs Bluetooth and sound, each with its own proof.
        val heard1 = listOf(
            HeardAdvert.from(payload, -60, online.clock)!!.toSignal(),
            HeardSignal.fromSound(broadcast.sound, online.clock),
        )
        val service1 = CheckinService({ device1 }, signer1, ApiTransport(online.api), MemoryQueue(), { true }, online.clock)
        // Every Test check-in carries a selfie (ADR 0020).
        val selfie1 = fakeJpeg("online")
        val attempt = service1.checkIn(heard1, "E2E", selfie1) as CheckinAttempt.Done
        assertEquals(b.sessionId, attempt.result.sessionId)
        assertEquals("pending_review", attempt.result.status) // only because of the software key

        // Carry-over student offline: signed as queued, synced later.
        val (signer2, device2) = bindStudent(offline)
        // Bluetooth and the QR code: the QR does not count for a Test, so this one is flagged.
        val heard2 = listOf(
            HeardAdvert.from(payload, -70, offline.clock)!!.toSignal(),
            HeardSignal.fromQr(broadcast.qr, offline.clock),
        )
        val queue = MemoryQueue()
        val service2 = CheckinService({ device2 }, signer2, ApiTransport(offline.api), queue, { false }, offline.clock)
        assertEquals(CheckinAttempt.Queued::class, service2.checkIn(heard2, "E2E", fakeJpeg("offline"))::class)
        delay(35_000) // back online only after the token's window has passed
        assertEquals(SyncSummary(sent = 1, remaining = 0), service2.sync())
        val synced = queue.results.values.single()
        assertEquals(b.sessionId, synced.sessionId)
        assertEquals("pending_review", synced.status)

        // The class rep sees both. The online one is flagged for the software key and nothing
        // else: every proof checked out. The offline one also lacks the sound a Test needs,
        // but has no stale token, no token mismatch, and no phone-clock mismatch although its
        // phone clock is 3 days off (client_timestamp is corrected).
        val all = rep.api.sessionCheckins(b.sessionId)
        // Whoever starts a class is in it, and their own app knows (ADR 0023).
        val starter = all.single { it.email == rep.email }
        assertEquals("accepted" to listOf("started_the_session"), starter.status to starter.flags)
        val rows = (all - starter).sortedBy { it.email }
        assertEquals(listOf(online.email, offline.email).sorted(), rows.map { it.email })
        assertEquals(
            setOf("device_attestation_missing", "selfie_to_review"),
            rows.single { it.email == online.email }.flags.toSet(),
        )
        assertEquals(
            setOf("device_attestation_missing", "missing_required_signal", "selfie_to_review"),
            rows.single { it.email == offline.email }.flags.toSet(),
        )
        assertEquals(listOf(false, true), rows.map { it.offline })

        if (prepared != null) {
            // A phone that had started it with no internet reports now: already started, so only the end is new.
            val ended = java.time.Instant.now().toString()
            rep.api.reportSession(b.sessionId, ReportBody(startedAt = b.startedAt, endedAt = ended))
            assertEquals(emptyList<Any>(), rep.api.runningSessions().filter { it.sessionId == b.sessionId })
        }
        rep.api.endSession(b.sessionId)
        assertEquals(emptyList<Any>(), rep.api.runningSessions().filter { it.sessionId == b.sessionId })

        // The online student adds a photo; the rep approves it.
        assertEquals("none", online.api.myPhoto().status)
        val face = fakeJpeg("enrolment")
        assertEquals("pending", online.api.submitPhoto(PhotoBody(Base64.getEncoder().encodeToString(face))).status)
        val waiting = rep.api.pendingPhotos().single { it.email == online.email }
        assertArrayEquals(face, download { rep.api.photo(waiting.userId) })
        assertEquals("approved", rep.api.decidePhoto(waiting.userId, DecisionBody(true)).status)

        // The rep's live screen: totals, and only those who came after a moment.
        val live = rep.api.arrivals(b.sessionId)
        assertEquals(3, live.checkedIn)
        assertEquals(3, live.arrivals.size)
        val newest = live.arrivals.first()
        assertEquals(emptyList<String>(), rep.api.arrivals(b.sessionId, newest.receivedAt).arrivals.map { it.checkinId })

        // The rep reviews both check-ins, seeing the selfie and which gesture was asked.
        val queued = rep.api.reviews().filter { it.courseCode == "E2E$tag" }.associateBy { it.email }
        val first = queued.getValue(online.email)
        assertEquals(true, first.hasEnrolmentPhoto)
        val me = UUID.fromString(first.userId)
        assertEquals(Selfies.gestureFor(ShortId.parse(b.shortId), me).wire, first.gesture)
        assertArrayEquals(selfie1, download { rep.api.selfie(first.checkinId) })
        assertEquals("accepted", rep.api.decideReview(first.checkinId, VerdictBody("match")).status)
        val second = queued.getValue(offline.email)
        assertEquals("rejected", rep.api.decideReview(second.checkinId, VerdictBody("no_match")).status)

        // The student's own figures: one class held, and they were at it.
        val figures = online.api.myAttendance().single { it.courseId == course.id }
        assertEquals(listOf(1, 1, 100), listOf(figures.held, figures.present, figures.percent))

        // The register and its CSV files.
        val held = rep.api.heldSessions(course.id).single()
        // The online student and the rep who started it; the other one was refused.
        assertEquals(listOf(2, 0, 1), listOf(held.present, held.toReview, held.notAccepted))
        val register = rep.api.sessionRegister(b.sessionId).associate { it.email to it.state }
        assertEquals("present", register.getValue(online.email))
        assertEquals("not_accepted", register.getValue(offline.email))
        // Marked by hand (ADR 0025): the refused student was there after all; then undone.
        val refused = rep.api.sessionRegister(b.sessionId).single { it.email == offline.email }
        assertEquals("present", rep.api.mark(b.sessionId, MarkBody(refused.userId, "phone_dead")).state)
        assertEquals("phone_dead", offline.api.myAttendance().single { it.courseId == course.id }.marked.single().reason)
        assertEquals(204, rep.api.unmark(b.sessionId, refused.userId).code())
        assertEquals("not_accepted", rep.api.sessionRegister(b.sessionId).single { it.email == offline.email }.state)
        val csv = String(download { rep.api.courseCsv(course.id) }, Charsets.UTF_8)
        assertEquals(true, online.email in csv && "present" in csv)
        assertEquals(true, String(download { rep.api.sessionCsv(b.sessionId) }, Charsets.UTF_8).contains("not_accepted"))
        // The printed register is a real PDF, for the class and for the course.
        val sheet = download { rep.api.sessionPdf(b.sessionId, absent = true) }
        assertEquals("%PDF", String(sheet.copyOf(4), Charsets.US_ASCII))
        assertEquals("%PDF", String(download { rep.api.coursePdf(course.id, detail = true) }.copyOf(4), Charsets.US_ASCII))
        assertEquals("%PDF", String(download { rep.api.courseSheet(course.id) }.copyOf(4), Charsets.US_ASCII))
        assertEquals(403, runCatching { download { online.api.sessionPdf(b.sessionId) } }.exceptionOrNull().let { (it as? dev.attendanz.app.net.ApiException)?.code })
        assertEquals(204, online.api.deletePhoto().code())

        // No school email (ADR 0027): they ask, the rep sees the photo and approves.
        val outsider = User("e2e.outside.$tag@example.com")
        outsider.api.requestCode(EmailBody(outsider.email, noSchoolEmail = true))
        val outsideFace = fakeJpeg("outside")
        val joined = outsider.api.join(
            JoinBody(outsider.email, codeFromLog(outsider.email), true, "Tola Ade", "AAA/2026/${tag % 900 + 100}", Base64.getEncoder().encodeToString(outsideFace)),
        )
        assertEquals(joined.errorBody()?.string(), 201, joined.code())
        outsider.tokens.set(joined.body()!!)
        assertEquals(true, outsider.api.me().waitingForRep)
        assertEquals(1, rep.api.myClass().body()!!.joinRequests)
        val ask = rep.api.joinRequests(klass.id).single()
        assertArrayEquals(outsideFace, download { rep.api.photo(ask.userId) })
        assertEquals(204, rep.api.decideJoin(klass.id, ask.userId, DecisionBody(true)).code())
        assertEquals(false, outsider.api.me().waitingForRep)
        assertEquals(true, outsider.api.courses().single { it.id == course.id }.takes)

        // "I am the class rep" (ADR 0028): a class with no rep is theirs; one with a rep is not.
        val self = User("e2e.self.bbb2026${tag}3@student.oauife.edu.ng")
        self.signIn()
        val started = runCatching { self.api.startAsRep() }
        assertEquals("rep", started.getOrNull()?.myRole ?: "rep") // a later run finds BBB 2026 taken
        assertEquals(409, runCatching { online.api.startAsRep() }.exceptionOrNull().let { (it as? retrofit2.HttpException)?.code() })

        // An Open class (ADR 0024): the phone hands over its second key once, then checks in
        // with it, and a software key is no reason for review here.
        val (openSigner, openSpki) = softwareSigner()
        val openKey = Base64.getEncoder().encodeToString(openSpki)
        val signed = signer1.sign("attendanz-open-key-v1\n$device1\n$openKey".toByteArray())
        val withKey = online.api.addOpenKey(OpenKeyBody(device1.toString(), openKey, Base64.getEncoder().encodeToString(signed)))
        assertEquals(true, withKey.hasOpenKey)
        val open = rep.api.startSession(StartSessionBody(course.id, tier = "open", minutes = 5))
        assertEquals("open", online.api.activeSessions().single { it.sessionId == open.sessionId }.tier)
        val openSchedule = BroadcastSchedule(UUID.fromString(open.sessionId), ShortId.parse(open.shortId), Base64.getDecoder().decode(open.secret), rep.clock)
        val heardOpen = listOf(HeardAdvert.from(openSchedule.current().payload, -60, online.clock)!!.toSignal())
        val openService = CheckinService({ device1 }, openSigner, ApiTransport(online.api), MemoryQueue(), { true }, online.clock)
        assertEquals("accepted", (openService.checkIn(heardOpen, "E2E") as CheckinAttempt.Done).result.status)
        rep.api.endSession(open.sessionId)
        assertEquals(emptyList<Any>(), rep.api.runningSessions().filter { it.sessionId == open.sessionId })
    }
}
