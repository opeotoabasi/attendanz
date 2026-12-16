package dev.attendanz.app.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.attendanz.app.AttendanzApp
import dev.attendanz.app.MainActivity
import dev.attendanz.app.R
import dev.attendanz.app.net.ApiException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Receives "a class has opened" and shows it, with a Check in button. */
// Lint looks for onNewToken, which onRegistered has replaced.
@SuppressLint("MissingFirebaseInstanceTokenRefresh")
class NoticeService : FirebaseMessagingService() {
    private val container get() = (application as AttendanzApp).container

    // Called on a worker thread, so reading the saved settings may wait.
    override fun onMessageReceived(message: RemoteMessage) {
        val (on, now) = runBlocking {
            (container.store.notices() == "on") to System.currentTimeMillis() + container.store.clockOffset()
        }
        if (!on) return
        val notice = SessionNotice.from(message.data, now) ?: return
        show(this, notice, notice.closesAtMillis - now)
        container.notices.opened.tryEmit(Unit)
    }

    override fun onRegistered(installationId: String) {
        container.scope.launch {
            if (!container.tokens.signedIn) container.load()
            if (!container.tokens.signedIn) return@launch
            try {
                container.notices.onNewAddress(installationId)
            } catch (_: ApiException) {
                // The app sends it again when it is next opened.
            }
        }
    }

    companion object {
        private const val CHANNEL = "class_sessions"

        // Checked: areNotificationsEnabled covers the permission.
        @SuppressLint("MissingPermission")
        fun show(context: Context, notice: SessionNotice, lastsMillis: Long) {
            val nm = NotificationManagerCompat.from(context)
            if (!nm.areNotificationsEnabled()) return
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Class sessions", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When your class rep starts taking attendance"
                },
            )
            val checkIn = PendingIntent.getActivity(
                context,
                0,
                MainActivity.checkInIntent(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notice)
                .setColor(context.getColor(R.color.signal))
                .setContentTitle(notice.title)
                .setContentText(notice.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(checkIn)
                .addAction(R.drawable.ic_check, "Check in", checkIn)
                .setAutoCancel(true)
                .setOngoing(false) // the student can swipe it away
                .setOnlyAlertOnce(true)
                // It counts down to the closing time, then goes away.
                .setWhen(System.currentTimeMillis() + lastsMillis)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setTimeoutAfter(lastsMillis)
                .build()
            nm.notify(notice.id, notification)
        }

        /** One class's notice goes: checked in, or the class closed. */
        fun clear(context: Context, sessionId: String) {
            NotificationManagerCompat.from(context).cancel(sessionId.hashCode())
        }

        /** Checked in: the invitations have done their work. */
        fun clear(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.activeNotifications.filter { it.notification.channelId == CHANNEL }.forEach { nm.cancel(it.id) }
        }
    }
}
