package com.dlaczny.runningrhythms.domain

import kotlin.math.abs

/**
 * Links completed runs to planned workouts. First the same local date, closest distance, one-to-one. Then a
 * workout still without a run takes a similar run from the next day, if nothing was planned there. Last, a run
 * that came out short takes the other runs of its day, when together they are closer to the plan.
 */
object Matching {
    /** How far (share of the plan) a run of the next day may be from the planned distance to count as the workout. */
    private const val NEXT_DAY_TOLERANCE = 0.15

    fun matchActivities(workouts: List<Workout>, activities: List<Activity>): List<Workout> {
        val byDate = activities.groupBy { it.date }
        val byId = activities.associateBy { it.id }
        // Keep links that still point at a known activity; drop links whose activity disappeared.
        val result = workouts.map { w ->
            if (w.completedActivityId != null && w.completedActivityId !in byId) w.copy(completedActivityId = null, moreActivityIds = null)
            else if (w.moreActivityIds.orEmpty().any { it !in byId }) w.copy(moreActivityIds = w.moreActivityIds.orEmpty().filter { it in byId }.ifEmpty { null })
            else w
        }.toMutableList()
        val used = result.flatMap { it.activityIds }.toMutableSet()

        fun link(i: Int, candidates: List<Activity>) {
            val w = result[i]
            val best = candidates.minByOrNull { off(it.distanceM, w) } ?: return
            result[i] = w.copy(completedActivityId = best.id)
            used += best.id
        }
        for ((i, w) in result.toList().withIndex()) {
            if (w.completedActivityId == null) link(i, byDate[w.date].orEmpty().filter { it.id !in used })
        }

        val planned = result.map { it.date }.toSet()
        for ((i, w) in result.toList().withIndex()) {
            if (w.completedActivityId != null || w.skipped != null || w.raceId != null) continue
            val next = Dates.addDays(w.date, 1)
            if (next in planned) continue
            link(i, byDate[next].orEmpty().filter { it.id !in used && off(it.distanceM, w) <= w.plannedKm * 1000 * NEXT_DAY_TOLERANCE })
        }

        for ((i, w) in result.toList().withIndex()) {
            val main = byId[w.completedActivityId ?: continue] ?: continue
            if (w.raceId != null) continue
            var metres = w.activityIds.sumOf { byId.getValue(it).distanceM }
            if (metres >= w.plannedKm * 1000 * (1 - Compare.DISTANCE_TOLERANCE)) continue
            val more = w.moreActivityIds.orEmpty().toMutableList()
            for (a in byDate[main.date].orEmpty().filter { it.id !in used }.sortedBy { it.startLocal }) {
                if (off(metres + a.distanceM, w) >= off(metres, w)) continue
                metres += a.distanceM
                more += a.id
                used += a.id
            }
            if (more.size > w.moreActivityIds.orEmpty().size) result[i] = w.copy(moreActivityIds = more)
        }
        return result
    }

    private fun off(metres: Double, w: Workout) = abs(metres - w.plannedKm * 1000)

    /** A workout run in parts as one run: [main]'s name and id, distances and times added up. */
    fun join(main: Activity, more: List<Activity>): Activity {
        val parts = (more + main).sortedBy { it.startLocal }
        val sec = parts.sumOf { it.durationSec }
        return main.copy(
            startLocal = parts.first().startLocal,
            distanceM = parts.sumOf { it.distanceM },
            durationSec = sec,
            avgHr = if (sec > 0 && parts.all { it.avgHr != null }) parts.sumOf { it.avgHr!! * it.durationSec } / sec else null,
            bestEfforts = parts.flatMap { it.bestEfforts.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.min() },
            laps = if (parts.all { it.laps.isNotEmpty() }) parts.flatMap { it.laps } else emptyList(),
        )
    }
}
