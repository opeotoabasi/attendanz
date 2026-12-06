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
 */
class SoundListener(private val modem: SoundModem) {
    private val keep = ((modem.frameSeconds * 2 + 1.0) * modem.sampleRate).toInt()
    private val tryEvery = modem.sampleRate / 2
    private var buffer = FloatArray(0)
    private var sinceTry = 0
    var secondsHeard = 0.0
        private set

    /** The first valid frame once enough sound has arrived, else null. */
    fun feed(chunk: FloatArray): SoundFrame? {
        buffer = (buffer + chunk).let { if (it.size > keep) it.copyOfRange(it.size - keep, it.size) else it }
        sinceTry += chunk.size
        secondsHeard += chunk.size.toDouble() / modem.sampleRate
        if (sinceTry < tryEvery) return null
        sinceTry = 0
        return modem.demodulate(buffer).firstNotNullOfOrNull { SoundFrame.decode(it) }
    }

    fun clear() {
        buffer = FloatArray(0)
        sinceTry = 0
    }
}

/**
 * Listens on [source] until a sound frame is heard or [maxSeconds] of sound have gone by
 * (counted in samples, not by the clock). Null if nothing was heard.
 */
suspend fun listenForSoundFrame(source: SoundIn, profile: SoundProfile, maxSeconds: Double = 20.0): SoundFrame? {
    val listener = SoundListener(SoundModem(source.sampleRate, profile))
    return source.chunks().mapNotNull { chunk ->
        listener.feed(chunk) ?: if (listener.secondsHeard >= maxSeconds) NOTHING else null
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
