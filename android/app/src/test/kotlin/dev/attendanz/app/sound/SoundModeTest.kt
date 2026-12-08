package dev.attendanz.app.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundModeTest {
    @Test
    fun aTestAlwaysHasSound() {
        assertEquals(SoundMode.NEAR_ULTRASOUND, effectiveSound(Tier.TEST, SoundMode.OFF))
        assertEquals(SoundMode.AUDIBLE, effectiveSound(Tier.TEST, SoundMode.AUDIBLE))
    }

    @Test
    fun lecturesAndTutorialsFollowTheChoice() {
        for (tier in listOf(Tier.LECTURE, Tier.TUTORIAL)) {
            for (mode in SoundMode.entries) assertEquals(mode, effectiveSound(tier, mode))
        }
    }

    @Test
    fun unknownSavedValuesFallBackSafely() {
        assertEquals(SoundMode.OFF, SoundMode.fromWire(null))
        assertEquals(SoundMode.OFF, SoundMode.fromWire("loud"))
        assertEquals(Tier.LECTURE, Tier.fromWire("exam"))
    }

    @Test
    fun warnsOnlyWhenTheVolumeIsTurnedDown() {
        assertNull(volumeWarning(15, 15))
        assertNull(volumeWarning(14, 15))
        assertTrue(volumeWarning(9, 15)!!.startsWith("Media volume is at 60%"))
        assertTrue(volumeWarning(0, 15)!!.startsWith("Media volume is at 0%"))
        assertNull(volumeWarning(0, 0)) // a phone that reports no media volume
    }
}
