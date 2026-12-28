package com.dlaczny.runningrhythms

import android.app.Application
import com.dlaczny.runningrhythms.data.LogTexts
import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.data.RrDatabase
import com.dlaczny.runningrhythms.garmin.GarminClient
import com.dlaczny.runningrhythms.garmin.GarminService
import com.dlaczny.runningrhythms.hostmode.HostController
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Holds the app's single database, repository and Garmin connection. */
class RrApp : Application() {
    /** Whether the app's screen is showing. */
    @Volatile var inFront = false

    override fun onCreate() {
        super.onCreate()
        Txt.init(this)
        // Whoever changes the plan (the app, the AI, a notification button), the watch follows.
        repository.onPlanChanged = { ioScope.launch { runCatching { watchFollows() } } }
        ioScope.launch {
            runCatching { repository.tidyChangeLog() }
            runCatching { watchFollows() }
        }
        com.dlaczny.runningrhythms.widget.WidgetUpdater.start(this, repository)
        repository.onNotificationSettingsChanged = {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                runCatching { com.dlaczny.runningrhythms.notify.Reminders.schedule(this@RrApp, repository.notificationSettings()) }
            }
        }
        // Keeps the alarms right after an app start (they are also set again after reboot or update).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            runCatching { com.dlaczny.runningrhythms.notify.Reminders.schedule(this@RrApp, repository.notificationSettings()) }
        }
    }

    val repository: Repository by lazy {
        Repository(RrDatabase.open(this)).also {
            it.logTexts = object : LogTexts {
                override val lang get() = currentLang()
                override fun undone(summary: String) = Txt.s(R.string.log_undone, summary)
                override fun unwrapUndone(summary: String): String? {
                    val prefix = Txt.s(R.string.log_undone, "")
                    return if (summary.startsWith(prefix)) summary.removePrefix(prefix) else null
                }
                override fun restored(innerSummary: String) = Txt.s(R.string.log_restored, innerSummary)
                override fun andLater(count: Int) = " " + Txt.n(R.plurals.log_and_later, count, count)
            }
        }
    }
    private val ioScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    val garminClient: GarminClient by lazy {
        GarminClient(KeystoreTokenStore(this)).also { c ->
            // Garmin rejected the saved sign-in: remember it (also across restarts) so the app can ask for a new one.
            c.onSignInLost = {
                ioScope.launch {
                    val known = repository.garminLink() == com.dlaczny.runningrhythms.domain.GarminSignInState.EXPIRED
                    repository.setGarminLink(com.dlaczny.runningrhythms.domain.GarminSignInState.EXPIRED)
                    // Once per lost sign-in, and not over the open app, which shows it itself.
                    if (!known && !inFront) runCatching { com.dlaczny.runningrhythms.notify.Reminders.signInLost(this@RrApp) }
                }
            }
        }
    }
    /** Suggests the hour for a run from the weather, daylight and the phone's calendar. */
    val bestTimes: BestTimeFinder by lazy { BestTimeFinder(this) }
    val garmin: GarminService by lazy { GarminService(garminClient) }
    val garminCalendar: GarminCalendar by lazy { GarminCalendar(repository, garminClient, garmin) }

    /** Starts an update of the Garmin calendar when the plan and the watch differ. */
    suspend fun watchFollows() {
        com.dlaczny.runningrhythms.notify.GarminCalendarWorker.scheduleDaily(this, repository.watchSettings().autoSend)
        if (garminCalendar.pending()) com.dlaczny.runningrhythms.notify.GarminCalendarWorker.enqueue(this)
    }
    /** One for the whole app, so automatic syncs never overlap. */
    val activitySync: ActivitySync by lazy { ActivitySync(repository, garmin) }

    /**
     * For alarms, with no screen open: downloads runs unless the last download is younger than [maxAge], waiting at
     * most [timeoutMs] because an alarm gives the app only a few seconds.
     */
    suspend fun syncInBackground(
        maxAge: java.time.Duration = com.dlaczny.runningrhythms.domain.AutoSync.INTERVAL,
        timeoutMs: Long = 8_000,
    ): SyncOutcome {
        if (!garminClient.signedIn) {
            val needsSignIn = com.dlaczny.runningrhythms.domain.GarminSignInState.needsSignIn(repository.garminLink(), false, repository.lastSyncAt())
            return if (needsSignIn) SyncOutcome.Failed(SyncOutcome.Reason.SIGN_IN) else SyncOutcome.NotConnected
        }
        // In the app's scope: a blocking download cannot be cancelled, only left to finish by itself.
        val job = ioScope.async { activitySync.syncIfDue(maxAge) }
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { job.await() } ?: SyncOutcome.Failed(SyncOutcome.Reason.TIMEOUT)
    }

    val host: HostController by lazy {
        HostController(this, repository, Replanner(repository, garminCalendar), garminCalendar, activitySync, packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), { garminClient.signedIn }, { appStatus() }, bestTimes)
    }

    /** For the host server: the app's version, whether Garmin needs a new sign-in, and whether a newer release exists. */
    private suspend fun appStatus(): com.dlaczny.runningrhythms.host.AppStatusInfo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val needs = com.dlaczny.runningrhythms.domain.GarminSignInState.needsSignIn(repository.garminLink(), garminClient.signedIn, repository.lastSyncAt())
        val base = com.dlaczny.runningrhythms.host.AppStatusInfo(version = version, garminSignInNeeded = needs, lastSyncAt = repository.lastSyncAt())
        when (val r = UpdateChecker.check(version)) {
            is com.dlaczny.runningrhythms.domain.UpdateResult.UpToDate -> base.copy(update = "up_to_date")
            is com.dlaczny.runningrhythms.domain.UpdateResult.Available -> base.copy(update = "available", latestVersion = r.release.version, releaseUrl = r.release.pageUrl)
            is com.dlaczny.runningrhythms.domain.UpdateResult.Unavailable -> base.copy(
                update = "unknown",
                updateNote = when (r.reason) {
                    com.dlaczny.runningrhythms.domain.UpdateResult.Reason.NOT_FOUND -> "No releases are visible to an anonymous caller (the GitHub repository may be private)."
                    com.dlaczny.runningrhythms.domain.UpdateResult.Reason.RATE_LIMITED -> "GitHub is limiting requests. Try again later."
                    else -> "Could not reach GitHub from the phone."
                },
            )
        }
    }
}
