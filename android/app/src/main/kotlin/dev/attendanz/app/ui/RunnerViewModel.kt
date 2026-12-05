package dev.attendanz.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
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
import dev.attendanz.app.net.SessionDto
import dev.attendanz.app.net.StartSessionBody
import dev.attendanz.app.net.api
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Lecturer / class rep: start, broadcast and end sessions (ADR 0003). */
class RunnerViewModel(private val c: AppContainer) : ViewModel() {
    var courses by mutableStateOf<List<CourseDto>?>(null)
        private set
    var running by mutableStateOf<List<SessionDto>>(emptyList())
        private set
    var checkedIn by mutableStateOf<Int?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    val broadcast = c.broadcast
    private var poll: Job? = null

    init {
        refresh()
        viewModelScope.launch {
            c.broadcast.collect { s ->
                val id = (s as? BroadcastStatus.Live)?.sessionId
                if (id == null) {
                    poll?.cancel()
                    poll = null
                    checkedIn = null
                } else if (poll == null) {
                    poll = viewModelScope.launch { pollAttendance(id) }
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                courses = api { c.api.courses() }.filter { it.canRunSessions }
                running = api { c.api.runningSessions() }
                message = null
            } catch (e: ApiException) {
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

    fun runningFor(course: CourseDto): SessionDto? = running.firstOrNull { it.courseId == course.id }

    /** Checks the phone can broadcast; returns the problem in words, or null. */
    fun broadcastProblem(context: Context): String? = AndroidAdvertiser(context).problem()?.message

    fun start(context: Context, course: CourseDto) = act {
        val label = course.code.uppercase()
        val session = api { c.api.startSession(StartSessionBody(courseId = course.id)) }
        c.store.setBroadcast(session.sessionId, label)
        BroadcastService.start(context.applicationContext, session.sessionId, label)
        running = api { c.api.runningSessions() }
    }

    fun resume(context: Context, session: SessionDto) = act {
        val label = session.courseCode.uppercase()
        c.store.setBroadcast(session.sessionId, label)
        BroadcastService.start(context.applicationContext, session.sessionId, label)
    }

    /** End the session for everyone (server), then stop broadcasting here. */
    fun end(context: Context, sessionId: String) = act {
        api { c.api.endSession(sessionId) }
        BroadcastService.stop(context.applicationContext)
        running = api { c.api.runningSessions() }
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
            checkedIn = try {
                api { c.api.sessionCheckins(sessionId) }.size
            } catch (e: ApiException) {
                checkedIn
            }
            delay(10_000)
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
