package com.dlaczny.runningrhythms.domain

import kotlin.math.abs
import kotlinx.serialization.Serializable

/**
 * Forecast for one upcoming race: the time the runner could run today, the time expected on race
 * day if the plan is followed, and whether the goal time is realistic. Times are seconds.
 *
 * [verdict]: "comfortable" (forecast clearly faster than the goal), "on_target", "within_reach"
 * (up to 2 % slower than the goal), "stretch" (2 to 5 % slower), "unrealistic" (more than 5 % slower),
 * "no_goal" (the race has no goal time) or "no_data" (the plan carries no fitness values).
 */
@Serializable
data class RaceForecast(
    val raceId: String,
    val name: String?,
    val date: IsoDate,
    val distance: RaceDistance,
    val priority: RacePriority,
    val goalTimeSec: Double?,
    /** Time from today's fitness. */
    val nowSec: Double?,
    /** Time expected on race day when the plan is followed. */
    val raceDaySec: Double?,
    /** Race-day forecast minus goal, in seconds: positive means slower than the goal. */
    val gapToGoalSec: Int?,
    /** Same gap as a percentage of the goal time, one decimal. */
    val gapPercent: Double?,
    val daysToRace: Int,
    val verdict: String,
    val text: String,
    /** Marathon only: the likely range around [raceDaySec]. The formulas were made on faster runners and miss by minutes, so one number would promise too much. */
    val raceDayFromSec: Double? = null,
    val raceDayToSec: Double? = null,
)

object RaceForecasts {
    private const val COMFORTABLE = -0.02
    private const val WITHIN_REACH = 0.02
    private const val STRETCH = 0.05

    /** Half the width of the marathon range: about ±10 minutes around four hours. */
    private const val MARATHON_SPREAD = 0.04

    /** Forecasts for every race on or after [today], soonest first. */
    fun forPlan(plan: Plan, races: List<Race>, today: IsoDate, lang: Lang = Lang.EN): List<RaceForecast> {
        val all = Estimates.forPlan(plan)
        val now = all.lastOrNull { plan.weeks[it.weekIndex].start <= today } ?: all.firstOrNull()
        return races.filter { it.date >= today }.sortedBy { it.date }.map { forRace(plan, it, all, now, today, lang) }
    }

    private fun forRace(plan: Plan, r: Race, all: List<EstimatedTimes>, now: EstimatedTimes?, today: IsoDate, lang: Lang): RaceForecast {
        val pl = lang == Lang.PL
        val nowSec = now?.times?.get(r.distance)
        val raceDay = Estimates.forRace(plan, r, all)?.times?.get(r.distance)
        val goal = r.goalTimeSec
        val gap = if (goal != null && raceDay != null) (raceDay - goal) / goal else null
        val verdict = when {
            raceDay == null -> "no_data"
            goal == null -> "no_goal"
            gap!! <= COMFORTABLE -> "comfortable"
            gap <= 0 -> "on_target"
            gap <= WITHIN_REACH -> "within_reach"
            gap <= STRETCH -> "stretch"
            else -> "unrealistic"
        }
        val t = { s: Double -> Durations.formatDuration(s) }
        val gapSec = if (goal != null && raceDay != null) Math.round(raceDay - goal).toInt() else null
        val gapText = gapSec?.let { g -> t(abs(g).toDouble()) }
        val text = when (verdict) {
            "no_data" -> if (pl) "Brak prognozy: plan nie ma jeszcze wartości formy dla tego startu." else "No forecast: the plan has no fitness values for this race yet."
            "no_goal" -> if (pl) "Prognoza na dzień startu: ${t(raceDay!!)}. Start nie ma czasu docelowego." else "Race-day forecast: ${t(raceDay!!)}. This race has no goal time."
            "comfortable" -> if (pl) "Cel ${t(goal!!)} jest realny z zapasem: prognoza ${t(raceDay!!)} (o $gapText szybciej)." else "The goal ${t(goal!!)} looks realistic with room to spare: forecast ${t(raceDay!!)} ($gapText faster)."
            "on_target" -> if (pl) "Cel ${t(goal!!)} jest realny: prognoza ${t(raceDay!!)}, jeśli wykonasz plan." else "The goal ${t(goal!!)} is realistic: forecast ${t(raceDay!!)} if you follow the plan."
            "within_reach" -> if (pl) "Cel ${t(goal!!)} jest w zasięgu, ale na styk: prognoza ${t(raceDay!!)} (o $gapText wolniej)." else "The goal ${t(goal!!)} is within reach but tight: forecast ${t(raceDay!!)} ($gapText slower)."
            "stretch" -> if (pl) "Cel ${t(goal!!)} jest ambitny: prognoza ${t(raceDay!!)} (o $gapText wolniej). Wymaga bardzo dobrego przebiegu planu lub korekty celu." else "The goal ${t(goal!!)} is a stretch: forecast ${t(raceDay!!)} ($gapText slower). It needs a very good run through the plan, or a revised goal."
            else -> if (pl) "Cel ${t(goal!!)} jest mało realny: prognoza ${t(raceDay!!)} (o $gapText wolniej). Rozważ cel bliżej ${t(raceDay!!)}." else "The goal ${t(goal!!)} is unlikely: forecast ${t(raceDay!!)} ($gapText slower). Consider a goal closer to ${t(raceDay!!)}."
        }
        val marathon = raceDay?.takeIf { r.distance == RaceDistance.MARATHON }
        val from = marathon?.let { roundTo(it * (1 - MARATHON_SPREAD), 60.0) }
        val to = marathon?.let { roundTo(it * (1 + MARATHON_SPREAD), 60.0) }
        val range = if (from == null || to == null) "" else if (pl) " Realny przedział w maratonie: ${t(from)}–${t(to)}." else " Likely marathon range: ${t(from)}–${t(to)}."
        return RaceForecast(
            r.id, r.name, r.date, r.distance, r.priority, goal, nowSec, raceDay, gapSec,
            gap?.let { Math.round(it * 1000) / 10.0 }, Dates.daysBetween(today, r.date), verdict, text + range, from, to,
        )
    }
}
