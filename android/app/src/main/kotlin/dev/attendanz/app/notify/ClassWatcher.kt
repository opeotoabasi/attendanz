package dev.attendanz.app.notify

import dev.attendanz.app.net.SessionDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.OffsetDateTime

/** What to do with the notices, given the classes the server lists as open. Plain logic, so it is tested. */
object NoticePlan {
    data class Open(val sessionId: String, val shortId: String, val notice: SessionNotice)

    data class Step(val show: List<Open>, val cancel: Set<String>)

    /**
     * Show a notice for each open class the student is not yet in and has not been told about;
     * take away the notices of classes they are in, or that have closed. While the app itself
     * is open the Today page says it, so nothing is shown (and what is up goes away).
     */
    fun make(open: List<SessionDto>, shown: Set<String>, done: Set<String>, appOpen: Boolean, nowMillis: Long): Step {
        val wanted = open.filter { !it.checkedIn && it.sessionId !in done && closes(it) > nowMillis }
        if (appOpen) return Step(emptyList(), shown)
        val wantedIds = wanted.map { it.sessionId }.toSet()
        return Step(
            show = wanted.filter { it.sessionId !in shown }.map { Open(it.sessionId, it.shortId, notice(it)) },
            cancel = shown - wantedIds,
        )
    }

    fun closes(s: SessionDto): Long = OffsetDateTime.parse(s.expiresAt).toInstant().toEpochMilli()

    private fun notice(s: SessionDto) = SessionNotice(s.sessionId, s.courseCode, s.courseTitle, closes(s))
}

/**
 * Tells the student a class is open without Firebase: while Attendanz's process is alive it asks
 * the server once a minute, and shows a notice (with a Check in button, a countdown, and a swipe
 * to dismiss) for each class they take that is open and they are not in. It goes when they check
 * in or the class closes. A phone that has stopped the app, or frozen it in the background, hears
 * nothing: only Firebase could wake it (ADR 0033). The rep who starts a class is already in it
 * (ADR 0023), so they get none.
 */
class ClassWatcher(
    private val scope: CoroutineScope,
    private val notices: ClassNotices,
    private val signedIn: () -> Boolean,
    private val activeSessions: suspend () -> List<SessionDto>,
    private val nowMillis: () -> Long,
    private val appOpen: () -> Boolean,
    private val show: (SessionNotice, Long) -> Unit,
    private val cancel: (String) -> Unit,
) {
    private val lock = Any()
    private val shown = mutableMapOf<String, String>() // session id -> short id
    private val done = mutableSetOf<String>() // checked in on this phone
    private val doneShort = mutableSetOf<String>()
    private var job: Job? = null

    /** Keep asking while the process lives. Safe to call again. */
    fun start() {
        synchronized(lock) {
            if (job?.isActive == true) return
            job = scope.launch {
                while (isActive) {
                    pollOnce()
                    delay(POLL_MILLIS)
                }
            }
        }
    }

    /** The app has just been left: look at once, so a class already open is not missed for a minute. */
    fun left() {
        scope.launch { pollOnce() }
    }

    suspend fun pollOnce() {
        if (notices.choice.value != NoticeChoice.ON || !signedIn()) return
        val now = nowMillis()
        val open = if (appOpen()) {
            emptyList() // nothing is shown while the app is open, so no need to ask
        } else {
            try {
                activeSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return // offline: try again next minute
            }
        }
        val step = synchronized(lock) {
            val doneIds = done + open.filter { it.shortId in doneShort }.map { it.sessionId }
            val step = NoticePlan.make(open, shown.keys, doneIds, appOpen(), now)
            step.show.forEach { shown[it.sessionId] = it.shortId }
            step.cancel.forEach { shown.remove(it) }
            step
        }
        step.cancel.forEach(cancel)
        step.show.forEach { show(it.notice, it.notice.closesAtMillis - now) }
    }

    /** The student checked in (or saved it to send later) to the class with this short id. */
    fun checkedIn(shortId: String) {
        val ids = synchronized(lock) {
            doneShort += shortId
            val mine = shown.filterValues { it == shortId }.keys.toList()
            done += mine
            mine.forEach { shown.remove(it) }
            mine
        }
        ids.forEach(cancel)
    }

    /** Signing out: nothing about this account stays on the screen. */
    fun reset() {
        val ids = synchronized(lock) {
            val all = shown.keys.toList()
            shown.clear()
            done.clear()
            doneShort.clear()
            job?.cancel()
            job = null
            all
        }
        ids.forEach(cancel)
    }

    private companion object {
        // Once a minute: a few kilobytes a day, and a class stays open for minutes.
        const val POLL_MILLIS = 60_000L
    }
}
