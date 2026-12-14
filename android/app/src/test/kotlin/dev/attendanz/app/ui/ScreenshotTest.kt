package dev.attendanz.app.ui

import dev.attendanz.app.net.MyCourseDto
import dev.attendanz.app.net.ArrivalDto
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.attendanz.app.R
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.net.LectureDto
import dev.attendanz.core.ShortId
import dev.attendanz.core.Signal
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The redesigned screens drawn on the laptop at phone size (360 x 800 dp), light and dark, so
 * they can be looked at without a phone. Images are written only with
 * `-Proborazzi.test.record=true`, to app/build/screenshots. Animations are held still.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class ScreenshotTest {
    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (dark) "+night" else "+notnight")
        captureRoboImage("build/screenshots/$name.png") {
            AttendanzTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) { content() }
            }
        }
    }

    private fun lecture(code: String, title: String, start: String, end: String, venue: String?, live: Boolean = false, cancelled: Boolean = false, date: String = "2026-12-11") =
        LectureDto(
            id = code + start, courseId = code, courseCode = code, courseTitle = title, date = date,
            startsAt = "${date}T$start:00+01:00", endsAt = "${date}T$end:00+01:00", venue = venue,
            extra = false, cancelled = cancelled, sessionId = null, live = live, runs = false, takes = true,
        )

    private val noop = {}

    @Composable
    private fun Shell(tab: Tab = Tab.TODAY, runs: Boolean = false, live: Boolean = false, content: @Composable () -> Unit) = MainShell(
        tab = tab, onTab = {}, name = "Ada Okutade", runs = runs,
        broadcast = if (live) BroadcastStatus.Live("s", "EEE101", "1a2b3c4d", 1, 0) else BroadcastStatus.Idle,
        onRound = noop,
    ) { content() }

    @Composable
    private fun Hello() = Column {
        Mono("Fri 11 Dec", caps = true, size = 14.sp)
        Text("Evening, Ada.", style = PageTitle)
    }

    @Composable
    private fun Hero(code: String? = "GET106", offline: Boolean = false, checkedInAt: String? = null) = CheckinHero(
        ready = true, offline = offline, code = code, title = "Engineering Drawing".takeIf { code != null },
        detail = "Rm 2B · 10:00–12:00".takeIf { code != null }, until = "closes in 04:12".takeIf { code != null },
        checkedInAt = checkedInAt, toReview = false, onCheckIn = noop, onBluetooth = noop, onSound = noop, onQr = noop,
    )

    private fun course(code: String, held: Int, present: Int) = MyCourseDto(code, code, code, held, present, 0)

    private fun near(label: String, signal: String, heard: Set<Signal>, test: Boolean = false) = Nearby(ShortId(7), label, signal, heard, test)

    @Composable
    private fun Finding(nearby: List<Nearby>, scanning: Boolean, listening: Boolean, error: String? = null, test: Boolean = false) =
        Page("", noop, trailing = { Mono("Bluetooth + sound", caps = true) }) {
            FindingView(
                scanning, listening, nearby, busy = false, fingerprint = true, soundAllowed = true, soundNeeded = test, error = error,
                onCheckIn = {}, onAgain = noop, onSound = noop, onQr = noop,
            )
        }

    private val receipt = Receipt("GET106 · Engineering Drawing", java.time.Instant.parse("2026-12-11T09:04:00Z").toEpochMilli(), "Bluetooth + sound", "ATZ-5360-919B", true)

    @Composable
    private fun Result(kind: OutcomeKind, message: String, r: Receipt = receipt) = ResultScreen(kind, message, r, "EEG/2025/068", "Okutade", 1, noop)

    private fun arrival(i: Int, name: String, state: String = "present") =
        ArrivalDto("id$i", name, "EEG/2025/0${10 + i}", "2026-12-11T09:0$i:00Z", state)

    @Composable
    private fun Live(
        problem: String? = null,
        closesIn: Long = 222_000,
        overlay: (@Composable (Offset, Float, Offset) -> Unit)? = null,
    ) {
        val latest = listOf(arrival(4, "Okutade Ada"), arrival(3, "Bello Fatima", "to_review"), arrival(2, "Chukwuemeka Nwosu-Okonkwo"))
        DarkScope {
            if (overlay == null) {
                LiveView("GET106", "Lecture", 47, 120, 2, emptyList(), latest, "code 1a2b3c4d · new in 9 s", "quiet tone", closesIn, closesIn / 300_000f, problem, null, false, {}, noop, noop, noop, noop, noop, noop, noop)
            } else {
                LiveView("GET106", "Lecture", 47, 120, 0, emptyList(), latest, "code 1a2b3c4d · new in 9 s", "quiet tone", closesIn, closesIn / 300_000f, problem, null, false, {}, noop, noop, noop, noop, noop, noop, noop, overlay)
            }
        }
    }

    @Test
    fun todayOpen() = shot("01-today-open") {
        Shell {
            Hello()
            Hero()
            SemesterCards(listOf(course("GET106", 12, 11), course("EEE101", 8, 7), course("MTH101", 7, 5)))
            UpNextRow(lecture("MTH101", "Elementary Mathematics", "14:00", "16:00", "ETF Hall"), happening = true, onWeek = noop)
        }
    }

    @Test
    fun todayNothing() = shot("02-today-nothing-open") {
        Shell(runs = true) {
            Hello()
            Hero(code = null)
            UpNextRow(lecture("GET106", "Engineering Drawing and Graphics", "14:00", "16:00", "Drawing Studio 2", date = "2026-12-14"), happening = false, onWeek = noop)
        }
    }

    @Test
    fun todayRepLive() = shot("03-today-rep-live", dark = true) {
        Shell(runs = true, live = true) {
            Hello()
            LiveSummary("GET106", 47, 120, noop)
            Hero(checkedInAt = "10:04")
        }
    }

    @Test
    fun findingLooking() = shot("04-finding-looking") { Finding(emptyList(), scanning = true, listening = true) }

    @Test
    fun findingFound() = shot("05-finding-found") {
        Finding(listOf(near("GET106 · Engineering Drawing", "strong signal · Bluetooth", setOf(Signal.BLE))), scanning = true, listening = true)
    }

    @Test
    fun findingTest() = shot("06-finding-test") {
        Finding(listOf(near("EEE105 · Electrical Engineering Laboratory and Workshop Practice", "weak signal · Bluetooth", setOf(Signal.BLE), test = true)), scanning = false, listening = false, error = "Attendanz needs the microphone permission to hear the sound.", test = true)
    }

    @Test
    fun resultIn() = shot("07-result-in") { Result(OutcomeKind.ACCEPTED, "Checked in.") }

    @Test
    fun resultReview() = shot("08-result-review") { Result(OutcomeKind.REVIEW, "Recorded. A person will review this check-in.") }

    @Test
    fun resultSaved() = shot("09-result-saved") {
        Result(OutcomeKind.SAVED, "Saved on this phone. It is sent when you are back online; that must be within 24 hours of the class.", receipt.copy(reference = null))
    }

    @Test
    fun resultRefused() = shot("10-result-refused") { Result(OutcomeKind.REFUSED, "Not recorded: you have already checked in to this session.") }

    @Test
    fun timeLeftToSend() = shot("11-waiting") {
        Page("", noop, trailing = { Mono("Waiting to send", caps = true, color = App.colors.signalText) }) {
            Text("Saved on your phone.", style = PageTitle)
            TimeLeftCard((23 * 60 + 41) * 60_000L, "Sat 12 Dec 10:04")
            GroupCard { ListRow("GET106 · Engineering Drawing", subtitle = "Today, 10:04", trailing = { StatusPill("waiting", Status.WAITING) }) }
            PrimaryButton(onClick = noop, tone = Tone.INK, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Try sending now") }
        }
    }

    @Test
    fun liveFlights() = shot("12-live-flights") {
        Live { centre, radius, target ->
            if (target != Offset.Unspecified && centre != Offset.Unspecified) {
                // Five students, each a little further along: appearing, waiting, and flying in.
                listOf(
                    Triple(Flight("a", "Ngozi", false), RadarSpot(35f, 0.75f), FlightProgress(0.55f, 0f)),
                    Triple(Flight("b", "Ọlámidé", false), RadarSpot(150f, 0.7f), FlightProgress(1f, 0f)),
                    Triple(Flight("c", "Fatima", true), RadarSpot(300f, 0.6f), FlightProgress(1f, 0.02f)),
                    Triple(Flight("d", "Chukwuemeka", false), RadarSpot(230f, 0.7f), FlightProgress(1f, 0.45f)),
                    Triple(Flight("e", "Tunde", false), RadarSpot(10f, 0.6f), FlightProgress(1f, 0.8f)),
                ).forEach { (f, spot, p) -> ArrivalBubble(f, centre + spot.offset(radius), target) { p } }
            }
        }
    }

    @Test
    fun liveProblem() = shot("13-live-problem") { Live(problem = "Bluetooth is off. Turn it on.") }

    @Test
    fun timetable() = shot("14-week") {
        Page("This week", noop) {
            GroupLabel("Today")
            GroupCard {
                LectureRow(lecture("EEE101", "Introduction to Circuits", "09:00", "11:00", "LT1", live = true))
                RowDivider()
                LectureRow(lecture("MTH101", "Elementary Mathematics", "14:00", "16:00", "ETF", cancelled = true))
            }
            SegmentedChoice(listOf("Lecture", "Tutorial", "Test"), 1) {}
            SetupStrip(3, 4, "Set the semester dates so lectures can be planned.")
            SecondaryButton(onClick = noop, icon = R.drawable.ic_share, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Share") }
        }
    }

    @Test
    fun classTab() = shot("15-class-dark", dark = true) {
        Shell(tab = Tab.CLASS, runs = true) {
            Text("Class", style = PageTitle)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("Attendance", "Who came, PDF and CSV", R.drawable.ic_document, Modifier.weight(1f), noop)
                Tile("Review", "3 waiting", R.drawable.ic_eye, Modifier.weight(1f), noop, waiting = 3)
            }
            Notice("Could not confirm this phone.", NoticeKind.OFFLINE, title = "Offline.")
            GroupCard { ListRow("Ọlámidé Ṣadé Adéyẹmí", subtitle = "EEG/2025/045", trailing = { StatusPill("Present", Status.PRESENT) }) }
            EmptyState(R.drawable.ic_calendar, "Nothing planned", "Your class rep sets the timetable.")
        }
    }

    @Test
    fun liveLastSeconds() = shot("16-live-last-seconds") { Live(closesIn = 18_000) }

    @Test
    fun timer() = shot("17-timer") {
        Page("New session", noop) {
            GroupLabel("Keep it open for")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { TimerDial(5, {}, detail = "until 10:14") }
            SegmentedChoice(listOf("5 min", "10 min", "15 min", "30 min"), 0) {}
        }
    }

    @Test
    fun timerTurned() = shot("18-timer-turned", dark = true) {
        Page("New session", noop) {
            GroupLabel("Keep it open for")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { TimerDial(37, {}, detail = "until 10:46") }
            SegmentedChoice(listOf("5 min", "10 min", "15 min", "30 min"), -1) {}
        }
    }

    @Test
    fun opening() {
        for ((name, at) in listOf("a" to 0.12f, "b" to 0.45f, "c" to 0.78f, "d" to 1f)) {
            shot("19-opening-$name", dark = name == "c") { OpeningView(turn = { at }, leave = { 0f }) }
        }
    }

    @Test
    fun closed() = shot("20-closed") {
        ClosedPage("GET106", "Time is up. Attendance is closed.", 47 to 120, noop, noop)
    }

    @Test
    fun noticesQuestion() = shot("21-notices") {
        Shell {
            Hello()
            Hero()
            NoticesQuestion(busy = false, message = null, onTurnOn = noop, onDecline = noop)
        }
    }

    /** The small pictures at a size where a mistake shows. */
    @Test
    fun pictures() = shot("22-pictures") {
        Page("Pictures", noop) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (icon in listOf(R.drawable.ic_fingerprint, R.drawable.ic_bell, R.drawable.ic_notice, R.drawable.ic_launcher_foreground)) {
                    IconBadge(icon, size = 72.dp, tint = androidx.compose.ui.graphics.Color.Unspecified, background = androidx.compose.ui.graphics.Color.Gray)
                }
            }
        }
    }

    @Test
    fun settings() = shot("23-settings") { SettingsScreen(ThemeMode.SYSTEM, {}, noop, noop, noop) }

    @Test
    fun privacy() = shot("24-privacy", dark = true) { PrivacyScreen(noop) }

    @Test
    fun about() = shot("25-about") { AboutScreen(noop) }

    @Test
    fun repToday() = shot("26-today-rep") {
        Shell(runs = true) {
            Hello()
            StartHero(noop)
            PhotoPrompt(rejected = false, onTake = noop)
            SemesterCards(listOf(course("EEE101", 4, 4), course("GET106", 5, 2)))
        }
    }

    @Test
    fun savedFile() = shot("27-saved") { AppBackground { SavedFileActions("EEE101-sheet.pdf", noop, noop, noop, noop) } }

    private fun plan(state: String, days: Int?) = dev.attendanz.app.net.MyPlanDto(
        state = state, accessUntil = "2027-03-14T10:00:00+00:00", daysLeft = days, canPay = true,
        plans = listOf(dev.attendanz.app.net.PlanOptionDto("half", "6 months", 300), dev.attendanz.app.net.PlanOptionDto("year", "1 year", 500)),
    )

    @Test
    fun planBanners() = shot("28-plan-banners") {
        AppBackground {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PlanBanner(plan("trial", 41)) {}
                PlanBanner(plan("trial", 9)) {}
                PlanBanner(plan("expired", 0)) {}
            }
        }
    }

    @Test
    fun planSheet() = shot("29-plan-sheet") { AppBackground { PlanSheet(plan("trial", 9).copy(unfinished = "ATZ1"), busy = false, message = null, onPay = { _, _ -> }, onDone = noop) } }

    @Test
    fun transferScreen() = shot("30-transfer") {
        TransferScreen(dev.attendanz.app.net.TransferDto("United Bank for Africa", "3547762513", "Ada Okutade", 300.0, 20), 1_180_000, false, null, noop, noop, noop, testMode = true)
    }

    @Test
    fun ussdBanks() = shot("31-ussd-banks", dark = true) {
        UssdScreen(listOf(dev.attendanz.app.net.BankDto("000", "Test Bank 1"), dev.attendanz.app.net.BankDto("001", "Test Bank 2")), null, null, false, null, {}, {}, noop, noop, noop)
    }

    @Test
    fun ussdCode() = shot("32-ussd-code") { UssdScreen(emptyList(), "Test Bank 1", "*123*1#", false, null, {}, {}, noop, noop, noop, testMode = true) }

    @Test
    fun demoCard() = shot("45-demo-card") {
        AppBackground {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DemoCard(isRep = false, busy = false, message = null, onRole = {}, onAdd = {})
                DemoCard(isRep = true, busy = false, message = "Added. On their phone they tap Try the demo class and use friend@example.com.", onRole = {}, onAdd = {})
            }
        }
    }
}
