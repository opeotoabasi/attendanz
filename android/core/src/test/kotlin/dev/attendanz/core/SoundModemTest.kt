package dev.attendanz.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** The sound token through simulated rooms: no phone speaker or microphone is involved. */
class SoundModemTest {
    private val modem = SoundModem()
    private val random = Random(7)
    private val frame = SoundFrame.forWindow(ShortId(0x1A2B3C4DL), 117_650_161L, byteArrayOf(9, 8, 7, 6, 5, 4)).encode()

    private fun silence(seconds: Double) = FloatArray((seconds * modem.sampleRate).toInt())

    private fun gaussian(): Double =
        sqrt(-2 * ln(1 - random.nextDouble())) * kotlin.math.cos(2 * PI * random.nextDouble())

    private fun noise(samples: FloatArray, sigma: Double): FloatArray =
        FloatArray(samples.size) { (samples[it] + sigma * gaussian()).toFloat() }

    private fun scaled(samples: FloatArray, gain: Float) = FloatArray(samples.size) { samples[it] * gain }

    /** A phone whose clock runs fast or slow by [ratio]: the whole sound is stretched. */
    private fun stretched(samples: FloatArray, ratio: Double): FloatArray = FloatArray((samples.size / ratio).toInt() - 1) {
        val pos = it * ratio
        val i = floor(pos).toInt()
        val f = (pos - i).toFloat()
        samples[i] * (1 - f) + samples[i + 1] * f
    }

    private fun decodes(heard: FloatArray, m: SoundModem = modem): Boolean =
        m.demodulate(heard).any { it.contentEquals(frame) }

    @Test
    fun aFrameIsAboutFiveSeconds() {
        assertEquals(5.0, modem.frameSeconds, 0.01)
        assertEquals(SoundFrame.BYTES, frame.size)
    }

    @Test
    fun cleanFrameRoundTrips() {
        val sound = modem.modulate(frame)
        assertTrue(sound.all { it in -1f..1f })
        val found = modem.demodulate(sound)
        assertEquals(1, found.size)
        assertArrayEquals(frame, found.single())
    }

    @Test
    fun frameIsFoundWhereverItStarts() {
        val sound = modem.modulate(frame)
        for (lead in listOf(0.0, 0.0137, 0.31, 1.2345, 3.0)) {
            val heard = silence(lead) + sound + silence(1.0)
            assertTrue("starting at ${lead}s", decodes(heard))
        }
    }

    @Test
    fun sixteenBitSamplesAreEnoughAndOtherRatesWork() {
        val sound = modem.modulate(frame)
        val pcm16 = FloatArray(sound.size) { (sound[it] * 32767).toInt().toShort() / 32768f }
        assertTrue(decodes(silence(0.4) + pcm16 + silence(0.4)))
        val cd = SoundModem(sampleRate = 44_100)
        val heard = cd.modulate(frame)
        assertTrue(decodes(FloatArray(5000) + heard, cd))
    }

    @Test
    fun noiseLouderThanTheSoundIsFine() {
        val sound = modem.modulate(frame)
        for (sigma in listOf(0.2, 0.8, 1.6)) {
            assertTrue("sigma $sigma", decodes(noise(silence(0.7) + sound + silence(0.7), sigma)))
        }
    }

    @Test
    fun aQuietPhoneFarAwayIsHeardAboveARoomsNoise() {
        val sound = scaled(modem.modulate(frame), 0.01f)
        assertTrue(decodes(noise(silence(0.5) + sound + silence(0.5), 0.003)))
    }

    @Test
    fun clippingFromAHotMicrophoneIsFine() {
        val loud = scaled(modem.modulate(frame), 12f).map { it.coerceIn(-1f, 1f) }.toFloatArray()
        assertTrue(decodes(loud))
    }

    /**
     * A clock that is off by 0.2% shifts the top tone by 37 Hz, still inside half the 100 Hz
     * tone spacing (ADR 0016). Real phone clocks are within about 0.01%.
     */
    @Test
    fun clocksThatRunFastOrSlowAreFollowed() {
        val sound = silence(0.5) + modem.modulate(frame) + silence(0.5)
        for (ratio in listOf(0.998, 0.999, 1.001, 1.002)) {
            assertTrue("clock ratio $ratio", decodes(stretched(sound, ratio)))
        }
    }

    @Test
    fun anEchoOfTheRoomIsFine() {
        val sound = modem.modulate(frame)
        for (delayMs in listOf(8, 20, 35)) {
            val d = modem.sampleRate * delayMs / 1000
            val echoed = FloatArray(sound.size + d) { n ->
                (sound.getOrElse(n) { 0f } + 0.4f * sound.getOrElse(n - d) { 0f })
            }
            assertTrue("echo after $delayMs ms", decodes(noise(echoed, 0.05)))
        }
    }

    @Test
    fun aSteadyWhistleAtOneOfTheTonesIsTolerated() {
        val sound = modem.modulate(frame)
        val hz = modem.profile.toneHz(7)
        val heard = FloatArray(sound.size) { (sound[it] + 0.3 * sin(2 * PI * hz * it / modem.sampleRate)).toFloat() }
        assertTrue(decodes(heard))
    }

    @Test
    fun speechAndMusicBelowTheBandDoNotMatter() {
        val sound = modem.modulate(frame)
        val heard = FloatArray(sound.size) { n ->
            val t = n.toDouble() / modem.sampleRate
            (sound[n] + 0.7 * sin(2 * PI * 300 * t) + 0.5 * sin(2 * PI * 1_800 * t) + 0.3 * sin(2 * PI * 5_000 * t)).toFloat()
        }
        assertTrue(decodes(heard))
    }

    @Test
    fun twoFramesInOneRecordingAreBothFound() {
        val other = SoundFrame.forWindow(ShortId(0x1A2B3C4DL), 117_650_162L, byteArrayOf(1, 2, 3, 4, 5, 6)).encode()
        val heard = silence(0.2) + modem.modulate(frame) + silence(0.5) + modem.modulate(other) + silence(0.2)
        val found = modem.demodulate(heard)
        assertEquals(2, found.size)
        assertTrue(found.any { it.contentEquals(frame) } && found.any { it.contentEquals(other) })
    }

    @Test
    fun aFrameCutOffHalfwayIsNotDecoded() {
        val sound = modem.modulate(frame)
        val cut = sound.copyOf(sound.size / 2) + silence(3.0)
        assertTrue(modem.demodulate(cut).isEmpty())
    }

    @Test
    fun silenceAndNoiseGiveNothing() {
        assertTrue(modem.demodulate(silence(6.0)).isEmpty())
        assertTrue(modem.demodulate(noise(silence(6.0), 0.3)).isEmpty())
        assertTrue(modem.demodulate(silence(1.0)).isEmpty()) // shorter than a frame
    }

    @Test
    fun damagedTonesAreRepaired() {
        val sound = modem.modulate(frame)
        val symbol = (modem.sampleRate * SoundModem.SYMBOL_MILLIS / 1000).toInt()
        val first = SoundModem.PREAMBLE.size
        // Wipe out four whole data tones, as a door slam or a cough might.
        for (k in listOf(3, 10, 17, 30)) {
            val from = (first + k) * symbol
            for (n in from until from + symbol) sound[n] = (0.8 * sin(2 * PI * 2_000.0 * n / modem.sampleRate)).toFloat()
        }
        assertTrue(decodes(sound))
    }

    @Test
    fun theAudibleProfileWorksToo() {
        val audible = SoundModem(profile = SoundProfile.AUDIBLE)
        assertTrue(decodes(noise(silence(0.3) + audible.modulate(frame) + silence(0.3), 0.3), audible))
        // ...and the two bands do not hear each other.
        assertTrue(modem.demodulate(audible.modulate(frame)).isEmpty())
        assertTrue(audible.demodulate(modem.modulate(frame)).isEmpty())
    }

    @Test
    fun theDefaultBandStaysWherePhonesCanPlayIt() {
        assertEquals(17_000.0, SoundProfile.NEAR_ULTRASOUND.toneHz(0), 0.0)
        assertEquals(18_500.0, SoundProfile.NEAR_ULTRASOUND.maxHz, 0.0)
    }

    @Test
    fun theReadingSaysHowLoudAndHowClearTheSoundWas() {
        val loud = modem.analyse(modem.modulate(frame))
        assertTrue("match ${loud.match}", loud.match > 0.9)
        // Played at 0.95 of full scale; the fades at the edges of each tone take about 1 dB.
        assertEquals(-1.2, loud.levelDb, 1.0)
        val quiet = modem.analyse(scaled(modem.modulate(frame), 0.1f))
        assertEquals(loud.levelDb - 20.0, quiet.levelDb, 0.5)
    }

    @Test
    fun theStartOfAFrameIsReportedBeforeTheWholeFrameHasArrived() {
        val heard = modem.analyse(modem.modulate(frame).copyOf(modem.sampleRate * 2))
        assertTrue(heard.frames.isEmpty())
        assertTrue("match ${heard.match}", heard.match > 0.9)
    }

    @Test
    fun noiseAndSilenceDoNotLookLikeTheStartOfAFrame() {
        val noisy = modem.analyse(noise(silence(6.0), 0.3))
        assertTrue("match ${noisy.match}", noisy.match < SoundModem.PREAMBLE_THRESHOLD)
        assertEquals(SoundModem.SILENCE_DB, modem.analyse(silence(6.0)).levelDb, 0.0)
    }

    @Test
    fun aBandThePhoneCannotReproduceIsRefused() {
        val e = runCatching { SoundModem(sampleRate = 32_000) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
    }
}
