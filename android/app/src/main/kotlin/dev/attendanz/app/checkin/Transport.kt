package dev.attendanz.app.checkin

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.attendanz.app.net.AttendanzApi
import dev.attendanz.app.net.CheckinBatchBody
import dev.attendanz.app.net.errorDetail
import dev.attendanz.core.CheckinPayload
import dev.attendanz.core.CheckinResult
import dev.attendanz.core.CheckinTransport
import dev.attendanz.core.ServerRefused
import dev.attendanz.core.Unreachable
import retrofit2.HttpException
import java.io.IOException

/** POST /checkins, with failures in the terms the check-in logic understands. */
class ApiTransport(private val api: AttendanzApi) : CheckinTransport {
    override suspend fun send(items: List<CheckinPayload>): List<CheckinResult> = try {
        api.checkins(CheckinBatchBody(items)).results
    } catch (e: HttpException) {
        throw ServerRefused(e.code(), errorDetail(e.code(), e.response()?.errorBody()?.string()))
    } catch (e: IOException) {
        throw Unreachable(e)
    }
}

/** True if the phone has a network Android has confirmed reaches the internet. */
fun isOnline(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/** What a result means, in words for the student. */
fun describe(result: CheckinResult): String = when {
    result.accepted -> "Checked in."
    result.pendingReview -> "Recorded. A person will review this check-in."
    else -> "Not recorded: " + when (result.reason) {
        "not_enrolled" -> "you are not on this course's list. Ask your class rep."
        "not_paid" -> "your free months are over. Pay on the Today page to check in yourself, or ask your class rep to mark you present."
        "already_checked_in" -> "you have already checked in to this session."
        "unknown_session" -> "that session is not known (it may have ended)."
        "unknown_device", "bad_signature" -> "this phone's key was not accepted. Set up this phone again."
        "replayed_nonce" -> "the server already received this check-in earlier (the reply was lost). Ask your class rep to confirm."
        "offline_too_late" -> "it was sent more than 24 hours after the session ended."
        "outdated_format" -> "it was saved by an older version of the app. Check in again."
        "photo_lost" -> "the saved photo could not be read. Check in again."
        "malformed" -> "the app sent something the server could not read. Please report this."
        else -> result.reason ?: "unknown reason."
    }
}
