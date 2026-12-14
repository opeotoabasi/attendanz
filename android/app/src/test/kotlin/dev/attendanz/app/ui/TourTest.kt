package dev.attendanz.app.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The tour for someone with no account: every step opens, and its sample actions work. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class TourTest {
    @get:Rule
    val rule = createComposeRule()

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/screenshots/$name.png")

    private fun tap(text: String) = rule.onNodeWithText(text).performClick()

    private fun next() {
        tap("Next")
        rule.waitForIdle()
    }

    @Test
    fun everyStepOpensAndItsSampleButtonsWork() {
        var closed = false
        rule.setContent { AttendanzTheme { CompositionLocalProvider(LocalReducedMotion provides true) { TourScreen(onClose = { closed = true }) } } }
        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithText("This is me. Every. Single. Class.").assertIsDisplayed()
        shot("40-tour-rollcall")
        next()
        rule.onNodeWithText("Start attendance").assertIsDisplayed()
        next()
        tap("Check in")
        rule.mainClock.advanceTimeBy(6_000)
        rule.waitForIdle()
        shot("41-tour-found")
        // The button to press is on screen without scrolling.
        rule.onNodeWithText("Confirm with fingerprint").assertIsDisplayed().performClick()
        rule.mainClock.advanceTimeBy(2_000)
        shot("44-tour-in")
        next()
        rule.mainClock.advanceTimeBy(20_000)
        shot("42-tour-arriving")
        next()
        tap("Mark present")
        rule.onNodeWithText("Marked by rep").assertIsDisplayed()
        next()
        rule.onNodeWithText("Save PDF").performScrollTo().performClick()
        next()
        rule.onNodeWithText("Pay ₦500 by transfer").performScrollTo().performClick()
        rule.onNodeWithText("Simulate payment").performScrollTo()
        shot("43-tour-transfer")
        tap("Simulate payment")
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithText("Payment received").assertIsDisplayed()
        rule.onNode(hasText("Done") and hasAnyAncestor(isDialog())).performClick()
        next()
        next()
        tap("Finish")
        assertTrue(closed)
    }
}
