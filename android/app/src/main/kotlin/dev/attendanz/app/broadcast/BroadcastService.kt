package dev.attendanz.app.broadcast

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import dev.attendanz.app.prepared.PreparedWorker
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.attendanz.app.AttendanzApp
import dev.attendanz.app.MainActivity
import dev.attendanz.app.R
import dev.attendanz.app.ble.AndroidAdvertiser
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.BroadcastDto
import dev.attendanz.app.net.api
import dev.attendanz.app.sound.AndroidSoundOut
import dev.attendanz.app.sound.SoundMode
import dev.attendanz.app.sound.Tier
import dev.attendanz.app.sound.effectiveSound
import dev.attendanz.app.sound.mediaVolumeWarning
import dev.attendanz.core.BroadcastSchedule
import dev.attendanz.core.ShortId
import dev.attendanz.core.SoundBroadcaster
import dev.attendanz.core.SoundModem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID

/** What the broadcasting phone is doing; shown on the home screen. */
sealed interface BroadcastStatus {
    data object Idle : BroadcastStatus

    data class Starting(val sessionId: String, val label: String, val note: String? = null) : BroadcastStatus

    data class Live(
        val sessionId: String,
        val label: String,
        val shortId: String,
        val window: Long,
        val nextChangeAtMillis: Long,
        val tier: Tier = Tier.LECTURE,
        /** What is playing now: the chosen mode, but never off for a Test. */
        val sound: SoundMode = SoundMode.OFF,
        /** Set if the speaker failed; Bluetooth carries on. */
        val soundProblem: String? = null,
        /** Set while sound plays with the media volume turned down. */
        val volumeWarning: String? = null,
        /** The text of this window's QR code, for the Show QR page. */
        val qrText: String = "",
        /** When it closes by itself, by server time. */
        val closesAtMillis: Long = 0,
        /** Set while the radio cannot broadcast (e.g. Bluetooth switched off); resumes by itself. */
        val problem: String? = null,
    ) : BroadcastStatus

    data class Stopped(val label: String, val reason: String) : BroadcastStatus
}

/**
 * Foreground service that broadcasts the session's rotating token over Bluetooth, changing
 * it at each 15-second window by server time, until the session ends or expires.
 *
 * The session secret is fetched here from the server (never passed in the Intent) and kept
 * only in memory.
 */
class BroadcastService : LifecycleService() {
    private var job: Job? = null
    private var startedHere = false
    private val advertiser by lazy { AndroidAdvertiser(this) }
    private val container get() = (application as AttendanzApp).container

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                finish(null)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION) ?: return START_NOT_STICKY
                val label = intent.getStringExtra(EXTRA_LABEL) ?: ""
                goForeground(label)
                job?.cancel()
                job = lifecycleScope.launch { run(sessionId, label) }
            }
        }
        return START_REDELIVER_INTENT
    }

    private suspend fun run(sessionId: String, label: String) {
        val status = container.broadcast
        status.value = BroadcastStatus.Starting(sessionId, label)
        // A session this phone started with no internet (ADR 0018) runs from what is stored.
        val local = localDetails(sessionId)
        startedHere = local != null
        val details = local ?: fetchDetails(sessionId, label) ?: return
        advertiser.problem()?.let { return finish(BroadcastStatus.Stopped(label, it.message)) }

        val schedule = BroadcastSchedule(
            UUID.fromString(details.sessionId),
            ShortId.parse(details.shortId),
            Base64.getDecoder().decode(details.secret),
            container.clock,
        )
        var expiresAt = OffsetDateTime.parse(details.expiresAt).toInstant().toEpochMilli()
        val tier = Tier.fromWire(details.tier)
        var soundProblem: String? = null // written by the sound coroutine, read by the loop below (both on the main thread)
        // The sound token (ADR 0016): follows the rep's choice while the session runs.
        val sound = lifecycleScope.launch {
            container.soundMode.collectLatest { chosen ->
                val profile = effectiveSound(tier, chosen).profile ?: return@collectLatest
                soundProblem = null
                try {
                    // Making the sound is heavy; on the main thread it made the live radar stutter.
                    withContext(Dispatchers.Default) {
                        SoundBroadcaster(schedule, AndroidSoundOut(), SoundModem(SOUND_SAMPLE_RATE, profile)).run()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    soundProblem = "The speaker could not play the sound token."
                }
            }
        }
        var advertising = false
        var lastWindow: Long? = null
        try {
            while (lifecycleScope.isActive) {
                // "+5 min" on the live screen moves the closing time while this runs.
                container.keptOpen.value?.let { (id, until) -> if (id == sessionId && until > expiresAt) expiresAt = until }
                if (container.clock.nowMillis() >= expiresAt) {
                    closeOffline(sessionId)
                    return finish(BroadcastStatus.Stopped(label, "Time is up. Attendance is closed."))
                }
                val frame = schedule.current()
                // Bluetooth can be switched off mid-session: pause, say so, resume when it is back.
                val problem = advertiser.problem()
                if (problem == null && !advertising) {
                    advertiser.start(frame.payload) { error -> finish(BroadcastStatus.Stopped(label, error)) }
                    advertising = true
                } else if (problem == null && frame.window != lastWindow) {
                    advertiser.update(frame.payload)
                } else if (problem != null && advertising) {
                    advertiser.stop()
                    advertising = false
                }
                val playing = effectiveSound(tier, container.soundMode.value)
                status.value = BroadcastStatus.Live(
                    sessionId = details.sessionId,
                    label = label,
                    shortId = details.shortId,
                    window = frame.window,
                    nextChangeAtMillis = frame.validUntilMillis,
                    tier = tier,
                    sound = playing,
                    soundProblem = soundProblem,
                    volumeWarning = if (playing == SoundMode.OFF) null else mediaVolumeWarning(this),
                    qrText = frame.qr.text(),
                    closesAtMillis = expiresAt,
                    problem = problem?.let { "Not broadcasting: ${it.message}" },
                )
                lastWindow = frame.window
                // Wake at the next window, and at least every 2 s to notice Bluetooth changes.
                delay(minOf(schedule.millisUntilNextFrame() + 30, 2_000, (expiresAt - container.clock.nowMillis()).coerceAtLeast(50)))
            }
        } finally {
            sound.cancel()
        }
    }

    /**
     * The server closes a session it timed itself. One started with no internet was timed here, so
     * the server is told: now if it can be reached, else with the report (ADR 0018).
     */
    private suspend fun closeOffline(sessionId: String) {
        if (!startedHere) return
        container.prepared.end(sessionId)
        container.scope.launch {
            try {
                api { container.api.endSession(sessionId) }
            } catch (_: ApiException) {
                // Reported by the worker when there is internet.
            }
            PreparedWorker.syncSoon(container.app)
        }
    }

    private suspend fun localDetails(sessionId: String): BroadcastDto? {
        val local = container.prepared.local(sessionId) ?: return null
        val now = container.clock.nowMillis()
        if (now >= local.expiresAtMillis) return null
        return BroadcastDto(
            sessionId = local.sessionId,
            shortId = local.shortId,
            secret = Base64.getEncoder().encodeToString(local.secret),
            windowSeconds = 15,
            serverTimeMs = now,
            startedAt = Instant.ofEpochMilli(now).toString(),
            expiresAt = Instant.ofEpochMilli(local.expiresAtMillis).toString(),
            tier = Tier.LECTURE.wire,
            relayEnabled = false,
            lectureId = local.lectureId,
        )
    }

    /** The secret and server time. Retries while offline; stops if the server says no. */
    private suspend fun fetchDetails(sessionId: String, label: String): BroadcastDto? {
        while (true) {
            try {
                val sent = container.clock.wallMillis()
                val details = api { container.api.broadcast(sessionId) }
                container.clock.observe(details.serverTimeMs, sent, container.clock.wallMillis())
                return details
            } catch (e: ApiException) {
                if (e.code != null && e.code in 400..499) {
                    finish(BroadcastStatus.Stopped(label, e.message ?: "The session is not live."))
                    return null
                }
                container.broadcast.value = BroadcastStatus.Starting(sessionId, label, "Waiting for the network…")
                delay(5_000)
            }
        }
    }

    private fun finish(final: BroadcastStatus?) {
        advertiser.stop()
        job?.cancel()
        container.broadcast.value = final ?: BroadcastStatus.Idle
        lifecycleScope.launch { container.store.setBroadcast(null, null) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        advertiser.stop()
        super.onDestroy()
    }

    private fun goForeground(label: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Attendance broadcast", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notice)
            .setColor(getColor(R.color.signal))
            .setContentTitle("Taking attendance")
            .setContentText("Broadcasting for $label. Keep this phone in the room.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    companion object {
        private const val ACTION_START = "dev.attendanz.broadcast.START"
        private const val ACTION_STOP = "dev.attendanz.broadcast.STOP"
        private const val EXTRA_SESSION = "session_id"
        private const val EXTRA_LABEL = "label"
        private const val CHANNEL = "broadcast"
        private const val NOTIFICATION_ID = 1
        private const val SOUND_SAMPLE_RATE = 48_000

        fun start(context: Context, sessionId: String, label: String) {
            val intent = Intent(context, BroadcastService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_SESSION, sessionId)
                .putExtra(EXTRA_LABEL, label)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, BroadcastService::class.java).setAction(ACTION_STOP))
        }
    }
}
