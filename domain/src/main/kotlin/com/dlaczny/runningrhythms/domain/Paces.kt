package com.dlaczny.runningrhythms.domain

import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Training paces derived from a race performance, using the published Daniels/Gilbert oxygen-cost
// and time-to-exhaustion equations to estimate a fitness score ("VDOT"), then reading paces back.
// Ported from the author's earlier TypeScript prototype.

@Serializable
enum class RaceDistance(val metres: Double, private val labelEn: String, private val labelPl: String = labelEn) {
    @SerialName("5k") FIVE_K(5000.0, "5K"),
    @SerialName("10k") TEN_K(10000.0, "10K"),
    @SerialName("half") HALF(21097.5, "Half marathon", "Półmaraton"),
    @SerialName("marathon") MARATHON(42195.0, "Marathon", "Maraton"),
    ;

    /** Name of the distance in [lang]. */
    fun label(lang: Lang = Lang.EN): String = if (lang == Lang.PL) labelPl else labelEn

    /** English name of the distance; use [label] with a language for text shown to the user. */
    val label: String get() = labelEn

    /** The pace zone that is this distance's race pace. */
    val zone: PaceZone
        get() = when (this) {
            FIVE_K -> PaceZone.FIVE_K
            TEN_K -> PaceZone.TEN_K
            HALF -> PaceZone.HALF
            MARATHON -> PaceZone.MARATHON
        }
}

/** A pace range in seconds per km. [fast] is the smaller number. */
@Serializable
data class PaceRange(val fast: Int, val slow: Int)

@Serializable
enum class PaceZone {
    @SerialName("easy") EASY,
    @SerialName("marathon") MARATHON,
    @SerialName("half") HALF,
    @SerialName("threshold") THRESHOLD,
    @SerialName("tenK") TEN_K,
    @SerialName("fiveK") FIVE_K,
    @SerialName("interval") INTERVAL,
    @SerialName("rep") REP,
}

typealias Paces = Map<PaceZone, PaceRange>

/** A target finish time for a race distance. */
data class RaceGoal(val distance: RaceDistance, val timeSec: Double)

object PaceMath {
    /** Oxygen cost (ml/kg/min) of running at [v] metres per minute. */
    private fun oxygenCost(v: Double) = -4.6 + 0.182258 * v + 0.000104 * v * v

    /** Fraction of VO2max sustainable for [minutes]. */
    private fun sustainableFraction(minutes: Double) =
        0.8 + 0.1894393 * exp(-0.012778 * minutes) + 0.2989558 * exp(-0.1932605 * minutes)

    /** Velocity (m/min) whose oxygen cost is [vo2]: the positive root of the oxygen-cost quadratic. */
    private fun velocityFor(vo2: Double): Double {
        val a = 0.000104
        val b = 0.182258
        val c = -(4.6 + vo2)
        return (-b + sqrt(b * b - 4 * a * c)) / (2 * a)
    }

    fun vdotFromRace(distanceM: Double, timeSec: Double): Double {
        require(distanceM > 0 && timeSec > 0) { "Race distance and time must be positive" }
        val minutes = timeSec / 60
        return oxygenCost(distanceM / minutes) / sustainableFraction(minutes)
    }

    /** Predicted finish time in seconds for [distanceM] at fitness [vdot], found by bisection. */
    fun predictRaceTime(vdot: Double, distanceM: Double): Double {
        // 500 m/min is faster than any human, 50 m/min is a slow walk.
        var lo = distanceM / 500 * 60
        var hi = distanceM / 50 * 60
        repeat(80) {
            val mid = (lo + hi) / 2
            // A longer time means a lower required VDOT; move toward the time that matches vdot.
            if (vdotFromRace(distanceM, mid) > vdot) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    /** Seconds per km when running at [fraction] of VO2max for a runner of fitness [vdot]. */
    private fun paceAtFraction(vdot: Double, fraction: Double) = 60_000 / velocityFor(vdot * fraction)

    private fun racePace(vdot: Double, distanceM: Double) = predictRaceTime(vdot, distanceM) / (distanceM / 1000)

    /** A band around a single pace, widened by [fastPct]/[slowPct] percent. */
    private fun band(pace: Double, fastPct: Double, slowPct: Double) =
        PaceRange((pace * (1 - fastPct / 100)).roundToInt(), (pace * (1 + slowPct / 100)).roundToInt())

    fun pacesFromVdot(vdot: Double): Paces = mapOf(
        PaceZone.EASY to PaceRange(paceAtFraction(vdot, 0.7).roundToInt(), paceAtFraction(vdot, 0.62).roundToInt()),
        PaceZone.MARATHON to band(racePace(vdot, RaceDistance.MARATHON.metres), 1.0, 1.0),
        PaceZone.HALF to band(racePace(vdot, RaceDistance.HALF.metres), 1.0, 1.0),
        PaceZone.THRESHOLD to band(paceAtFraction(vdot, 0.88), 1.0, 1.5),
        PaceZone.TEN_K to band(racePace(vdot, RaceDistance.TEN_K.metres), 1.0, 1.0),
        PaceZone.FIVE_K to band(racePace(vdot, RaceDistance.FIVE_K.metres), 1.0, 1.0),
        PaceZone.INTERVAL to band(paceAtFraction(vdot, 0.975), 1.0, 1.0),
        PaceZone.REP to band(racePace(vdot, 1500.0), 1.0, 1.5),
    )

    /**
     * Paces for a plan. Fitness comes from the recent race; when a goal time is given, the goal
     * race's own pace zone is replaced by the goal pace so race-specific work rehearses it.
     */
    fun planPaces(recent: RecentRace, goal: RaceGoal? = null): Paces {
        val paces = pacesFromVdot(vdotFromRace(recent.distanceKm * 1000, recent.timeSec))
        return withGoal(paces, goal)
    }

    /**
     * [paces] with the goal race's own zone set to the goal pace, so race-specific work rehearses it.
     * The goal is a minimum: when current fitness already gives a faster race pace, fitness wins and
     * the plan does not slow down to the goal.
     */
    fun withGoal(paces: Paces, goal: RaceGoal?): Paces {
        if (goal == null) return paces
        val goalPace = goal.timeSec / (goal.distance.metres / 1000)
        val current = paces[goal.distance.zone]
        if (current != null && goalPace >= (current.fast + current.slow) / 2.0) return paces
        return paces + (goal.distance.zone to band(goalPace, 1.0, 1.0))
    }
}
