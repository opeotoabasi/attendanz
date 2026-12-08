package dev.attendanz.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class SoundIoTest {
    private val modem = SoundModem()
    private val shortId = ShortId(0x1A2B3C4DL)
    private val secret = ByteArray(32) { (it * 3).toByte() }
    private val sid = UUID.fromString("0b6f2a1e-3c4d-4e5f-8a9b-0c1d2e3f4a5b")

    /** A microphone fed from a recording, in chunks the size Android would give. */
    private class FakeMic(private val recording: FloatArray, override val sampleRate: Int = 48_000) : SoundIn {
        var chunksRead = 0

        override fun chunks(): Flow<FloatArray> = flow {
            var at = 0
            while (at < recording.size) {
                val end = minOf(at + 4_800, recording.size)
                chunksRead++
                emit(recording.copyOfRange(at, end))
                at = end
            }
        }
    }

    private fun frame(window: Long) =
        SoundFrame.forWindow(shortId, window, Token.derive(secret, sid, window, Signal.AUDIO))

    @Test
    fun listenerFindsTheFrameInAStreamAndStopsEarly() = runTest {
        val f = frame(117_650_161L)
        val recording = FloatArray(48_000 * 2) + modem.modulate(f.encode()) + FloatArray(48_000 * 20)
        val mic = FakeMic(recording)
        val heard = listenForSoundFrame(mic)
        assertNotNull(heard)
        assertEquals(shortId, heard!!.shortId)
        assertArrayEquals(f.token, heard.token)
        assertTrue("stopped listening once it had the frame", mic.chunksRead < 100)
    }

    @Test
    fun earsHearEitherBandWithoutBeingTold() = runTest {
        val f = frame(117_650_161L)
        for (profile in listOf(SoundProfile.NEAR_ULTRASOUND, SoundProfile.AUDIBLE)) {
            val tone = SoundModem(profile = profile).modulate(f.encode())
            val mic = FakeMic(FloatArray(20_000) + tone + FloatArray(48_000 * 3))
            val heard = listenForSoundFrame(mic)
            assertNotNull(profile.name, heard)
            assertArrayEquals(f.token, heard!!.token)
        }
    }

    /** The listener keeps only a little more than one frame, so every starting moment matters. */
    @Test
    fun aRepeatingFrameIsHeardWhereverListeningStarts() = runTest {
        val f = frame(117_650_161L)
        val once = modem.modulate(f.encode()) + FloatArray(24_000) // as broadcast: half a second between
        val onAir = once + once + once
        for (skipTenths in 0 until 55 step 3) {
            val mic = FakeMic(onAir.copyOfRange(skipTenths * 4_800 + 1_234, onAir.size))
            val heard = listenForSoundFrame(mic)
            assertNotNull("joined ${skipTenths / 10.0} s in", heard)
        }
    }

    @Test
    fun listenerGivesUpAfterTheTimeLimitInSamples() = runTest {
        val mic = FakeMic(FloatArray(48_000 * 60))
        assertNull(listenForSoundFrame(mic, maxSeconds = 10.0))
        assertTrue("read about 10 s of sound, not 60", mic.chunksRead in 100..110)
    }

    @Test
    fun listenerIgnoresAFrameFromAnotherVersion() = runTest {
        val other = ByteArray(SoundFrame.BYTES) { 5 } // version byte 5: not ours
        val mic = FakeMic(FloatArray(2_000) + modem.modulate(other) + FloatArray(48_000))
        assertNull(listenForSoundFrame(mic, maxSeconds = 6.0))
    }

    @Test
    fun broadcasterRepeatsTheFrameAndChangesItWithTheWindow() = runTest {
        val played = ArrayList<FloatArray>()
        val out = object : SoundOut {
            override suspend fun play(samples: FloatArray, sampleRate: Int) {
                played += samples
                kotlinx.coroutines.delay((samples.size * 1000L) / sampleRate)
            }
        }
        // The session clock follows virtual time, starting 1 s before a window boundary.
        val start = 117_650_160L * 15_000 + 14_000
        val clock = ServerClock(wallClock = { start + currentTime })
        val job = launch { SoundBroadcaster(BroadcastSchedule(sid, shortId, secret, clock), out, modem).run() }
        advanceTimeBy(12_000)
        runCurrent()
        job.cancel()
        assertTrue("played several times: ${played.size}", played.size >= 3)
        val windows = played.map { p ->
            SoundFrame.decode(modem.demodulate(p).single())!!.windowLow
        }
        assertEquals(117_650_160L % 65_536, windows.first().toLong())
        assertEquals(117_650_161L % 65_536, windows.last().toLong())
        assertTrue(windows.distinct().size == 2)
    }
}
