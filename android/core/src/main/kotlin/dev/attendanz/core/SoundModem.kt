package dev.attendanz.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Which band the sound token uses (ADR 0016): 16 tones, each carrying 4 bits. */
class SoundProfile(val name: String, val baseHz: Double, val stepHz: Double) {
    fun toneHz(tone: Int): Double = baseHz + tone * stepHz

    val maxHz: Double get() = toneHz(TONES - 1)

    companion object {
        const val TONES = 16

        /** 18.0 - 19.5 kHz: barely audible to most adults. The default. */
        val NEAR_ULTRASOUND = SoundProfile("near-ultrasound", 18_000.0, 100.0)

        /** 1.5 - 4.5 kHz: a soft chirping, for phones or halls where near-ultrasound does not carry. */
        val AUDIBLE = SoundProfile("audible", 1_500.0, 200.0)
    }
}

/**
 * Turns the 13 bytes of a [SoundFrame] into sound and back (ADR 0016), in plain Kotlin.
 *
 * On the air: 8 preamble tones the listener uses to find the start, then the 13 data bytes
 * plus 8 Reed-Solomon bytes as 42 tones (high nibble first). Every tone lasts [TONE_MILLIS]
 * and is followed by a short silence, so a frame is about 2.5 seconds. Tones are faded in
 * and out so they do not click, and 100/200 Hz apart so each fits a whole number of cycles
 * in the listening window: the 16 tones do not leak into each other.
 *
 * The listener never trusts the sound itself: a decoded frame still has to carry the right
 * token, which only the server can check.
 */
class SoundModem(
    val sampleRate: Int = 48_000,
    val profile: SoundProfile = SoundProfile.NEAR_ULTRASOUND,
    private val amplitude: Float = 0.8f,
) {
    private val rs = ReedSolomon(PARITY_BYTES)
    private val toneSamples = (sampleRate * TONE_MILLIS / 1000.0).toInt()
    private val symbolSamples = (sampleRate * SYMBOL_MILLIS / 1000.0).toInt()
    private val fadeSamples = (sampleRate * FADE_MILLIS / 1000.0).toInt()
    private val searchStep = maxOf(1, symbolSamples / 24)

    init {
        require(sampleRate >= 16_000) { "sample rate too low" }
        require(profile.maxHz < sampleRate / 2.0 * 0.95) {
            "${profile.name} needs a sample rate above ${(profile.maxHz / 0.95 * 2).toInt()} Hz"
        }
    }

    val frameSamples: Int get() = (PREAMBLE.size + CODED_NIBBLES) * symbolSamples

    val frameSeconds: Double get() = frameSamples.toDouble() / sampleRate

    /** The sound for one frame: mono samples in -1..1. */
    fun modulate(frame: ByteArray): FloatArray {
        require(frame.size == SoundFrame.BYTES) { "a sound frame is ${SoundFrame.BYTES} bytes" }
        val coded = rs.encode(frame)
        val tones = PREAMBLE.toMutableList()
        for (b in coded) {
            tones += (b.toInt() shr 4) and 0xF
            tones += b.toInt() and 0xF
        }
        val out = FloatArray(tones.size * symbolSamples)
        for ((i, tone) in tones.withIndex()) {
            val w = 2.0 * PI * profile.toneHz(tone) / sampleRate
            val base = i * symbolSamples
            for (n in 0 until toneSamples) {
                val edge = minOf(n, toneSamples - 1 - n)
                val fade = if (edge >= fadeSamples) 1.0 else 0.5 - 0.5 * cos(PI * edge / fadeSamples)
                out[base + n] = (amplitude * fade * sin(w * n)).toFloat()
            }
        }
        return out
    }

    /**
     * Every valid frame (13 bytes, after repair) found in [samples], strongest first. Finds
     * a frame wherever it starts; returns an empty list for silence, noise or a frame cut
     * short.
     */
    fun demodulate(samples: FloatArray): List<ByteArray> {
        if (samples.size < frameSamples) return emptyList()
        val tones = Array(SoundProfile.TONES) { ToneSums(samples, profile.toneHz(it), sampleRate) }
        val last = samples.size - frameSamples

        // How well does each start position look like the preamble?
        val scores = ArrayList<Pair<Int, Double>>()
        var start = 0
        while (start <= last) {
            val score = preambleScore(tones, start)
            if (score >= PREAMBLE_THRESHOLD) scores += start to score
            start += searchStep
        }
        // Local maxima, best first.
        val peaks = scores.filter { (s, score) ->
            scores.none { (o, other) -> abs(o - s) < symbolSamples && (other > score || (other == score && o < s)) }
        }.sortedByDescending { it.second }

        val found = ArrayList<ByteArray>()
        for ((s, _) in peaks) {
            val frame = decodeAt(tones, s) ?: continue
            if (found.none { it.contentEquals(frame) }) found += frame
        }
        return found
    }

    private fun preambleScore(tones: Array<ToneSums>, start: Int): Double {
        var total = 0.0
        for ((i, tone) in PREAMBLE.withIndex()) {
            val from = start + i * symbolSamples
            var sum = 0.0
            var mine = 0.0
            for (k in tones.indices) {
                val e = tones[k].energy(from, toneSamples)
                sum += e
                if (k == tone) mine = e
            }
            if (sum < 1e-9) return 0.0
            total += mine / sum
        }
        return total / PREAMBLE.size
    }

    private fun decodeAt(tones: Array<ToneSums>, start: Int): ByteArray? {
        val nibbles = IntArray(CODED_NIBBLES)
        for (i in nibbles.indices) {
            val from = start + (PREAMBLE.size + i) * symbolSamples
            var best = 0
            var bestEnergy = -1.0
            for (k in tones.indices) {
                val e = tones[k].energy(from, toneSamples)
                if (e > bestEnergy) {
                    bestEnergy = e
                    best = k
                }
            }
            nibbles[i] = best
        }
        val coded = ByteArray(CODED_NIBBLES / 2) { ((nibbles[2 * it] shl 4) or nibbles[2 * it + 1]).toByte() }
        return rs.decode(coded)
    }

    /**
     * Running sums of x[n] * e^(-j*w*n), so the energy of one tone in any stretch of samples
     * is two subtractions: the whole search costs about 16 multiplications per sample.
     */
    private class ToneSums(samples: FloatArray, hz: Double, sampleRate: Int) {
        private val re = DoubleArray(samples.size + 1)
        private val im = DoubleArray(samples.size + 1)

        init {
            val w = 2.0 * PI * hz / sampleRate
            // Step by rotation instead of calling sin/cos for every sample.
            val stepRe = cos(w)
            val stepIm = sin(w)
            var cr = 1.0
            var ci = 0.0
            for (n in samples.indices) {
                val x = samples[n].toDouble()
                re[n + 1] = re[n] + x * cr
                im[n + 1] = im[n] - x * ci
                val nr = cr * stepRe - ci * stepIm
                ci = cr * stepIm + ci * stepRe
                cr = nr
                if (n and 0x3FF == 0x3FF) { // keep the rotation at unit length
                    val norm = Math.sqrt(cr * cr + ci * ci)
                    cr /= norm
                    ci /= norm
                }
            }
        }

        fun energy(from: Int, length: Int): Double {
            val a = re[from + length] - re[from]
            val b = im[from + length] - im[from]
            return a * a + b * b
        }
    }

    companion object {
        const val TONE_MILLIS = 40.0
        const val SYMBOL_MILLIS = 50.0
        const val FADE_MILLIS = 5.0
        const val PARITY_BYTES = 8
        const val CODED_NIBBLES = (SoundFrame.BYTES + PARITY_BYTES) * 2

        /** Known tones at the start of every frame; they do not repeat in a shifted copy. */
        val PREAMBLE: List<Int> = listOf(1, 14, 6, 9, 3, 12, 0, 15)

        /** Average share of the energy that must sit in the expected tone. Chance level is 1/16. */
        const val PREAMBLE_THRESHOLD = 0.5
    }
}
