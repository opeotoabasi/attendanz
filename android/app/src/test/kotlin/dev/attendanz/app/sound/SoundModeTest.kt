package dev.attendanz.app.sound

import org.junit.Assert.assertEquals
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
}
