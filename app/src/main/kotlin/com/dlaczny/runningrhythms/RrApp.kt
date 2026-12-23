package com.dlaczny.runningrhythms

import android.app.Application
import com.dlaczny.runningrhythms.data.LogTexts
import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.data.RrDatabase
import com.dlaczny.runningrhythms.garmin.GarminClient
import com.dlaczny.runningrhythms.garmin.GarminService
import com.dlaczny.runningrhythms.hostmode.HostController
import kotlinx.coroutines.launch

/** Holds the app's single database, repository and Garmin connection. */
class RrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Txt.init(this)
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
            c.onSignInLost = { ioScope.launch { repository.setGarminLink(com.dlaczny.runningrhythms.domain.GarminSignInState.EXPIRED) } }
        }
    }
    val garmin: GarminService by lazy { GarminService(garminClient) }
    val host: HostController by lazy {
        HostController(this, repository, Replanner(repository, garminClient, garmin), ActivitySync(repository, garmin), packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), { garminClient.signedIn }, { appStatus() })
    }

    /** For the host server: the app's version, whether Garmin needs a new sign-in, and whether a newer release exists. */
    private suspend fun appStatus(): com.dlaczny.runningrhythms.host.AppStatusInfo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val needs = com.dlaczny.runningrhythms.domain.GarminSignInState.needsSignIn(repository.garminLink(), garminClient.signedIn, repository.lastSyncAt())
        val base = com.dlaczny.runningrhythms.host.AppStatusInfo(version = version, garminSignInNeeded = needs)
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
