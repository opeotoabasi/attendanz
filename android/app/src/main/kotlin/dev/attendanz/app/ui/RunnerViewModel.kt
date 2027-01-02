package dev.attendanz.app.ui

import dev.attendanz.app.net.ExtendBody
import dev.attendanz.app.net.MarkBody
import androidx.compose.runtime.mutableIntStateOf
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.AppContainer
import dev.attendanz.app.ble.AndroidAdvertiser
import dev.attendanz.app.broadcast.BroadcastService
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.CourseDto
import dev.attendanz.app.net.ArrivalDto
import dev.attendanz.app.net.RegisterRowDto
import dev.attendanz.app.net.SessionDto
import dev.attendanz.app.net.StartSessionBody
import dev.attendanz.app.net.api
import dev.attendanz.app.sound.SoundMode
import dev.attendanz.app.sound.Tier
import dev.attendanz.app.prepared.PreparedRecord
import dev.attendanz.core.LectureWindow
import dev.attendanz.app.prepared.PreparedWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.OffsetDateTime

/** Class rep / assistant: start, broadcast and end sessions (ADR 0013, 0014). */
class RunnerViewModel(private val c: AppContainer) : ViewModel() {
    var courses by mutableStateOf<List<CourseDto>?>(null)
        private set
    var running by mutableStateOf<List<SessionDto>>(emptyList())
        private set
    var checkedIn by mutableStateOf<Int?>(null)
        private set

    /** Everyone on the running session's course, with whether they have checked in. */
    var register by mutableStateOf<List<RegisterRowDto>>(emptyList())
        private set

    /** How many take the running session's course; null until known. */
    var students by mutableStateOf<Int?>(null)
        private set
    var toReview by mutableStateOf(0)
        private set

    /** The latest students in, newest first, for the live screen's list. */
    var latest by mutableStateOf<List<ArrivalDto>>(emptyList())
        private set

    /**
     * Arrivals the live screen has yet to show landing on the count. It shows
     * [checkedIn] minus these, and takes each out as its circle lands.
     */
    val landing = mutableStateListOf<ArrivalDto>()

    /** The students who have not checked in at all yet (those waiting for review have). */
    val notYet: List<RegisterRowDto> get() = register.filter { it.state == "absent" }
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    val broadcast = c.broadcast

    /** Sessions downloaded for starting with no internet (ADR 0018). */
    val prepared: StateFlow<List<PreparedRecord>> =
        c.prepared.records.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** True when the last refresh could not reach the server. */
    var offline by mutableStateOf(false)
        private set

    /** What the next session is started as (ADR 0015). */
    var tier by mutableStateOf(Tier.OPEN)
        private set

    val soundMode = c.soundMode

    /** How long the next session stays open. */
    var minutes by mutableIntStateOf(DEFAULT_MINUTES)
        private set

    fun chooseMinutes(m: Int) {
        minutes = m
    }

    /** The whole time the running session was given, for the ring that runs down. */
    var openForMillis by mutableStateOf<Long?>(null)
        private set

    /** The last count of a session that has just closed, for its closing page. */
    var lastCount by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** "+5 min": students can check in for longer. Works with no internet for a session started here. */
    fun extend(sessionId: String, by: Int) = act {
        val millis = by * 60_000L
        val until = c.prepared.extend(sessionId, millis)
            ?: OffsetDateTime.parse(api { c.api.extendSession(sessionId, ExtendBody(by)) }.expiresAt).toInstant().toEpochMilli()
        openForMillis = openForMillis?.plus(millis)
        c.keptOpen.value = sessionId to until
    }

    fun chooseTier(t: Tier) {
        tier = t
    }

    /** Takes effect at once on a live session too (the service follows this setting). */
    fun chooseSound(mode: SoundMode) = c.setSoundMode(mode)

    private var poll: Job? = null

    init {
        refresh()
        viewModelScope.launch {
            c.broadcast.collect { s ->
                val id = (s as? BroadcastStatus.Live)?.sessionId
                if (id == null) {
                    poll?.cancel()
                    poll = null
                    checkedIn?.let { n -> lastCount = n to (students ?: 0) }
                    checkedIn = null
                    register = emptyList()
                    students = null
                    toReview = 0
                    latest = emptyList()
                    landing.clear()
                } else if (poll == null) {
                    lastCount = null
                    poll = viewModelScope.launch { pollAttendance(id) }
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                // Tell the server about sessions started with no internet, and fetch the next 24 hours.
                try {
                    c.prepared.sync()
                } catch (e: ApiException) {
                    if (e.offline) throw e // the real calls below say so; other problems must not block them
                }
                courses = api { c.api.courses() }.filter { it.runs }
                running = api { c.api.runningSessions() }
                offline = false
                message = null
                if (courses?.isNotEmpty() == true) PreparedWorker.schedule(c.app)
            } catch (e: ApiException) {
                offline = e.offline
                message = e.message
            }
            // Resume a broadcast this phone was running before the app restarted.
            val saved = c.store.broadcast()
            if (saved != null && c.broadcast.value == BroadcastStatus.Idle && running.any { it.sessionId == saved.first }) {
                message = "Your session for ${saved.second} is still live. Tap \"Broadcast here\" to resume."
            }
        }
    }

    /** Server time for a phone wall-clock reading (the countdown uses the server clock). */
    fun serverNowFrom(wallMillis: Long): Long = wallMillis + c.clock.offsetMillis

    fun runningFor(courseId: String): SessionDto? = running.firstOrNull { it.courseId == courseId }

    /** Checks the phone can broadcast; returns the problem in words, or null. */
    fun broadcastProblem(context: Context): String? = AndroidAdvertiser(context).problem()?.message

    /** Start a session for a planned lecture, or unscheduled if [lectureId] is null. */
    fun start(context: Context, courseId: String, courseCode: String, lectureId: String?, onStarted: () -> Unit = {}) = act {
        val label = courseCode.uppercase()
        val session = try {
            api { c.api.startSession(StartSessionBody(courseId = courseId, lectureId = lectureId, tier = tier.wire, minutes = minutes)) }
        } catch (e: ApiException) {
            // No internet: a planned lecture downloaded earlier can still be started (ADR 0018).
            val ready = if (e.offline && lectureId != null) c.prepared.startable(lectureId) else null
            if (ready == null) {
                throw if (e.offline && lectureId != null) {
                    ApiException(null, "No internet, and this lecture was not downloaded earlier. Connect and try again.")
                } else {
                    e
                }
            }
            startOffline(context, ready)
            onStarted()
            return@act
        }
        openForMillis = minutes * 60_000L
        c.store.setBroadcast(session.sessionId, label)
        BroadcastService.start(context.applicationContext, session.sessionId, label)
        running = api { c.api.runningSessions() }
        onStarted()
    }

    /** Start a downloaded lecture with no internet. Always a Lecture session (ADR 0018). */
    fun startPrepared(context: Context, record: PreparedRecord) = act {
        c.prepared.problem(record)?.let { throw ApiException(null, it) }
        startOffline(context, record)
    }

    /** Carry on broadcasting a session this phone started with no internet (after a restart). */
    fun resumePrepared(context: Context, record: PreparedRecord) = act {
        c.store.setBroadcast(record.sessionId, record.courseCode.uppercase())
        BroadcastService.start(context.applicationContext, record.sessionId, record.courseCode.uppercase())
    }

    private suspend fun startOffline(context: Context, record: PreparedRecord) {
        val started = c.prepared.start(record, minutes * 60_000L)
        openForMillis = minutes * 60_000L
        val label = started.courseCode.uppercase()
        c.store.setBroadcast(started.sessionId, label)
        BroadcastService.start(context.applicationContext, started.sessionId, label)
        PreparedWorker.syncSoon(c.app) // tells the server as soon as there is a network
        message = "Started with no internet, as an Open class. The server is told when you are back online." +
            if (tier != Tier.OPEN) " Other kinds of class need the internet to start." else ""
    }

    /** Why a downloaded lecture cannot be started at [serverNow], or null. */
    fun problemFor(record: PreparedRecord, serverNow: Long): String? =
        LectureWindow.problem(serverNow, record.lectureStartsAtMillis, record.lectureEndsAtMillis)

    fun resume(context: Context, session: SessionDto) = act {
        val label = session.courseCode.uppercase()
        c.store.setBroadcast(session.sessionId, label)
        BroadcastService.start(context.applicationContext, session.sessionId, label)
    }

    /** End the session for everyone (server), then stop broadcasting here. */
    fun end(context: Context, sessionId: String, onEnded: () -> Unit = {}) = act {
        try {
            api { c.api.endSession(sessionId) }
        } catch (e: ApiException) {
            // A session this phone started with no internet can be ended with none too.
            if (!e.offline || c.prepared.local(sessionId) == null) throw e
        }
        c.prepared.end(sessionId)
        PreparedWorker.syncSoon(c.app)
        if ((c.broadcast.value as? BroadcastStatus.Live)?.sessionId == sessionId) {
            BroadcastService.stop(context.applicationContext)
        }
        running = try {
            api { c.api.runningSessions() }
        } catch (e: ApiException) {
            running.filter { it.sessionId != sessionId }
        }
        onEnded()
    }

    /** Stop broadcasting on this phone only; the session stays live (resume elsewhere). */
    fun stopHere(context: Context) {
        BroadcastService.stop(context.applicationContext)
    }

    fun dismissStopped() {
        if (c.broadcast.value is BroadcastStatus.Stopped) c.broadcast.value = BroadcastStatus.Idle
    }

    private suspend fun pollAttendance(sessionId: String) {
        while (viewModelScope.isActive) {
            refreshArrivals(sessionId)
            delay(ARRIVALS_EVERY_MILLIS)
        }
    }

    /**
     * The newest check-ins only, so it can be asked for every few seconds on little data. Asks
     * again for the last few seconds each time (a check-in is dated before it is saved) and
     * skips the ones already seen.
     */
    private suspend fun refreshArrivals(sessionId: String) {
        try {
            val first = checkedIn == null
            val after = latest.firstOrNull()?.let { OffsetDateTime.parse(it.receivedAt).minusSeconds(15).toString() }
            val r = api { c.api.arrivals(sessionId, after) }
            val fresh = unseen(r.arrivals, latest)
            students = r.students
            toReview = r.toReview
            // Both change together, so the number on screen never jumps ahead of the circles.
            if (!first) landing.addAll(fresh.reversed())
            checkedIn = r.checkedIn
            latest = (fresh + latest).take(KEEP_LATEST)
        } catch (e: ApiException) {
            // Keep what is on screen.
        }
    }

    /** Mark a student present by hand from the live screen (ADR 0041), then show it at once. */
    fun markHere(sessionId: String, row: RegisterRowDto, reason: MarkReason, note: String?) = act {
        api { c.api.mark(sessionId, MarkBody(row.userId, reason.wire, note)) }
        refreshAttendance(sessionId)
    }

    /** Who has and has not checked in; keeps the last answer if the server cannot be reached. */
    suspend fun refreshAttendance(sessionId: String) {
        try {
            val rows = api { c.api.sessionRegister(sessionId) }
            register = rows
        } catch (e: ApiException) {
            // keep what is on screen
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: ApiException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }
}

private const val ARRIVALS_EVERY_MILLIS = 3_000L

/** Enough to cover a burst while the phone was asking; the server lists at most 50. */
private const val KEEP_LATEST = 60

/** The arrivals in [newest] that are not in [seen], in the same order. */
fun unseen(newest: List<ArrivalDto>, seen: List<ArrivalDto>): List<ArrivalDto> {
    val known = seen.mapTo(HashSet()) { it.checkinId }
    return newest.filter { it.checkinId !in known }
}
