package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable

// Estimates current fitness from synced Garmin runs, to fill in the plan wizard's fitness step:
// the strongest effort of the last six months sets the paces, recent weeks set the starting load.
// Ported from the author's earlier TypeScript prototype.

@Serializable
data class Effort(val distanceM: Double, val timeSec: Double, val date: IsoDate, val activityName: String, val vdot: Double)

@Serializable
data class WeekLoad(val start: IsoDate, val km: Double, val runs: Int)

@Serializable
data class FitnessEstimate(
    /** Runs found in the last six months. */
    val runs: Int,
    /** Fastest effort per distance in the window, shortest distance first. */
    val efforts: List<Effort>,
    /** The effort with the highest VDOT: the suggested paces source. Null with no effort ≥ 5 km. */
    val best: Effort? = null,
    /** Kilometres in each of the last full weeks (Monday to Sunday), oldest first. */
    val weeklyKm: List<WeekLoad>,
    val currentWeeklyKm: Double,
    val runsPerWeek: Double,
    val longestRecentRunKm: Double,
    val suggestedLevel: Level,
)

object Fitness {
    /** Efforts shorter than 5 km overstate endurance fitness, so they never set the paces. */
    private val EFFORT_METRES = listOf(5000, 10000, 21098, 42195)
    private const val WINDOW_DAYS = 183
    private const val LOAD_WEEKS = 8

    /** Starting volume is the average of the last full weeks, not the single latest one. */
    private const val AVERAGE_WEEKS = 4

    private fun round1(n: Double) = jsRound(n * 10) / 10

    fun estimate(activities: List<Activity>, today: IsoDate): FitnessEstimate {
        val windowStart = Dates.addDays(today, -WINDOW_DAYS)
        val recent = activities.filter { it.date >= windowStart && it.date <= today }

        val efforts = mutableListOf<Effort>()
        for (m in EFFORT_METRES) {
            var best: Effort? = null
            for (a in recent) {
                val t = a.bestEfforts[m.toString()]
                if (t == null || t == 0.0 || (best != null && best.timeSec <= t)) continue
                best = Effort(m.toDouble(), t, a.date, a.name, PaceMath.vdotFromRace(m.toDouble(), t))
            }
            if (best != null) efforts += best
        }
        val best = efforts.fold<Effort, Effort?>(null) { b, e -> if (b == null || e.vdot > b.vdot) e else b }

        // Full weeks only: the current week is still in progress.
        val thisMonday = Dates.mondayOf(today)
        val weeklyKm = List(LOAD_WEEKS) { i ->
            val start = Dates.addDays(thisMonday, -7 * (LOAD_WEEKS - i))
            val runs = recent.filter { Dates.mondayOf(it.date) == start }
            WeekLoad(start, round1(runs.sumOf { it.distanceM } / 1000), runs.size)
        }
        val last = weeklyKm.takeLast(AVERAGE_WEEKS)
        val currentWeeklyKm = jsRound(last.sumOf { it.km } / AVERAGE_WEEKS)
        val runsPerWeek = round1(last.sumOf { it.runs }.toDouble() / AVERAGE_WEEKS)
        val loadStart = weeklyKm[0].start
        val longestRecentRunKm = round1((recent.filter { it.date >= loadStart }.map { it.distanceM / 1000 } + 0.0).max())

        val suggestedLevel = when {
            currentWeeklyKm >= 50 && runsPerWeek >= 5 -> Level.ADVANCED
            currentWeeklyKm < 15 || runsPerWeek < 2.5 -> Level.BEGINNER
            else -> Level.INTERMEDIATE
        }
        return FitnessEstimate(recent.size, efforts, best, weeklyKm, currentWeeklyKm, runsPerWeek, longestRecentRunKm, suggestedLevel)
    }
}
