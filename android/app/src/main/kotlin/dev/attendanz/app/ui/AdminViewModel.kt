package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.AdminStatsDto
import dev.attendanz.app.net.AdminUnlockBody
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.api

/**
 * The hidden stats screen (ADR 0035). The password is sent once and never kept; the pass the
 * server gives back lives in memory only and is dropped when the screen closes.
 */
class AdminViewModel(private val c: AppContainer) : ActionViewModel() {
    private var pass: String? = null

    var unlocked by mutableStateOf(false)
        private set
    var stats by mutableStateOf<AdminStatsDto?>(null)
        private set

    /** Null is today; otherwise a Nigerian day, yyyy-MM-dd. */
    var day by mutableStateOf<String?>(null)
        private set
    var interval by mutableIntStateOf(30)
        private set

    fun unlock(password: String) = act {
        try {
            pass = api { c.api.adminUnlock(AdminUnlockBody(password)) }.token
        } catch (e: ApiException) {
            message = friendly(e)
            return@act
        }
        unlocked = true
        fetch()
    }

    fun refresh() = act { fetch() }

    fun pickInterval(minutes: Int) {
        if (busy || minutes == interval) return
        interval = minutes
        refresh()
    }

    fun step(by: Int) {
        val shown = stats?.day ?: return
        val today = watDay(stats?.generatedAt ?: return)
        if (busy) return
        day = steppedDay(day ?: shown, today, by)
        refresh()
    }

    /** Forget the pass and what was shown. */
    fun lock() {
        pass = null
        unlocked = false
        stats = null
        day = null
    }

    private suspend fun fetch() {
        val p = pass ?: return
        try {
            val fresh = api { c.api.adminStats(p, day, interval) }
            if (pass != null) stats = fresh
        } catch (e: ApiException) {
            if (e.code == 403 && e.message == "admin_pass_required") {
                lock()
                message = "The pass ran out. Enter the password again."
            } else {
                message = friendly(e)
            }
        }
    }

    private fun friendly(e: ApiException): String? = when {
        e.code == 404 -> "This account cannot open the stats."
        e.code == 403 && e.message == "wrong password" -> "That is not the password."
        e.code == 429 -> "Too many wrong passwords. Try again in half an hour."
        else -> e.message
    }
}
