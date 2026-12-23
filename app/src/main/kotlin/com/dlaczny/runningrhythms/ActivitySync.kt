package com.dlaczny.runningrhythms

import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Matching
import com.dlaczny.runningrhythms.garmin.GarminService

/**
 * Downloads runs from Garmin, keeps the laps already fetched, links runs to planned workouts and
 * fetches laps for the recently finished ones so a workout can be compared step by step. Used by the
 * app and by the host server alike.
 */
class ActivitySync(private val repo: Repository, private val garmin: GarminService) {

    data class Result(val runs: Int, val linked: Int, val lapsFetched: Int) {
        val message: String get() = Txt.n(R.plurals.sync_result, runs, runs, linked) +
            (if (lapsFetched > 0) Txt.s(R.string.sync_laps_suffix, lapsFetched) else "") + "."
    }

    suspend fun sync(): Result {
        val old = repo.activities().associateBy { it.id }
        val runs = garmin.runsSince(Dates.addDays(Dates.today(), -183)).map { r -> r.copy(laps = old[r.id]?.laps.orEmpty()) }
        repo.saveActivities(runs)
        repo.setLastSyncAt(java.time.Instant.now().toString())
        val plan = repo.plan()
        var linked = 0
        var lapsFetched = 0
        if (plan != null) {
            val matched = Matching.matchActivities(plan.workouts, repo.activities())
            val changed = matched.filterIndexed { i, w -> w != plan.workouts[i] }
            linked = changed.count { it.completedActivityId != null }
            if (changed.isNotEmpty()) repo.saveWorkouts(changed)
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
        }
        return Result(runs.size, linked, lapsFetched)
    }
}
