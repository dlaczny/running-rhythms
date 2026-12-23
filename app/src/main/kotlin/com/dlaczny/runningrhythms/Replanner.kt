package com.dlaczny.runningrhythms

import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Matching
import com.dlaczny.runningrhythms.domain.Replan
import com.dlaczny.runningrhythms.garmin.GarminClient
import com.dlaczny.runningrhythms.garmin.GarminService
import com.dlaczny.runningrhythms.ui.fmtDate

/**
 * Rebuilds the plan from the race list, for the app and for the AI alike. Past days stay; workouts
 * already on the Garmin calendar are deleted there and the new ones for the same days sent instead.
 */
class Replanner(private val repo: Repository, private val client: GarminClient, private val garmin: GarminService) {

    /** Returns a short summary of what happened, in the phone's language. */
    suspend fun regenerate(author: ChangeAuthor, summary: String, profile: com.dlaczny.runningrhythms.domain.Profile? = null, keepManual: Boolean = true, fromActualKm: Double? = null, paceShift: Map<com.dlaczny.runningrhythms.domain.PaceSource, Double> = emptyMap()): String {
        val old = repo.plan() ?: return Txt.s(R.string.replan_need_plan)
        val races = repo.races() ?: old.profile.races
        val today = Dates.today()
        val newFitness = profile != null && profile.recentRace != old.profile.recentRace
        val p = when {
            fromActualKm != null -> old.profile.copy(currentWeeklyKm = fromActualKm)
            profile == null -> old.profile
            newFitness -> profile.copy(paceState = com.dlaczny.runningrhythms.domain.PaceStates.fromRecentRace(profile.recentRace))
            else -> profile
        }
        val result = Replan.regenerate(old, p, races, today, repo.activities(), lang = currentLang(), carryFitness = !newFitness, keepManual = keepManual, restart = fromActualKm != null, paceShift = paceShift, shiftBy = author)
        val keptIds = result.keptManual.map { it.id }.toSet()
        val overwritten = if (keepManual) 0 else Replan.manualChanges(old, today).size
        var failed = 0
        var lastSent: String? = null
        if (client.signedIn) {
            for (w in old.workouts) {
                val link = w.garmin ?: continue
                if (w.completedActivityId != null || w.date < today || w.id in keptIds) continue
                try {
                    garmin.remove(link.workoutId)
                    lastSent = maxOf(lastSent ?: w.date, w.date)
                } catch (e: Exception) {
                    failed++
                }
            }
        }
        val plan = result.plan.copy(workouts = Matching.matchActivities(result.plan.workouts, repo.activities()))
        repo.savePlan(plan, author, summary)
        var sent = 0
        lastSent?.let { until ->
            for (w in plan.workouts.filter { it.date in today..until && it.completedActivityId == null && it.skipped == null && it.garmin == null }) {
                repo.saveWorkouts(listOf(w.copy(garmin = garmin.push(w))))
                sent++
            }
        }
        return listOfNotNull(
            Txt.s(R.string.replan_done, fmtDate(plan.workouts.last().date)),
            if (result.keptManual.isNotEmpty()) Txt.s(R.string.replan_kept, result.keptManual.size) else null,
            if (overwritten > 0) Txt.s(R.string.replan_overwritten, overwritten) else null,
            if (sent > 0) Txt.s(R.string.replan_swapped, sent) else null,
            if (failed > 0) Txt.s(R.string.replan_failed, failed) else null,
            if (result.outside.isNotEmpty()) Txt.s(R.string.replan_outside, result.outside.size) else null,
        ).joinToString(" ")
    }
}
