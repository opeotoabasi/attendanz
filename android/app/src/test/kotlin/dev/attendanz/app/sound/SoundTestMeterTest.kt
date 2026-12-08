package dev.attendanz.app.sound

import dev.attendanz.core.ShortId
import dev.attendanz.core.SoundFrame
import dev.attendanz.core.SoundModem
import dev.attendanz.core.SoundProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundTestMeterTest {
    private val frame = SoundFrame.forWindow(ShortId(7), 117_650_161L, byteArrayOf(1, 2, 3, 4, 5, 6))

    private fun feed(meter: SoundTestMeter, sound: FloatArray): List<SoundTestLine> {
        var last = emptyList<SoundTestLine>()
        for (from in sound.indices step 4_800) {
            last = meter.feed(sound.copyOfRange(from, minOf(from + 4_800, sound.size)))
        }
        return last
    }

    @Test
    fun saysWhichBandWasReadAndHowLongAgo() {
        val sound = SoundModem(profile = SoundProfile.NEAR_ULTRASOUND).modulate(frame.encode())
        val meter = SoundTestMeter(48_000)
        val lines = feed(meter, sound + FloatArray(48_000 * 4)).associateBy { it.profile.name }
        val near = lines.getValue(SoundProfile.NEAR_ULTRASOUND.name)
        assertNotNull(near.secondsSinceMessage)
        assertTrue("${near.secondsSinceMessage}", near.secondsSinceMessage!! in 1..4)
        assertNull(lines.getValue(SoundProfile.AUDIBLE.name).secondsSinceMessage)
    }

    @Test
    fun silenceReadsAsNothing() {
        val lines = feed(SoundTestMeter(48_000), FloatArray(48_000 * 3))
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.secondsSinceMessage == null && it.matchPercent == 0 && it.levelDb == -120 })
        assertEquals("Near-ultrasound: no message read yet · match 0% (needs 50%) · level -120 dB", lines.first().words())
    }
}
