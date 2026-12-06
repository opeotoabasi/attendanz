package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.AppContainer
import dev.attendanz.app.ble.Scanner
import dev.attendanz.app.checkin.CheckinRecord
import dev.attendanz.app.checkin.describe
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.SessionDto
import dev.attendanz.app.net.api
import dev.attendanz.core.AdvertCollector
import dev.attendanz.core.CheckinAttempt
import dev.attendanz.core.HeardAdvert
import dev.attendanz.core.HeardSignal
import dev.attendanz.core.QrContent
import dev.attendanz.core.Signal
import dev.attendanz.core.SoundEars
import dev.attendanz.core.SoundIn
import dev.attendanz.core.KeyInvalidated
import dev.attendanz.core.ServerRefused
import dev.attendanz.core.ShortId
import dev.attendanz.core.SigningCancelled
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A class heard nearby, ready to check in to. [heard] says by which signals; a Test session
 * (needing Bluetooth and sound) not yet heard on both is flagged so the student can fix it.
 */
data class Nearby(
    val shortId: ShortId,
    val label: String,
    val signal: String,
    val heard: Set<Signal>,
    val isTest: Boolean,
) {
    val missingForTest: Boolean get() = isTest && !(Signal.BLE in heard && Signal.AUDIO in heard)
}

/** The student's check-in: scan for the class, sign with the fingerprint, send or queue. */
class CheckinViewModel(
    private val c: AppContainer,
    private val scanner: Scanner,
    private val soundIn: () -> SoundIn,
    private val onKeyLost: () -> Unit,
    private val onQueued: () -> Unit,
) : ViewModel() {
    var scanning by mutableStateOf(false)
        private set
    var nearby by mutableStateOf<List<Nearby>>(emptyList())
        private set

    /** Live sessions of the student's courses; null when offline (any class is accepted). */
    var sessions by mutableStateOf<List<SessionDto>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var outcome by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val waiting: StateFlow<Int> =
        c.db.checkins().waitingCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val recent: StateFlow<List<CheckinRecord>> =
        c.db.checkins().recent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val collector = AdvertCollector()

    /** The newest sound and QR proof heard for each class (kept in memory only, ADR 0019). */
    private val soundHeard = LinkedHashMap<ShortId, HeardSignal>()
    private val qrHeard = LinkedHashMap<ShortId, HeardSignal>()
    private var soundJob: Job? = null
    private var ticker: Job? = null

    var listeningForSound by mutableStateOf(false)
        private set

    /** A live Test needs sound as well as Bluetooth: the screen offers to listen. */
    val soundNeeded: Boolean get() = sessions?.any { it.tier == "test" } == true

    init {
        onQueued() // anything left from an earlier run is sent when the network allows
    }

    fun syncNow() = onQueued()
    private var scanJob: Job? = null

    /** Scan for up to a minute. Call after Bluetooth permissions are granted. */
    fun startScan() {
        scanner.problem()?.let {
            error = it.message
            return
        }
        error = null
        outcome = null
        collector.clear()
        nearby = emptyList()
        scanJob?.cancel()
        scanning = true
        scanJob = viewModelScope.launch {
            loadSessions()
            if (sessions?.isEmpty() == true) error = "None of your courses has a live session right now."
            val ticker = launch {
                while (true) {
                    updateNearby()
                    delay(1_000)
                }
            }
            try {
                withTimeoutOrNull(SCAN_MILLIS) {
                    scanner.adverts().collect { (payload, rssi) ->
                        HeardAdvert.from(payload, rssi, c.clock)?.let(collector::add)
                    }
                }
            } catch (e: IllegalStateException) {
                error = e.message
            } finally {
                ticker.cancel()
                updateNearby()
                scanning = false
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanning = false
        stopListening()
    }

    private suspend fun loadSessions() {
        sessions = try {
            api { c.api.activeSessions() }
        } catch (e: ApiException) {
            null
        }
    }

    /**
     * Listen for the sound token, in every band, for up to a minute. The microphone runs only
     * while this does; nothing is recorded, only a decoded frame is kept (ADR 0019). Call after
     * the microphone permission is granted and consent is current.
     */
    fun listenForSound() {
        if (listeningForSound) return
        error = null
        listeningForSound = true
        keepTicking()
        soundJob = viewModelScope.launch {
            try {
                val source = soundIn()
                val ears = SoundEars(source.sampleRate)
                withTimeoutOrNull(SCAN_MILLIS) {
                    source.chunks().collect { chunk ->
                        ears.feed(chunk)?.let { frame ->
                            val heard = HeardSignal.fromSound(frame, c.clock)
                            soundHeard[heard.shortId] = heard
                            updateNearby()
                        }
                    }
                }
            } catch (e: IllegalStateException) {
                error = e.message ?: "The microphone could not be used."
            } catch (e: SecurityException) {
                error = "Attendanz needs the microphone permission to hear the sound."
            } finally {
                listeningForSound = false
            }
        }
    }

    /** A message for the screen, from outside the view model (a refused permission). */
    fun say(message: String) {
        error = message
    }

    fun stopListening() {
        soundJob?.cancel()
        listeningForSound = false
    }

    /**
     * A scanned QR code. True if it is an Attendanz code (then the class is listed to check
     * in to); false for any other text, which is ignored.
     */
    fun onQrText(text: String): Boolean {
        val qr = QrContent.parse(text) ?: return false
        val heard = HeardSignal.fromQr(qr, c.clock)
        qrHeard[heard.shortId] = heard
        error = null
        outcome = null
        viewModelScope.launch {
            if (sessions == null) loadSessions()
            updateNearby()
        }
        keepTicking()
        return true
    }

    /** Heard signals expire (a token is good for about 45 s): keep the list honest. */
    private fun keepTicking() {
        if (ticker?.isActive == true) return
        ticker = viewModelScope.launch {
            while (scanning || listeningForSound || nearby.isNotEmpty()) {
                updateNearby()
                delay(1_000)
            }
        }
    }

    private fun known(): Set<ShortId>? = sessions?.map { ShortId.parse(it.shortId) }?.toSet()

    private fun labelFor(shortId: ShortId): String =
        sessions?.firstOrNull { it.shortId == shortId.hex }?.let { "${it.courseCode.uppercase()} · ${it.courseTitle}" }
            ?: "Class nearby (code ${shortId.hex})"

    private fun fresh(map: Map<ShortId, HeardSignal>, shortId: ShortId, now: Long): HeardSignal? =
        map[shortId]?.takeIf { now - it.heardAtMillis <= SIGNAL_MAX_AGE_MILLIS }

    private fun updateNearby() {
        val now = c.clock.nowMillis()
        val known = known()
        val ble = collector.inRange(now, known).associateBy { it.shortId }
        val ids = (ble.keys + soundHeard.keys + qrHeard.keys)
            .filter { known == null || it in known }
            .filter { it in ble || fresh(soundHeard, it, now) != null || fresh(qrHeard, it, now) != null }
        nearby = ids.sortedByDescending { ble[it]?.rssi ?: -100 }.map { id ->
            val heard = buildSet {
                if (id in ble) add(Signal.BLE)
                if (fresh(soundHeard, id, now) != null) add(Signal.AUDIO)
                if (fresh(qrHeard, id, now) != null) add(Signal.QR)
            }
            Nearby(
                shortId = id,
                label = labelFor(id),
                signal = ble[id]?.let { signalWords(it.rssi) + " · " } .orEmpty() + heardWords(heard),
                heard = heard,
                isTest = sessions?.firstOrNull { it.shortId == id.hex }?.tier == "test",
            )
        }
    }

    fun checkIn(target: Nearby) {
        if (busy) return
        // The freshest proof of each signal for that class, so every token is in date.
        val now = c.clock.nowMillis()
        val heard = listOfNotNull(
            collector.inRange(now).firstOrNull { it.shortId == target.shortId }?.toSignal(),
            fresh(soundHeard, target.shortId, now),
            fresh(qrHeard, target.shortId, now),
        ).ifEmpty {
            error = "Lost the signal for that class. Move closer and look again."
            return
        }
        busy = true
        error = null
        outcome = null
        c.signer.subtitle = target.label
        viewModelScope.launch {
            try {
                outcome = when (val a = c.checkins.checkIn(heard, target.label)) {
                    is CheckinAttempt.Done -> describe(a.result)
                    is CheckinAttempt.Queued -> {
                        onQueued()
                        "Saved on this phone. It is sent when you are back online; that must be within 24 hours of the class."
                    }
                    is CheckinAttempt.QueuedAfterFailure -> {
                        onQueued()
                        "The server did not answer in time, so it is saved on this phone and sent later. It may be reviewed by a person."
                    }
                    CheckinAttempt.NotBound -> "Set up this phone first."
                }
                stopScan()
            } catch (e: SigningCancelled) {
                error = e.message
            } catch (e: KeyInvalidated) {
                error = "This phone's key was wiped (fingerprints changed?). Set up this phone again."
                onKeyLost()
            } catch (e: ServerRefused) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    companion object {
        const val SCAN_MILLIS = 60_000L

        /** Older than this, a heard token would be stale: the server accepts about 45 s. */
        const val SIGNAL_MAX_AGE_MILLIS = 20_000L

        fun heardWords(heard: Set<Signal>): String = listOf(
            Signal.BLE to "Bluetooth",
            Signal.AUDIO to "sound",
            Signal.QR to "QR code",
        ).filter { it.first in heard }.joinToString(" + ") { it.second }

        fun signalWords(rssi: Int) = when {
            rssi >= -70 -> "strong signal"
            rssi >= -85 -> "fair signal"
            else -> "weak signal"
        }
    }
}
