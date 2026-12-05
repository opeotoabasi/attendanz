package dev.attendanz.app.checkin

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.attendanz.app.AttendanzApp
import java.util.concurrent.TimeUnit

/** Sends queued check-ins once the phone has a network; retries with backoff until done. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as AttendanzApp).container
        val summary = container.checkins.sync()
        return if (summary.remaining == 0) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "checkin-sync"

        /**
         * Ask for a sync. Appended, never replacing a running one: cancelling a send midway
         * could lose the reply to a check-in the server already recorded.
         */
        fun request(context: Context) {
            val work = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }
    }
}
