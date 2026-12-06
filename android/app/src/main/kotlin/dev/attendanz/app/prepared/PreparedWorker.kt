package dev.attendanz.app.prepared

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.attendanz.app.AttendanzApp
import dev.attendanz.app.net.ApiException
import java.util.concurrent.TimeUnit

/**
 * Keeps the next 24 hours of prepared sessions on a rep's phone and reports sessions started
 * with no internet (ADR 0018), whenever the phone has a network.
 */
class PreparedWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as AttendanzApp).container
        return try {
            container.prepared.sync()
            Result.success()
        } catch (e: ApiException) {
            // No network or a server fault: try again. Anything else (signed out, not a rep)
            // will not get better by retrying.
            if (e.code == null || e.code >= 500) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val DAILY = "prepared-sync"
        private const val SOON = "prepared-report"

        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Twice a day while the phone is online; call once a person is known to run a class. */
        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<PreparedWorker>(12, TimeUnit.HOURS).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, work)
        }

        /** As soon as there is a network: after a session was started or ended with none. */
        fun syncSoon(context: Context) {
            val work = OneTimeWorkRequestBuilder<PreparedWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }

        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(DAILY)
            WorkManager.getInstance(context).cancelUniqueWork(SOON)
        }
    }
}
