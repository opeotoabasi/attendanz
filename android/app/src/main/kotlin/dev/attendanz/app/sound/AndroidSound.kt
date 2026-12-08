package dev.attendanz.app.sound

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import dev.attendanz.core.SoundIn
import dev.attendanz.core.SoundOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

object SoundPermissions {
    fun hasMicrophone(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun hasCamera(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
}

/** [volumeWarning] for this phone's media stream, as it is now. */
fun mediaVolumeWarning(context: Context): String? {
    val audio = context.getSystemService(AudioManager::class.java) ?: return null
    return volumeWarning(
        audio.getStreamVolume(AudioManager.STREAM_MUSIC),
        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
    )
}

/** The broadcasting phone's speaker, through the media stream. */
class AndroidSoundOut : SoundOut {
    override suspend fun play(samples: FloatArray, sampleRate: Int) {
        val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            // MODE_STATIC has no "finished" callback worth the trouble: watch the play head.
            while (currentCoroutineContext().isActive && track.playbackHeadPosition < pcm.size - 1) delay(25)
        } finally {
            track.release()
        }
    }
}

/**
 * The student's microphone. Uses the source with the least processing where the phone offers
 * it (echo cancellation and noise suppression would damage the tones). Nothing is saved.
 */
class AndroidSoundIn(private val context: Context) : SoundIn {
    override val sampleRate: Int = RATES.firstOrNull { AudioRecord.getMinBufferSize(it, CHANNEL, ENCODING) > 0 } ?: 48_000

    private fun source(): Int {
        val unprocessed = context.getSystemService(AudioManager::class.java)
            ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
    }

    @SuppressLint("MissingPermission") // the caller asks first (SoundPermissions.hasMicrophone)
    override fun chunks(): Flow<FloatArray> = flow {
        check(SoundPermissions.hasMicrophone(context)) { "no microphone permission" }
        val buffer = maxOf(AudioRecord.getMinBufferSize(sampleRate, CHANNEL, ENCODING), sampleRate / 2)
        val record = AudioRecord(source(), sampleRate, CHANNEL, ENCODING, buffer)
        check(record.state == AudioRecord.STATE_INITIALIZED) { "the microphone could not be opened" }
        try {
            record.startRecording()
            val raw = ShortArray(sampleRate / 10)
            while (currentCoroutineContext().isActive) {
                val n = withContext(Dispatchers.IO) { record.read(raw, 0, raw.size) }
                if (n < 0) error("the microphone stopped (code $n)")
                if (n > 0) emit(FloatArray(n) { raw[it] / 32768f })
            }
        } finally {
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    private companion object {
        val RATES = listOf(48_000, 44_100)
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
