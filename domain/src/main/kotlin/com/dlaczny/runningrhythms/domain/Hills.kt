package com.dlaczny.runningrhythms.domain

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** The hill to look for on a map before a workout with uphill reps. */
@Serializable
data class HillAdvice(
    /** Recommended gradient, percent. */
    val gradeMin: Int,
    val gradeMax: Int,
    /** The longest rep just fits on a hill this long, metres. */
    val minLengthM: Int,
    /** Length with room to spare, metres. */
    val idealLengthM: Int,
    /** Climb over [idealLengthM] at the recommended gradient, metres. */
    val climbMinM: Int,
    val climbMaxM: Int,
    /** The longest uphill rep, which the hill has to fit; one of the two is set. */
    val repSec: Int? = null,
    val repM: Int? = null,
)

/**
 * Works out the hill from the workout's steps and the runner's paces, so it also covers plans made
 * earlier, shortened workouts and ones written by hand.
 *
 * Reps are sized by time, so the distance is an estimate: the speed the runner would hold on the
 * flat at that effort, slowed by the energy cost of climbing. The minimum takes the gentlest
 * recommended gradient, where a rep covers most ground. The ideal length ignores the slope
 * altogether, which leaves about a fifth to a third in reserve.
 */
object Hills {
    private const val SPRINT_MAX_SEC = 15.0
    private const val SHORT_MAX_SEC = 75.0
    private const val MEDIUM_MAX_SEC = 105.0

    /** An all-out sprint of a few seconds against the fastest pace zone (about 1500 m race pace). */
    private const val SPRINT_FACTOR = 1.25

    private val UPHILL_NOTES = listOf("Uphill", "Hill sprint", "Pod górę", "Sprint pod górę")

    /** The hill for [w], or null when it has no uphill reps. Uses the paces of the workout's own week. */
    fun advice(w: Workout, plan: Plan): HillAdvice? {
        val week = plan.weeks.firstOrNull { it.start == Dates.mondayOf(w.date) }
        val speed = week?.speedVdot
        val endurance = week?.enduranceVdot
        return advice(w, if (speed != null && endurance != null) PaceStates.paces(speed, endurance) else plan.paces)
    }

    fun advice(w: Workout, paces: Paces): HillAdvice? {
        val reps = uphillSteps(w)
        // The hill has to fit the longest rep.
        val longest = reps.maxByOrNull { flatMetres(it, paces) } ?: return null
        val flat = flatMetres(longest, paces)
        if (flat <= 0) return null
        val sec = longest.timeSec
        val seconds = sec ?: (flat / speed(PaceZone.INTERVAL, paces))
        val (lo, hi) = when {
            seconds <= SPRINT_MAX_SEC -> 7 to 10
            seconds <= MEDIUM_MAX_SEC -> 4 to 8
            else -> 4 to 6
        }
        val least = if (sec != null) flat / climbingCost(lo / 100.0) else flat
        val minimum = upToTen(least)
        val ideal = max(upToTen(flat), minimum)
        return HillAdvice(
            lo, hi, minimum, ideal, (ideal * lo / 100.0).roundToInt(), (ideal * hi / 100.0).roundToInt(),
            repSec = sec?.roundToInt(), repM = if (sec == null) flat.roundToInt() else null,
        )
    }

    /** Steps run uphill: marked so in their note, or the hard reps of a hill workout. */
    private fun uphillSteps(w: Workout): List<SimpleStep> = w.steps.flatMap { s ->
        when (s) {
            is SimpleStep -> listOf(s).filter(::saysUphill)
            is RepeatStep -> s.steps.filter { saysUphill(it) || (w.type == WorkoutType.HILLS && it.kind == SimpleStepKind.RUN && it.zone != PaceZone.EASY) }
        }
    }

    private fun saysUphill(s: SimpleStep) =
        s.kind == SimpleStepKind.RUN && UPHILL_NOTES.any { s.note.orEmpty().trim().startsWith(it, ignoreCase = true) }

    /** Metres per second at the fast end of [zone]. */
    private fun speed(zone: PaceZone, paces: Paces) = 1000.0 / paces.getValue(zone).fast

    /** Metres the runner would cover in this step on the flat at the same effort. */
    private fun flatMetres(s: SimpleStep, paces: Paces): Double {
        s.distanceM?.let { return it }
        val sec = s.timeSec ?: return 0.0
        // The zone on an uphill step is there for the week's distance and sits below the real effort
        // of a short rep, so the speed comes from how long the rep lasts.
        val byLength = when {
            sec <= SPRINT_MAX_SEC -> speed(PaceZone.REP, paces) * SPRINT_FACTOR
            sec <= SHORT_MAX_SEC -> speed(PaceZone.INTERVAL, paces)
            else -> speed(PaceZone.THRESHOLD, paces)
        }
        return sec * max(byLength, s.zone?.let { speed(it, paces) } ?: 0.0)
    }

    /** Energy cost of running up a slope of [i] against the flat (Minetti et al. 2002). */
    private fun climbingCost(i: Double) = ((((155.4 * i - 30.4) * i - 43.3) * i + 46.3) * i + 19.5) * i / 3.6 + 1

    private fun upToTen(m: Double) = (ceil(m / 10 - 1e-6) * 10).toInt()
}
