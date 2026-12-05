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
import dev.attendanz.core.KeyInvalidated
import dev.attendanz.core.ServerRefused
import dev.attendanz.core.ShortId
import dev.attendanz.core.SigningCancelled
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A class heard nearby, ready to check in to. */
data class Nearby(val shortId: ShortId, val label: String, val signal: String)

/** The student's check-in: scan for the class, sign with the fingerprint, send or queue. */
class CheckinViewModel(
    private val c: AppContainer,
    private val scanner: Scanner,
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
            sessions = try {
                api { c.api.activeSessions() }
            } catch (e: ApiException) {
                null
            }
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
    }

    private fun known(): Set<ShortId>? = sessions?.map { ShortId.parse(it.shortId) }?.toSet()

    private fun labelFor(shortId: ShortId): String =
        sessions?.firstOrNull { it.shortId == shortId.hex }?.let { "${it.courseCode.uppercase()} · ${it.courseTitle}" }
            ?: "Class nearby (code ${shortId.hex})"

    private fun updateNearby() {
        nearby = collector.inRange(c.clock.nowMillis(), known()).map {
            Nearby(it.shortId, labelFor(it.shortId), signalWords(it.rssi))
        }
    }

    fun checkIn(target: Nearby) {
        if (busy) return
        // The freshest advert for that class, so the token is in date.
        val heard = collector.inRange(c.clock.nowMillis()).firstOrNull { it.shortId == target.shortId } ?: run {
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

        fun signalWords(rssi: Int) = when {
            rssi >= -70 -> "strong signal"
            rssi >= -85 -> "fair signal"
            else -> "weak signal"
        }
    }
}
