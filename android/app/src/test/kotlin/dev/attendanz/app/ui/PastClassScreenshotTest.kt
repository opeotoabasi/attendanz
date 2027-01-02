package dev.attendanz.app.ui

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.attendanz.app.net.CourseDto
import dev.attendanz.app.net.CourseStudentDto
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalTime

/**
 * The page for adding a past class (ADR 0037) with made-up students, on a tall phone so the
 * whole page shows. Written only with `-Proborazzi.test.record=true`, to app/build/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1900dp-xxhdpi", application = Application::class)
class PastClassScreenshotTest {
    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (dark) "+night" else "+notnight")
        captureRoboImage("build/screenshots/$name.png") {
            AttendanzTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) { content() }
            }
        }
    }

    private val course = CourseDto("c1", "EEG 201", "Circuit Theory", "k1", "EEG 2025", runs = true, takes = true)

    private fun draft(): PastClassDraft {
        val names = listOf("Adaeze Obi", "Tunde Bello", "Chidi Eze", "Halima Musa", "Ifeoma Nwosu", "Seyi Adeyemi", "Kemi Ajayi", "Uche Okafor")
        val students = names.mapIndexed { i, n ->
            CourseStudentDto("u$i", "${n.substringBefore(' ').lowercase()}@x", "EEG/2025/%03d".format(i * 3 + 1), n, "class", true)
        }
        return PastClassDraft(students).apply {
            date = "2026-12-16"
            time = LocalTime.of(10, 0)
            minutes = 120
            paste = "EEG/2025/004, 007 099"
            tickPasted()
            toggle("u0")
        }
    }

    @Test
    fun pastClassPage() = shot("49-past-class") { PastClassPage(course, draft(), busy = false, message = null, onBack = {}, onSave = {}) }

    @Test
    fun pastClassPageDark() = shot("50-past-class-dark", dark = true) { PastClassPage(course, draft(), busy = false, message = null, onBack = {}, onSave = {}) }
}
