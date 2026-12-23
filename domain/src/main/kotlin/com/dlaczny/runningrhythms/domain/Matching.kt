package com.dlaczny.runningrhythms.domain

import kotlin.math.abs

/** Links completed runs to planned workouts: same local date, closest distance, one-to-one. */
object Matching {
    fun matchActivities(workouts: List<Workout>, activities: List<Activity>): List<Workout> {
        val byDate = activities.groupBy { it.date }
        val known = activities.map { it.id }.toSet()
        // Keep links that still point at a known activity; drop links whose activity disappeared.
        val result = workouts.map { w ->
            if (w.completedActivityId != null && w.completedActivityId !in known) w.copy(completedActivityId = null) else w
        }.toMutableList()
        val used = result.mapNotNull { it.completedActivityId }.toMutableSet()

        for ((i, w) in result.withIndex()) {
            if (w.completedActivityId != null) continue
            val candidates = byDate[w.date].orEmpty().filter { it.id !in used }
            if (candidates.isEmpty()) continue
            val best = candidates.reduce { a, b ->
                if (abs(a.distanceM / 1000 - w.plannedKm) <= abs(b.distanceM / 1000 - w.plannedKm)) a else b
            }
            result[i] = w.copy(completedActivityId = best.id)
            used += best.id
        }
        return result
    }
}
