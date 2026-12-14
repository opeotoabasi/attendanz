package dev.attendanz.app.ui

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class BluetoothGateTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val adapter get() = app.getSystemService(BluetoothManager::class.java).adapter

    private fun bluetooth(on: Boolean) {
        shadowOf(adapter).setEnabled(on)
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    @Test
    fun asksWhileOffAgainAfterATryAndGoesWhenOn() {
        shadowOf(adapter).setEnabled(false)
        var tries by mutableIntStateOf(0)
        var turnedOn = 0
        rule.setContent { AttendanzTheme { BluetoothGate("Needed for class.", again = tries) { turnedOn++ } } }
        rule.onNodeWithText("Needed for class.").assertIsDisplayed()

        rule.onNodeWithText("Not now").performClick()
        rule.onNodeWithText("Needed for class.").assertDoesNotExist()

        tries++ // the person tried again
        rule.onNodeWithText("Needed for class.").assertIsDisplayed()

        bluetooth(true)
        rule.onNodeWithText("Needed for class.").assertDoesNotExist()
        assertEquals(1, turnedOn)

        bluetooth(false) // switched off again: ask again
        rule.onNodeWithText("Needed for class.").assertIsDisplayed()
    }

    @Test
    fun saysNothingWhenBluetoothIsNotNeeded() {
        shadowOf(adapter).setEnabled(false)
        rule.setContent { AttendanzTheme { BluetoothGate(null) } }
        rule.onNodeWithText("Turn on Bluetooth").assertDoesNotExist()
    }
}
