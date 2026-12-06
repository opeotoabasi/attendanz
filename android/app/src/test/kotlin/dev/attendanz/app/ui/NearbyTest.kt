package dev.attendanz.app.ui

import dev.attendanz.core.ShortId
import dev.attendanz.core.Signal
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class NearbyTest {
    private val id = ShortId.parse("0a0b0c0d")

    private fun nearby(isTest: Boolean, vararg heard: Signal) =
        Nearby(id, "EEG 201", "", heard.toSet(), isTest)

    @Test
    fun aTestNeedsBluetoothAndSoundBothHeard() {
        assertTrue(nearby(true, Signal.BLE).missingForTest)
        assertTrue(nearby(true, Signal.AUDIO, Signal.QR).missingForTest)
        assertFalse(nearby(true, Signal.BLE, Signal.AUDIO).missingForTest)
    }

    @Test
    fun otherSessionsNeverWarn() {
        assertFalse(nearby(false, Signal.QR).missingForTest)
    }

    @Test
    fun wordsNameEverySignalHeard() {
        assertEquals("Bluetooth + sound", CheckinViewModel.heardWords(setOf(Signal.AUDIO, Signal.BLE)))
        assertEquals("QR code", CheckinViewModel.heardWords(setOf(Signal.QR)))
    }
}
