package com.dlaczny.runningrhythms.notify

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
import androidx.work.workDataOf
import com.dlaczny.runningrhythms.RrApp
import com.dlaczny.runningrhythms.SyncOutcome
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Notifications
import com.dlaczny.runningrhythms.garmin.GarminSignInRequired
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Work in the background has minutes, not the few seconds an alarm gets. */
private const val SYNC_TIMEOUT_MS = 5 * 60_000L

/** About every hour: while today's workout has no run yet, looks for it on Garmin and announces it. */
class RunCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as RrApp
        val plan = app.repository.plan()
        // A little under an hour, so a check that comes slightly early still downloads.
        if (plan != null && Notifications.shouldCheckForRun(plan, LocalDateTime.now())) Reminders.syncAndAnnounce(app, Duration.ofMinutes(45), SYNC_TIMEOUT_MS)
        return Result.success()
    }

    companion object {
        private const val NAME = "run-check"

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork(NAME); return }
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RunCheckWorker>(1, TimeUnit.HOURS).setConstraints(online).build())
        }
    }
}

/** Makes sure yesterday's workout really has no run on Garmin, then says so. Without a successful download it stays silent. */
class MissedWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as RrApp
        // Retries end with the day: tomorrow has its own check.
        if (inputData.getString(DAY) != Dates.today()) return Result.success()
        return when (val outcome = Reminders.syncAndAnnounce(app, Duration.ofMinutes(5), SYNC_TIMEOUT_MS)) {
            is SyncOutcome.Synced, SyncOutcome.Fresh -> { Reminders.missed(app); Result.success() }
            SyncOutcome.NotConnected -> Result.success()
            is SyncOutcome.Failed -> if (outcome.reason == SyncOutcome.Reason.SIGN_IN) Result.success() else Result.retry()
        }
    }

    companion object {
        private const val DAY = "day"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<MissedWorker>().setConstraints(online)
                .setInputData(workDataOf(DAY to Dates.today())).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniqueWork("missed", ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Brings the Garmin calendar in line with the plan after a change, and on its own for the days that come up. */
class GarminCalendarWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as RrApp
        val error = withContext(Dispatchers.IO) { app.garminCalendar.update().error } ?: return Result.success()
        // Without a sign-in there is nothing to retry; signing in starts this again.
        return if (error is GarminSignInRequired) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure()
    }

    companion object {
        private const val DAILY = "garmin-calendar-daily"

        /** Soon, not at once: the AI often makes several changes in a row, and the screens update the calendar themselves. */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<GarminCalendarWorker>().setConstraints(online).setInitialDelay(15, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("garmin-calendar", ExistingWorkPolicy.REPLACE, request)
        }

        /** While the coming days are sent by themselves, a new day has to be sent every day. */
        fun scheduleDaily(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork(DAILY); return }
            wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<GarminCalendarWorker>(12, TimeUnit.HOURS).setConstraints(online).build())
        }
    }
}
