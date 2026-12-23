package com.dlaczny.runningrhythms

import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.AutoSync
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Matching
import com.dlaczny.runningrhythms.garmin.GarminNoConnection
import com.dlaczny.runningrhythms.garmin.GarminRateLimited
import com.dlaczny.runningrhythms.garmin.GarminService
import com.dlaczny.runningrhythms.garmin.GarminSignInExpired
import com.dlaczny.runningrhythms.garmin.GarminSignInRequired
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Downloads runs from Garmin, keeps the laps already fetched, links runs to planned workouts and
 * fetches laps for the recently finished ones so a workout can be compared step by step. Used by the
 * app (on request and on its own, see [syncIfDue]), the weekly plan check and the host server alike.
 */
class ActivitySync(private val repo: Repository, private val garmin: GarminService) {

    data class Result(val runs: Int, val linked: Int, val lapsFetched: Int) {
        val message: String get() = Txt.n(R.plurals.sync_result, runs, runs, linked) +
            (if (lapsFetched > 0) Txt.s(R.string.sync_laps_suffix, lapsFetched) else "") + "."
    }

    private val autoLock = Mutex()
    private var autoFailure: Pair<Instant, SyncOutcome.Failed>? = null

    /**
     * Syncs without being asked, unless the last download is younger than [maxAge] or an automatic attempt failed
     * a moment ago ([AutoSync.due]). Automatic syncs run one at a time. A failed download is returned, not thrown.
     */
    suspend fun syncIfDue(maxAge: Duration = AutoSync.INTERVAL, beforeSave: suspend () -> Unit = {}): SyncOutcome = autoLock.withLock {
        val now = Instant.now()
        if (!AutoSync.due(repo.lastSyncAt(), now, maxAge = maxAge)) return SyncOutcome.Fresh
        autoFailure?.let { (at, failure) -> if (!AutoSync.due(null, now, failedAt = at)) return failure }
        try {
            SyncOutcome.Synced(sync(beforeSave)).also { autoFailure = null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = when (e) {
                is GarminSignInExpired, is GarminSignInRequired -> SyncOutcome.Reason.SIGN_IN
                is GarminNoConnection -> SyncOutcome.Reason.NO_CONNECTION
                is GarminRateLimited -> SyncOutcome.Reason.RATE_LIMITED
                else -> SyncOutcome.Reason.OTHER
            }
            // A lost sign-in needs no pause: nothing runs until the runner signs in, and then it should run at once.
            SyncOutcome.Failed(reason).also { autoFailure = if (reason == SyncOutcome.Reason.SIGN_IN) null else Instant.now() to it }
        }
    }

    /** [beforeSave] runs after the download and before the plan is touched, to wait for other work on the plan. */
    suspend fun sync(beforeSave: suspend () -> Unit = {}): Result {
        val downloaded = garmin.runsSince(Dates.addDays(Dates.today(), -183))
        beforeSave()
        val old = repo.activities().associateBy { it.id }
        val runs = downloaded.map { r -> r.copy(laps = old[r.id]?.laps.orEmpty()) }
        repo.saveActivities(runs)
        val plan = repo.plan()
        var linked = 0
        var lapsFetched = 0
        if (plan != null) {
            val matched = Matching.matchActivities(plan.workouts, repo.activities())
            val changed = matched.filterIndexed { i, w -> w != plan.workouts[i] }
            linked = changed.count { it.completedActivityId != null }
            if (changed.isNotEmpty()) repo.saveWorkouts(changed)
            repo.setLastSyncAt(Instant.now().toString())
            // Laps only for runs matched to a workout in the last month: one request each, a few at most.
            val since = Dates.addDays(Dates.today(), -30)
            val byId = repo.activities().associateBy { it.id }
            val need = matched.filter { it.date >= since && it.completedActivityId != null }
                .mapNotNull { byId[it.completedActivityId] }.filter { it.laps.isEmpty() }.take(12)
            for (a in need) {
                val laps = runCatching { garmin.laps(a.id) }.getOrNull().orEmpty()
                if (laps.isEmpty()) continue
                repo.saveActivities(listOf(a.copy(laps = laps)))
                lapsFetched++
            }
        } else {
            repo.setLastSyncAt(Instant.now().toString())
        }
        return Result(runs.size, linked, lapsFetched)
    }
}

/** How an automatic sync ended. */
sealed interface SyncOutcome {
    data class Synced(val result: ActivitySync.Result) : SyncOutcome
    /** Nothing to do: the runs were downloaded recently enough. */
    data object Fresh : SyncOutcome
    /** Garmin was never connected, or was disconnected on purpose. */
    data object NotConnected : SyncOutcome
    data class Failed(val reason: Reason) : SyncOutcome
    enum class Reason { SIGN_IN, NO_CONNECTION, RATE_LIMITED, TIMEOUT, OTHER }
}
