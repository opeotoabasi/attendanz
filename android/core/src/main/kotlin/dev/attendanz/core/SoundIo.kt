package dev.attendanz.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/** The student's microphone (Android: AudioRecord). Collecting the flow starts recording; cancelling stops it. */
interface SoundIn {
    val sampleRate: Int

    /** Chunks of mono samples in -1..1, in order, with no gaps. */
    fun chunks(): Flow<FloatArray>
}

/** The broadcasting phone's speaker (Android: AudioTrack). */
interface SoundOut {
    /** Plays [samples] and returns when they have finished (or the coroutine is cancelled). */
    suspend fun play(samples: FloatArray, sampleRate: Int)
}

/**
 * Listens to a stream of microphone chunks and says when a sound frame was heard. Keeps the
 * last few seconds of sound in memory, nothing else: sound is never saved or sent (ADR 0019).
 *
 * It looks twice a second, so keeping one frame and a second more is enough to catch every
 * whole frame; keeping more only costs memory and time.
 */
class SoundListener(private val modem: SoundModem) {
    private val keep = ((modem.frameSeconds + 1.0) * modem.sampleRate).toInt()
    private val tryEvery = modem.sampleRate / 2
    private var buffer = FloatArray(0)
    private var sinceTry = 0
    var secondsHeard = 0.0
        private set

    val profile: SoundProfile get() = modem.profile

    /** How well the band was heard the last time it was looked at; null before the first look. */
    var last: SoundAnalysis? = null
        private set

    /** The first valid frame once enough sound has arrived, else null. */
    fun feed(chunk: FloatArray): SoundFrame? {
        buffer = (buffer + chunk).let { if (it.size > keep) it.copyOfRange(it.size - keep, it.size) else it }
        sinceTry += chunk.size
        secondsHeard += chunk.size.toDouble() / modem.sampleRate
        if (sinceTry < tryEvery) return null
        sinceTry = 0
        val analysis = modem.analyse(buffer)
        last = analysis
        return analysis.frames.firstNotNullOfOrNull { SoundFrame.decode(it) }
    }

    fun clear() {
        buffer = FloatArray(0)
        sinceTry = 0
    }
}

/**
 * Listens in every band at once, because the student's phone does not know which one the
 * rep chose. Each band keeps its own short memory of the sound; nothing is saved.
 */
class SoundEars(
    private val sampleRate: Int,
    profiles: List<SoundProfile> = listOf(SoundProfile.NEAR_ULTRASOUND, SoundProfile.AUDIBLE),
) {
    private val listeners = profiles.map { SoundListener(SoundModem(sampleRate, it)) }

    val secondsHeard: Double get() = listeners.maxOf { it.secondsHeard }

    /** The latest [SoundAnalysis] of each band that has been looked at. */
    fun heardBands(): List<Pair<SoundProfile, SoundAnalysis>> =
        listeners.mapNotNull { l -> l.last?.let { l.profile to it } }

    /** A frame from any band, once enough sound has arrived to find one; else null. */
    fun feed(chunk: FloatArray): SoundFrame? = listeners.mapNotNull { it.feed(chunk) }.firstOrNull()
}

/**
 * Listens on [source] until a sound frame is heard or [maxSeconds] of sound have gone by
 * (counted in samples, not by the clock). Null if nothing was heard.
 */
suspend fun listenForSoundFrame(
    source: SoundIn,
    profiles: List<SoundProfile> = listOf(SoundProfile.NEAR_ULTRASOUND, SoundProfile.AUDIBLE),
    maxSeconds: Double = 20.0,
): SoundFrame? {
    val ears = SoundEars(source.sampleRate, profiles)
    return source.chunks().mapNotNull { chunk ->
        ears.feed(chunk) ?: if (ears.secondsHeard >= maxSeconds) NOTHING else null
    }.firstOrNull()?.takeIf { it !== NOTHING }
}

private val NOTHING = SoundFrame(ShortId(0), 0, ByteArray(Signal.AUDIO.tokenBytes))

/**
 * Plays the current window's sound frame again and again while a session broadcasts. The
 * frame changes with the window; a new one is made only when the window changes.
 */
class SoundBroadcaster(
    private val schedule: BroadcastSchedule,
    private val out: SoundOut,
    private val modem: SoundModem,
    private val pauseMillis: Long = 500,
) {
    suspend fun run() {
        var window = -1L
        var samples = FloatArray(0)
        while (coroutineContext.isActive) {
            val frame = schedule.current()
            if (frame.window != window) {
                window = frame.window
                samples = modem.modulate(frame.sound.encode())
            }
            out.play(samples, modem.sampleRate)
            delay(pauseMillis)
        }
    }
}
