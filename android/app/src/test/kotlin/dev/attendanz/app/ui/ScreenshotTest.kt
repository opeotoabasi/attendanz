package dev.attendanz.app.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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

    private val idle = BroadcastStatus.Idle
    private val noop = {}

    @Composable
    private fun Home(runs: Boolean = false, live: Boolean = false, content: @Composable () -> Unit) = MainShell(
        tab = Tab.HOME, onTab = {}, title = "Good evening, Edet", subtitle = "EEG 2025  ·  EEG/2025/045",
        onSettings = noop, runs = runs,
        broadcast = if (live) BroadcastStatus.Live("s", "EEE101", "1a2b3c4d", 1, 0) else idle,
        onStartSession = noop,
    ) { content() }

    @Composable
    private fun Stage(scanning: Boolean = false, result: String? = null, kind: OutcomeKind = OutcomeKind.ACCEPTED, ready: Boolean = true) = CheckinStage(
        ready = ready, scanning = scanning, listeningForSound = false, busy = false, consent = true,
        result = result, kind = kind, resultKey = 1,
        onRadar = noop, onListen = noop, onStopListening = noop, onScanQr = noop, onDone = noop,
    )

    @Composable
    private fun UpNext() {
        GroupLabel("Happening now")
        GroupCard { LectureRow(lecture("EEE101", "Introduction to Circuits", "09:00", "11:00", "LT1", live = true)) }
    }

    @Test
    fun homeReady() = shot("01-home-ready") {
        Home {
            Stage()
            UpNext()
            GroupCard {
                ListRow("Add your photo", subtitle = "So your class rep can check your selfies.", leading = { IconBadge(R.drawable.ic_camera) }, onClick = noop)
            }
        }
    }

    @Test
    fun homeFound() = shot("02-home-found") {
        Home {
            Stage(scanning = true)
            FoundClasses(
                listOf(Nearby(ShortId(1), "EEE101 · Introduction to Circuits", "strong signal · Bluetooth + sound", setOf(Signal.BLE, Signal.AUDIO), false)),
                busy = false,
            ) {}
            Notice("2 check-ins are waiting to send.", NoticeKind.INFO, icon = R.drawable.ic_upload, action = { QuietButton(onClick = noop) { ButtonLabel("Send now") } })
        }
    }

    @Test
    fun homeResult() = shot("03-home-checked-in") {
        Home {
            Stage(result = "Checked in.")
            UpNext()
        }
    }

    @Test
    fun testMissingSound() = shot("04-test-missing-sound") {
        Home {
            Notice("A test needs both Bluetooth and sound. Tap Listen for sound too.", NoticeKind.INFO, icon = R.drawable.ic_speaker)
            FoundClasses(
                listOf(Nearby(ShortId(1), "EEE105 · Electrical Engineering Laboratory and Workshop Practice", "weak signal · Bluetooth", setOf(Signal.BLE), true)),
                busy = false,
            ) {}
            Notice("Something went wrong. Check your connection and try again.", NoticeKind.ERROR)
        }
    }

    @Test
    fun repLive() = shot("05-rep-live") {
        Home(runs = true, live = true) {
            LiveCardView(
                course = "EEE101 · Introduction to Circuits", tier = "Lecture", checkedIn = 46, notYet = 12,
                instruction = "Keep this phone in the room with Bluetooth on. Code 1a2b3c4d, changes in 9 s.",
                broadcasting = true, busy = false, onEnd = noop, onShowQr = noop, onMissing = noop,
            )
            GroupCard(border = App.colors.review.copy(alpha = 0.6f)) {
                ListRow("Review", subtitle = "3 waiting for you", onClick = noop)
            }
        }
    }

    @Test
    fun repIdleWithStart() = shot("06-rep-class-tab") {
        MainShell(
            tab = Tab.CLASS, onTab = {}, title = "Class", subtitle = "EEG 2025", onSettings = noop, runs = true,
            broadcast = idle, onStartSession = noop,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("Attendance", "Who came, PDF and CSV", R.drawable.ic_document, Modifier.weight(1f), noop)
                Tile("Review", "3 waiting", R.drawable.ic_eye, Modifier.weight(1f), noop, waiting = 3)
            }
            GroupCard {
                ListRow("EEG 2025", subtitle = "You are the class rep.", leading = { Avatar("EEG 2025") })
            }
            SetupStrip(3, 4, "Set the semester dates so lectures can be planned.")
        }
    }

    @Test
    fun timetable() = shot("07-timetable") {
        MainShell(tab = Tab.TIMETABLE, onTab = {}, title = "Timetable", subtitle = "This week", onSettings = noop, runs = false, broadcast = idle, onStartSession = noop) {
            GroupLabel("Today")
            GroupCard {
                LectureRow(lecture("EEE101", "Introduction to Circuits", "09:00", "11:00", "LT1", live = true))
                RowDivider()
                LectureRow(lecture("GET106", "Engineering Drawing and Graphics", "13:00", "15:00", "Drawing Studio 2"))
            }
            GroupLabel("Mon 14 Dec")
            GroupCard {
                LectureRow(lecture("MTH101", "Elementary Mathematics", "14:00", "16:00", "ETF", cancelled = true, date = "2026-12-14"))
            }
        }
    }

    @Test
    fun results() = shot("08-results-dark", dark = true) {
        Home {
            Stage(result = "Recorded. A person will review this check-in.", kind = OutcomeKind.REVIEW)
            Stage(result = "Saved on this phone. It is sent when you are back online.", kind = OutcomeKind.SAVED)
        }
    }

    @Test
    fun kit() = shot("09-components") {
        AppBackground {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("Present", Status.PRESENT)
                StatusPill("To be reviewed", Status.REVIEW)
                StatusPill("Absent", Status.ABSENT)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("Not accepted", Status.REFUSED)
                StatusPill("waiting", Status.WAITING)
            }
            Notice("Could not confirm this phone.", NoticeKind.OFFLINE, title = "Offline.")
            Notice("The volume is low. Turn it up.", NoticeKind.WARNING, icon = R.drawable.ic_speaker)
            // Long labels in tight rows: they must stay on one line.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(onClick = noop, modifier = Modifier.weight(1f)) { ButtonLabel("Save PDF") }
                SecondaryButton(onClick = noop, modifier = Modifier.weight(1f)) { ButtonLabel("Share") }
                SecondaryButton(onClick = noop, modifier = Modifier.weight(1f)) { ButtonLabel("Print") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(onClick = noop, icon = R.drawable.ic_copy, modifier = Modifier.weight(1.6f)) { ButtonLabel("Copy for WhatsApp") }
                SecondaryButton(onClick = noop, icon = R.drawable.ic_share, modifier = Modifier.weight(1f)) { ButtonLabel("Share") }
            }
            GroupCard {
                ListRow(
                    "EEE105 · Electrical Engineering Laboratory and Workshop Practice",
                    subtitle = "08:00 – 10:00 · LT1",
                    trailing = { PrimaryButton(onClick = noop) { ButtonLabel("Start") } },
                )
                RowDivider()
                ListRow("Ọlámidé Ṣadé Adéyẹmí", subtitle = "EEG/2025/045", trailing = { StatusPill("Present", Status.PRESENT) })
            }
            PrimaryButton(onClick = noop, tone = Tone.PRESENT, modifier = Modifier.padding(top = 4.dp)) { ButtonLabel("Match") }
            Text("")
        }
        }
    }

    @Test
    fun refusedDark() = shot("11-refused-dark", dark = true) {
        Home { Stage(result = "Not recorded: you have already checked in to this session.", kind = OutcomeKind.REFUSED) }
    }

    @Test
    fun emptyAndDark() = shot("10-empty-dark", dark = true) {
        MainShell(tab = Tab.TIMETABLE, onTab = {}, title = "Timetable", subtitle = "This week", onSettings = noop, runs = true, broadcast = idle, onStartSession = noop) {
            Notice("Showing what was last downloaded.", NoticeKind.OFFLINE, title = "Offline.")
            EmptyState(R.drawable.ic_calendar, "Nothing planned", "Your class rep sets the timetable.", action = { QuietButton(onClick = noop) { ButtonLabel("Refresh") } })
        }
    }
}
