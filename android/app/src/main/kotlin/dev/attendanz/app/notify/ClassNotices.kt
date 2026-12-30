package dev.attendanz.app.notify

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.gms.tasks.Task
import dev.attendanz.app.BuildConfig
import dev.attendanz.app.data.Store
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.AttendanzApi
import dev.attendanz.app.net.PushTokenBody
import dev.attendanz.app.net.api
import dev.attendanz.app.net.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** What the student has said about being told when a class opens. */
enum class NoticeChoice { NOT_LOADED, NOT_ASKED, ON, OFF }

/**
 * What a stored choice means. Someone who never chose gets notices on when they come from
 * Attendanz's own server alone (no Firebase, [viaGoogle] false), and is still asked when Google
 * would be involved: telling Google about a phone is a new flow of personal data (ADR 0033).
 */
fun noticeChoice(stored: String?, viaGoogle: Boolean): NoticeChoice = when (stored) {
    "on" -> NoticeChoice.ON
    "no" -> NoticeChoice.OFF
    else -> if (viaGoogle) NoticeChoice.NOT_ASKED else NoticeChoice.ON
}

/**
 * "EEE101 is open" notices. With a Firebase project (a google-services.json) Google delivers them
 * even to a closed app (ADR 0022) and the student is asked first; without one ([viaGoogle] false)
 * [ClassWatcher] shows them while the app's process is alive, on from the start (ADR 0033).
 * Before they are turned on nothing is asked of Google.
 */
class ClassNotices(private val app: Application, private val api: AttendanzApi, private val store: Store) {
    /** The choice can be offered in every build; only the delivery differs. */
    val available: Boolean = true

    /** Whether this build can use Google to reach a closed app. */
    val viaGoogle: Boolean = BuildConfig.FCM_APP_ID.isNotEmpty()
    val choice = MutableStateFlow(NoticeChoice.NOT_LOADED)

    /** Fires when a notice arrives, so an open Today page can look again. */
    val opened = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        if (viaGoogle) {
            FirebaseApp.initializeApp(
                app,
                FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FCM_APP_ID)
                    .setProjectId(BuildConfig.FCM_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FCM_SENDER_ID)
                    .setApiKey(BuildConfig.FCM_API_KEY)
                    .build(),
            )
        }
    }

    /** Read the choice. If it is on, tell the server this phone's address again, in case it changed. */
    suspend fun load() {
        choice.value = fromStored(store.notices())
        if (viaGoogle && choice.value == NoticeChoice.ON) {
            try {
                register()
            } catch (_: ApiException) {
                // Next time the app opens.
            }
        }
    }

    suspend fun turnOn() {
        if (viaGoogle) register()
        choose(NoticeChoice.ON)
    }

    /** Android's own permission question is put once, so it is not asked again at every start. */
    suspend fun permissionAsked(): Boolean = store.noticePermissionAsked()

    suspend fun markPermissionAsked() = store.setNoticePermissionAsked()

    /** "Not now", or the switch in Me. The choice stands even if the server cannot be told. */
    suspend fun decline() {
        val was = choice.value
        choose(NoticeChoice.OFF)
        if (viaGoogle && was == NoticeChoice.ON) forget()
    }

    /** On signing out: this phone stops getting the student's notices. Never fails. */
    suspend fun turnOff() {
        if (viaGoogle && fromStored(store.notices()) == NoticeChoice.ON) forget()
        choice.value = noticeChoice(null, viaGoogle)
        store.setNotices(null)
    }

    /** Google gave this phone a new address: its Firebase installation id. */
    suspend fun onNewAddress(address: String) {
        if (fromStored(store.notices()) == NoticeChoice.ON) save(address)
    }

    private suspend fun register() {
        val address = withTimeoutOrNull(WAIT_MILLIS) {
            FirebaseMessaging.getInstance().register().result()?.let { FirebaseInstallations.getInstance().id.result()?.getOrNull() }
        } ?: throw ApiException(null, "Google's notification service did not answer. Check your connection and try again.")
        save(address)
    }

    private suspend fun save(token: String) = api {
        val r = api.savePushToken(PushTokenBody(token))
        if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
    }

    /** Both ends, each on its own: with either gone, no notice can arrive. */
    private suspend fun forget() {
        withTimeoutOrNull(FORGET_MILLIS) {
            try {
                api.forgetPushToken()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline. Google is told below, and the server drops the address when it fails.
            }
        }
        withTimeoutOrNull(FORGET_MILLIS) {
            FirebaseMessaging.getInstance().unregister().result()
            // The id itself too: turning notices off leaves nothing of this phone with Google.
            FirebaseInstallations.getInstance().delete().result()
        }
    }

    private suspend fun choose(c: NoticeChoice) {
        choice.value = c
        store.setNotices(
            when (c) {
                NoticeChoice.ON -> "on"
                NoticeChoice.OFF -> "no"
                else -> null
            },
        )
    }

    private fun fromStored(s: String?) = noticeChoice(s, viaGoogle)

    private companion object {
        const val WAIT_MILLIS = 20_000L
        const val FORGET_MILLIS = 5_000L
    }
}

/** What the task gave (which may itself be null), or null if it failed. */
private suspend fun <T> Task<T>.result(): Result<T>? = suspendCancellableCoroutine { k ->
    addOnCompleteListener { if (k.isActive) k.resume(if (it.isSuccessful) Result.success(it.result) else null) }
}
