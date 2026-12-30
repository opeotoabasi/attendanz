package dev.attendanz.app.ui

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.attendanz.app.net.AdminStatsDto
import dev.attendanz.app.net.BucketDto
import dev.attendanz.app.net.CounterDto
import dev.attendanz.app.net.RouteTimingDto
import dev.attendanz.app.net.StatDto
import dev.attendanz.app.net.TimingBucketDto
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The hidden stats screen (ADR 0035) with made-up numbers, drawn on a tall phone (360 x 2300 dp)
 * so the whole scrolling page shows in one picture. Written only with
 * `-Proborazzi.test.record=true`, to app/build/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2300dp-xxhdpi", application = Application::class)
class AdminScreenshotTest {
    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (dark) "+night" else "+notnight")
        captureRoboImage("build/screenshots/$name.png") {
            AttendanzTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) { content() }
            }
        }
    }

    // --- the hidden stats screen (ADR 0035), with made-up numbers ---

    private fun adminSample(): AdminStatsDto {
        // A morning of lectures, a bucket every 30 minutes from midnight (Nigerian time) to 12:30.
        val arrivals = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 31, 6, 1, 3, 44, 9, 1, 2)
        val offline = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 1, 0, 0, 4, 0, 0, 0)
        fun at(i: Int) = "2026-12-30T%02d:%02d:00Z".format(((i * 30) / 60 - 1 + 24) % 24, (i * 30) % 60)
        fun route(r: String, n: Int, avg: Double, p95: Int?, max: Int, errors: Int = 0) =
            RouteTimingDto(r, n, avg, p95, max, slow = 0, errors = errors)
        return AdminStatsDto(
            generatedAt = "2026-12-30T11:42:10Z", day = "2026-12-30", intervalMinutes = 30,
            overview = listOf(
                StatDto("users", 143.0), StatDto("check-ins", 1260.0),
                StatDto("sessions", 61.0), StatDto("reviews", 38.0),
                StatDto("reviews: median minutes from check-in to decision", 4.5),
            ),
            checkins = arrivals.indices.map { BucketDto(at(it), arrivals[it], offline[it]) },
            routes = listOf(
                route("POST /checkins", 412, 38.0, 100, 380),
                route("GET /sessions/running", 1204, 12.5, 50, 140),
                route("GET /sessions/{session_id}/arrivals", 960, 21.0, 50, 90),
                route("POST /auth/verify-code", 31, 640.0, 1000, 1210, errors = 2),
            ),
            timings = listOf(17, 18, 21, 22, 23).map {
                TimingBucketDto(at(it), 100 + it, 20.0 + it * 3, 100, 300, 0, 0)
            },
            counters = mapOf(
                "selfie_deleted_reviewed" to listOf(CounterDto("2026-12-29", 9), CounterDto("2026-12-30", 4)),
                "checkin_rejected_stale_token" to listOf(CounterDto("2026-12-30", 3)),
            ),
        )
    }

    @Test
    fun adminPassword() = shot("46-admin-password") {
        Page("Stats", {}) { AdminPasswordForm(message = "That is not the password.", busy = false, onUnlock = {}) }
    }

    @Test
    fun adminStats() = shot("47-admin-stats") {
        Page("Stats", {}, subtitle = "Updated 12:42, Nigerian time") {
            AdminStatsContent(adminSample(), busy = false, onInterval = {}, onStep = {}, onRefresh = {})
        }
    }

    @Test
    fun adminStatsDark() = shot("48-admin-stats-dark", dark = true) {
        Page("Stats", {}, subtitle = "Updated 12:42, Nigerian time") {
            AdminStatsContent(adminSample(), busy = false, onInterval = {}, onStep = {}, onRefresh = {})
        }
    }
}
