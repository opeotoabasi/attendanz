package dev.attendanz.app.ui

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import dev.attendanz.app.broadcast.BroadcastStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Moving between the tabs: by swiping the page and by tapping the island. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class SwipeTabsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun swipingAndTappingAgree() {
        var tab by mutableStateOf(Tab.TODAY)
        rule.setContent {
            AttendanzTheme {
                MainShell(tab, { tab = it }, "Ada", runs = true, BroadcastStatus.Idle, onStartSession = {}) { Text("page ${it.label}") }
            }
        }
        fun at(expected: Tab) {
            rule.waitForIdle()
            assertEquals(expected, tab)
            rule.onNodeWithText("page ${expected.label}").assertIsDisplayed()
        }
        at(Tab.TODAY)
        rule.onRoot().performTouchInput { swipeLeft() }
        at(Tab.CLASS)
        rule.onRoot().performTouchInput { swipeLeft() }
        at(Tab.ME)
        rule.onRoot().performTouchInput { swipeLeft() } // the last one: stays
        at(Tab.ME)
        rule.onRoot().performTouchInput { swipeRight() }
        at(Tab.CLASS)
        rule.onNodeWithText("Today").performClick()
        at(Tab.TODAY)
    }
}
