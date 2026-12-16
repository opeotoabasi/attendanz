package dev.attendanz.app.ui

import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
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
import dev.attendanz.app.net.MyCourseDto
import dev.attendanz.app.net.SessionDto
import dev.attendanz.app.security.KeyMode
import dev.attendanz.app.net.api
import dev.attendanz.core.AdvertCollector
import dev.attendanz.core.CheckinAttempt
import dev.attendanz.core.Gesture
import dev.attendanz.core.HeardAdvert
import dev.attendanz.core.HeardSignal
import dev.attendanz.core.QrContent
import dev.attendanz.core.Signal
import dev.attendanz.core.SoundEars
import dev.attendanz.core.SoundIn
import dev.attendanz.core.KeyInvalidated
import dev.attendanz.core.Selfies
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
import java.util.UUID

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
    /** An Open class: no fingerprint is asked for (ADR 0024). */
    val isOpen: Boolean = false,
) {
    val missingForTest: Boolean get() = isTest && !(Signal.BLE in heard && Signal.AUDIO in heard)
}

/** How a check-in ended, for the animation shown with it. */
enum class OutcomeKind { ACCEPTED, REVIEW, SAVED, REFUSED }

/** One check-in as the student sees it. [reference] is the server's, so it is null until it answers. */
data class Receipt(val label: String, val atMillis: Long, val signals: String, val reference: String?, val fingerprint: Boolean)

/** A short form of the server's check-in id, easy to read out: "ATZ-5360-919B". */
fun receiptNumber(checkinId: String): String =
    checkinId.filter { it != '-' }.take(8).uppercase().let { "ATZ-${it.take(4)}-${it.drop(4)}" }

/** A selfie wanted for [target], with the gesture to ask for. */
data class SelfieRequest(val target: Nearby, val gesture: Gesture)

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

    /** What kind of result [outcome] is, for its animation. */
    var outcomeKind by mutableStateOf(OutcomeKind.ACCEPTED)
        private set

    /** Changes with every new outcome, so its animation plays again. */
    var outcomeCount by mutableStateOf(0)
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

    /** Set while a selfie is wanted before the check-in can go (ADR 0020). */
    var selfieRequest by mutableStateOf<SelfieRequest?>(null)
        private set

    /** A selfie taken whose check-in could not go yet (signal lost): used on the next try. */
    private var takenSelfie: Pair<ShortId, ByteArray>? = null
    private var deviceNeedsSelfie = false
    private var newPhone = false

    /** A live Test needs sound as well as Bluetooth: the screen offers to listen. */
    val soundNeeded: Boolean get() = sessions?.any { it.tier == "test" } == true

    init {
        onQueued() // anything left from an earlier run is sent when the network allows
        viewModelScope.launch { refreshDeviceNeeds() }
    }

    /** Whether this phone needs a selfie every time; the server may have trusted it since. */
    private suspend fun refreshDeviceNeeds() {
        val me = c.userId ?: return
        c.devices.state(me)
        deviceNeedsSelfie = c.devices.needsSelfie(me)
        newPhone = c.devices.isNewPhone(me)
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
            launch { refreshDeviceNeeds() }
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
                    // Decoding takes tens of milliseconds twice a second. Never on the main
                    // thread: it froze the radar each time.
                    source.chunks().mapNotNull { ears.feed(it) }.flowOn(Dispatchers.Default).collect { frame ->
                        val heard = HeardSignal.fromSound(frame, c.clock)
                        soundHeard[heard.shortId] = heard
                        updateNearby()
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

    /** What the last check-in was, for its result page. */
    var receipt by mutableStateOf<Receipt?>(null)
        private set

    /** The student's attendance per course this semester; empty until loaded. */
    var semester by mutableStateOf<List<MyCourseDto>>(emptyList())
        private set

    /** Back to Today after a result has been read. */
    fun clearOutcome() {
        outcome = null
        nearby = emptyList()
        error = null
        refreshToday()
    }

    /** What Today shows: the sessions open now, and the semester so far. */
    fun refreshToday() {
        viewModelScope.launch { loadSessions() }
        viewModelScope.launch {
            try {
                semester = api { c.api.myAttendance() }
            } catch (e: ApiException) {
                // Keep the last figures.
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
                isTest = tierOf(id) == "test",
                isOpen = tierOf(id) == "open",
            )
        }
    }

    private fun tierOf(shortId: ShortId): String? = sessions?.firstOrNull { it.shortId == shortId.hex }?.tier

    /**
     * Check in to [target], asking for a selfie first when one is needed. [photosAllowed] is
     * false until the current consent text is agreed: then no photo is taken and the
     * check-in goes to review.
     */
    fun checkIn(target: Nearby, photosAllowed: Boolean) {
        if (busy) return
        val kept = takenSelfie?.takeIf { it.first == target.shortId }?.second
        val me = c.userId
        val wanted = photosAllowed && me != null &&
            Selfies.needed(tierOf(target.shortId), target.shortId, UUID.fromString(me), newPhone, deviceNeedsSelfie)
        if (kept == null && wanted) {
            // Keep hearing the class while the photo is taken: the tokens change every 15 s.
            if (!scanning && Signal.BLE in target.heard) startScan()
            if (Signal.AUDIO in target.heard) listenForSound()
            error = null
            outcome = null
            selfieRequest = SelfieRequest(target, Selfies.gestureFor(target.shortId, UUID.fromString(me)))
            return
        }
        send(target, kept)
    }

    fun onSelfie(photo: ByteArray) {
        val request = selfieRequest ?: return
        selfieRequest = null
        takenSelfie = request.target.shortId to photo
        send(request.target, photo)
    }

    /** The student chooses to check in with no photo: it is reviewed without one. */
    fun skipSelfie() {
        val request = selfieRequest ?: return
        selfieRequest = null
        send(request.target, null)
    }

    fun cancelSelfie() {
        selfieRequest = null
    }

    /** The freshest proof of each signal for that class, so every token is in date. */
    private fun proofsFor(shortId: ShortId): List<HeardSignal> {
        val now = c.clock.nowMillis()
        return listOfNotNull(
            collector.inRange(now).firstOrNull { it.shortId == shortId }?.toSignal(),
            fresh(soundHeard, shortId, now),
            fresh(qrHeard, shortId, now),
        )
    }

    private fun send(target: Nearby, selfie: ByteArray?) {
        if (busy) return
        busy = true
        error = null
        outcome = null
        c.signer.subtitle = target.label
        val me = c.userId
        viewModelScope.launch {
            try {
                // Just back from the camera, a signal may need a moment to be heard again.
                if (selfie != null) {
                    withTimeoutOrNull(HEAR_AGAIN_MILLIS) {
                        while (!proofsFor(target.shortId).map { it.signal }.containsAll(target.heard)) delay(300)
                    }
                }
                val heard = proofsFor(target.shortId)
                if (heard.isEmpty()) {
                    error = "Lost the signal for that class. Move closer and look again."
                    return@launch
                }
                val open = tierOf(target.shortId) == "open"
                if (open && me != null && c.devices.openKeyMissing(me)) {
                    // Once, for a phone set up before Open classes: after this, no fingerprint.
                    c.signer.open = false
                    try {
                        c.devices.addOpenKey(me, c.signer::sign)
                    } catch (e: ApiException) {
                        // Checked in with the fingerprint this time; tried again next time.
                    }
                }
                c.signer.open = open
                val attempt = c.checkins.checkIn(heard, target.label, selfie)
                outcomeKind = when {
                    attempt is CheckinAttempt.Done && attempt.result.accepted -> OutcomeKind.ACCEPTED
                    attempt is CheckinAttempt.Done && attempt.result.pendingReview -> OutcomeKind.REVIEW
                    attempt is CheckinAttempt.Queued || attempt is CheckinAttempt.QueuedAfterFailure -> OutcomeKind.SAVED
                    else -> OutcomeKind.REFUSED
                }
                val done = (attempt as? CheckinAttempt.Done)?.result
                // In (or saved to send): the "class is open" notice has done its work.
                if (outcomeKind != OutcomeKind.REFUSED) c.watcher.checkedIn(target.shortId.hex)
                receipt = Receipt(
                    label = target.label,
                    atMillis = c.clock.nowMillis(),
                    signals = heardWords(heard.map { it.signal }.toSet()),
                    reference = done?.checkinId?.let(::receiptNumber),
                    fingerprint = c.signer.usedFingerprint,
                )
                outcomeCount++
                outcome = when (val a = attempt) {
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
                takenSelfie = null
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
        private const val HEAR_AGAIN_MILLIS = 6_000L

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
