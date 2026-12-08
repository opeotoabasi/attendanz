package dev.attendanz.app.sound

import dev.attendanz.core.SoundEars
import dev.attendanz.core.SoundFrame
import dev.attendanz.core.SoundModem
import dev.attendanz.core.SoundProfile
import kotlin.math.roundToInt

/** What this phone hears in one band, for the sound test card. */
data class SoundTestLine(
    val profile: SoundProfile,
    /** How much it sounds like the start of a message, 0..100. */
    val matchPercent: Int,
    /** Loudness of the tones: 0 is the loudest the microphone records, so -20 is louder than -50. */
    val levelDb: Int,
    /** Seconds of listening since a whole message was last read; null if none yet. */
    val secondsSinceMessage: Int?,
) {
    fun words(): String {
        val name = if (profile.name == SoundProfile.AUDIBLE.name) "Audible" else "Near-ultrasound"
        val message = secondsSinceMessage?.let { "message read $it s ago" } ?: "no message read yet"
        val needed = (SoundModem.PREAMBLE_THRESHOLD * 100).roundToInt()
        return "$name: $message · match $matchPercent% (needs $needed%) · level $levelDb dB"
    }
}

/**
 * Testing builds only: turns microphone chunks into a reading per band, so range can be
 * tuned with numbers. Keeps no sound beyond what [SoundEars] holds in memory.
 */
class SoundTestMeter(sampleRate: Int) {
    private val ears = SoundEars(sampleRate)
    private val lastMessageAt = HashMap<String, Double>()

    fun feed(chunk: FloatArray): List<SoundTestLine> {
        ears.feed(chunk)
        val now = ears.secondsHeard
        return ears.heardBands().map { (profile, heard) ->
            if (heard.frames.any { SoundFrame.decode(it) != null }) lastMessageAt[profile.name] = now
            SoundTestLine(
                profile = profile,
                matchPercent = (heard.match * 100).roundToInt(),
                levelDb = heard.levelDb.roundToInt(),
                secondsSinceMessage = lastMessageAt[profile.name]?.let { (now - it).toInt() },
            )
        }
    }
}
