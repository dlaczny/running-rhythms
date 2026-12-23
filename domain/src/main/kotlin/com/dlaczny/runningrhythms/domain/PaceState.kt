package com.dlaczny.runningrhythms.domain

import kotlin.math.min
import kotlinx.serialization.Serializable

// Two independent pace sources instead of one fitness number:
//   speed     – a 5K or 10K time; sets the paces of speed sessions (intervals, tempo, reps)
//   endurance – a half marathon or marathon time; sets easy, steady and long-run paces
// A runner with strong speed but little endurance (or the other way round) then gets paces that
// fit both kinds of training. Each source can change on its own, and every change is kept in a
// history so it can be undone.

@Serializable
enum class PaceSource { SPEED, ENDURANCE }

/** A race time that sets one pace source. */
@Serializable
data class Benchmark(val distance: RaceDistance, val timeSec: Double) {
    val vdot: Double get() = PaceMath.vdotFromRace(distance.metres, timeSec)
}

/** Who changed a pace source. */
@Serializable
enum class ChangeAuthor { USER, AI, INSIGHTS }

@Serializable
data class PaceStateChange(
    /** ISO instant. */
    val at: String,
    val source: PaceSource,
    val from: Benchmark,
    val to: Benchmark,
    val by: ChangeAuthor,
    val reason: String? = null,
)

@Serializable
data class PaceState(
    val speed: Benchmark,
    val endurance: Benchmark,
    val history: List<PaceStateChange> = emptyList(),
)

class PaceStateException(message: String) : IllegalArgumentException(message)

object PaceStates {
    val SPEED_DISTANCES = setOf(RaceDistance.FIVE_K, RaceDistance.TEN_K)
    val ENDURANCE_DISTANCES = setOf(RaceDistance.HALF, RaceDistance.MARATHON)

    /** Zones driven by the endurance source; every other zone follows the speed source. */
    private val ENDURANCE_ZONES = setOf(PaceZone.EASY, PaceZone.MARATHON, PaceZone.HALF)

    /**
     * How far endurance fitness may sit from speed fitness, in VDOT points. Endurance is usually a
     * little below speed; far below means one of the times is wrong, far above is implausible.
     */
    const val MAX_ENDURANCE_BELOW = 8.0
    const val MAX_ENDURANCE_ABOVE = 2.0

    /**
     * Expected fitness gain per loading week (base, build and peak weeks), in VDOT points, and the
     * most a single plan may add. Beginners improve fastest. Deliberately modest: Pace Insights
     * corrects it from real runs, and a plan that is slightly too easy is safer than one too hard.
     */
    private val GAIN_PER_WEEK = mapOf(Level.BEGINNER to 0.15, Level.INTERMEDIATE to 0.1, Level.ADVANCED to 0.06)
    const val MAX_GAIN = 4.0

    /** A starting state from one recent race: the other source is predicted from the same fitness. */
    fun fromRecentRace(recent: RecentRace): PaceState {
        val vdot = PaceMath.vdotFromRace(recent.distanceKm * 1000, recent.timeSec)
        val nearest = RaceDistance.entries.minBy { kotlin.math.abs(it.metres - recent.distanceKm * 1000) }
        fun predicted(d: RaceDistance) = Benchmark(d, jsRound(PaceMath.predictRaceTime(vdot, d.metres)))
        return if (nearest in SPEED_DISTANCES) {
            PaceState(Benchmark(nearest, recent.timeSec), predicted(RaceDistance.HALF))
        } else {
            PaceState(predicted(RaceDistance.TEN_K), Benchmark(nearest, recent.timeSec))
        }
    }

    /** Allowed endurance times (fastest, slowest) for [distance], given the speed source. */
    fun enduranceBounds(speed: Benchmark, distance: RaceDistance): Pair<Double, Double> {
        val v = speed.vdot
        return PaceMath.predictRaceTime(v + MAX_ENDURANCE_ABOVE, distance.metres) to
            PaceMath.predictRaceTime(v - MAX_ENDURANCE_BELOW, distance.metres)
    }

    fun validate(state: PaceState) {
        if (state.speed.distance !in SPEED_DISTANCES) throw PaceStateException("The speed time must be a 5K or 10K time.")
        if (state.endurance.distance !in ENDURANCE_DISTANCES) {
            throw PaceStateException("The endurance time must be a half marathon or marathon time.")
        }
        if (!(state.speed.timeSec > 0) || !(state.endurance.timeSec > 0)) throw PaceStateException("Race times must be positive.")
        val (fastest, slowest) = enduranceBounds(state.speed, state.endurance.distance)
        if (state.endurance.timeSec < fastest || state.endurance.timeSec > slowest) {
            throw PaceStateException(
                "With a ${state.speed.distance.label} of ${Durations.formatDuration(state.speed.timeSec)}, a " +
                    "${state.endurance.distance.label} time should be between ${Durations.formatDuration(fastest)} " +
                    "and ${Durations.formatDuration(slowest)}.",
            )
        }
    }

    /** Training paces from the two sources' fitness. */
    fun paces(speedVdot: Double, enduranceVdot: Double): Paces {
        val speed = PaceMath.pacesFromVdot(speedVdot)
        val endurance = PaceMath.pacesFromVdot(enduranceVdot)
        return PaceZone.entries.associateWith { zone -> if (zone in ENDURANCE_ZONES) endurance.getValue(zone) else speed.getValue(zone) }
    }

    fun paces(state: PaceState): Paces = paces(state.speed.vdot, state.endurance.vdot)

    /** Fitness gain expected from [loadingWeeks] weeks of training, in VDOT points. */
    fun expectedGain(level: Level, loadingWeeks: Int): Double = min(MAX_GAIN, GAIN_PER_WEEK.getValue(level) * loadingWeeks)

    /** A new state with one source replaced, and the change recorded. */
    fun update(state: PaceState, source: PaceSource, to: Benchmark, by: ChangeAuthor, at: String, reason: String? = null): PaceState {
        val from = if (source == PaceSource.SPEED) state.speed else state.endurance
        val next = if (source == PaceSource.SPEED) state.copy(speed = to) else state.copy(endurance = to)
        validate(next)
        return next.copy(history = state.history + PaceStateChange(at, source, from, to, by, reason))
    }

    /** A new state with [source]'s fitness moved by [deltaVdot] VDOT points (its benchmark time follows), recorded in the history. */
    fun shiftVdot(state: PaceState, source: PaceSource, deltaVdot: Double, by: ChangeAuthor, at: String, reason: String?): PaceState {
        val from = if (source == PaceSource.SPEED) state.speed else state.endurance
        val to = from.copy(timeSec = jsRound(PaceMath.predictRaceTime(from.vdot + deltaVdot, from.distance.metres)))
        return update(state, source, to, by, at, reason)
    }

    /** Undoes the latest change, keeping the undo itself in the history. */
    fun undoLast(state: PaceState, by: ChangeAuthor, at: String): PaceState {
        val last = state.history.lastOrNull() ?: throw PaceStateException("There is no change to undo.")
        return update(state, last.source, last.from, by, at, "Undo")
    }
}

/** Predicted race times for one week of a plan, from that week's fitness. */
@Serializable
data class EstimatedTimes(val weekIndex: Int, val speedVdot: Double, val enduranceVdot: Double, val times: Map<RaceDistance, Double>)

object Estimates {
    /**
     * Race-time predictions for every week of [plan] that carries fitness values. 5K to half come
     * from VDOT. The marathon takes the slower of VDOT and Tanda's formula, because VDOT assumes
     * marathon-level mileage and is far too fast on low volume.
     */
    fun forPlan(plan: Plan): List<EstimatedTimes> = plan.weeks.mapNotNull { w ->
        val s = w.speedVdot ?: return@mapNotNull null
        val e = w.enduranceVdot ?: return@mapNotNull null
        EstimatedTimes(
            w.index, s, e,
            RaceDistance.entries.associateWith { d ->
                val vdotTime = PaceMath.predictRaceTime(if (d in PaceStates.SPEED_DISTANCES) s else e, d.metres)
                jsRound(if (d == RaceDistance.MARATHON) maxOf(vdotTime, tandaMarathon(plan, w.index) ?: 0.0) else vdotTime)
            },
        )
    }

    /** The estimate for the week of [race] (race day), or null when the plan does not reach it. */
    fun forRace(plan: Plan, race: Race, all: List<EstimatedTimes> = forPlan(plan)): EstimatedTimes? {
        val week = plan.weeks.lastOrNull { it.start <= race.date } ?: return null
        return all.firstOrNull { it.weekIndex == week.index }
    }

    /**
     * Tanda (2011): marathon pace in s/km = 17.1 + 140·e^(-0.0053·K) + 0.55·P, where K is the mean
     * weekly km and P the mean training pace (s/km) of the 8 weeks before. Weeks before the plan
     * count at the runner's current volume.
     */
    fun tandaMarathon(plan: Plan, weekIndex: Int): Double? {
        val from = weekIndex - 7
        val kms = (from..weekIndex).map { i -> plan.weeks.getOrNull(i)?.targetKm ?: plan.profile.currentWeeklyKm }
        val k = kms.average()
        if (k <= 0) return null
        val starts = plan.weeks.filter { it.index in from..weekIndex }.map { it.start }
        val first = starts.minOrNull() ?: return null
        val end = Dates.addDays(starts.max(), 7)
        val ws = plan.workouts.filter { it.date >= first && it.date < end && it.plannedKm > 0 && it.raceId == null }
        val km = ws.sumOf { it.plannedKm }
        val pace: Double = if (km > 0) ws.sumOf { it.estDurationSec } / km
            else plan.paces[PaceZone.EASY]?.let { (it.fast + it.slow) / 2.0 } ?: return null
        return (17.1 + 140 * kotlin.math.exp(-0.0053 * k) + 0.55 * pace) * 42.195
    }
}
