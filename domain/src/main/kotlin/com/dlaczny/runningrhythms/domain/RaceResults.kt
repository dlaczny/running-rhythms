package com.dlaczny.runningrhythms.domain

import kotlin.math.max
import kotlinx.serialization.Serializable

/** How a base time changes when a [RaceOffer] is accepted. */
@Serializable
data class BaseChange(
    val source: PaceSource,
    val distance: RaceDistance,
    val currentTimeSec: Double,
    val proposedTimeSec: Double,
    /** Change of fitness in VDOT points. */
    val vdotDelta: Double,
)

/** A race or time trial result that shows better fitness than the plan expects, with the new base times it suggests. */
@Serializable
data class RaceOffer(
    val workoutId: String,
    val activityId: Long,
    val date: IsoDate,
    val title: String,
    val distanceM: Double,
    val timeSec: Double,
    /** In the order they have to be applied. The raced source, and the other one only when the two would no longer fit together. */
    val changes: List<BaseChange>,
    val examples: List<PaceExample>,
    val text: String,
) {
    val shifts: Map<PaceSource, Double> get() = changes.associate { it.source to it.vdotDelta }
}

/**
 * What a finished race or time trial says about fitness. Only a better result leads to an offer: one slower day can be
 * the weather, the course or a race run easily on purpose, so slowing the plan down stays with [PaceInsights], which
 * looks at several sessions and the heart rate.
 */
object RaceResults {
    /** How long after the race its result is still offered. */
    const val WINDOW_DAYS = 28
    /** VDOT points above the expected fitness from which an offer is worth it (about 1 % of the time). */
    private const val MIN_GAIN = 0.5
    /** A jump this big is a recording error (a bike, a car, the wrong distance), not fitness. */
    private const val MAX_GAIN = 12.0
    /** GPS measures a race a little short or, more often, long. */
    private const val SHORT = 0.985
    private const val LONG = 1.04

    /** The distance raced and its time from the run [a] of [w], or null when it cannot be told apart from the warm-up. */
    fun result(w: Workout, a: Activity): Pair<Double, Double>? {
        val step = Compare.flatten(w.steps).withIndex().filter { it.value.kind == SimpleStepKind.RUN && it.value.distanceM != null }
            .maxByOrNull { it.value.distanceM!! } ?: return null
        val metres = step.value.distanceM!!
        if (a.durationSec <= 0) return null
        if (a.distanceM >= metres * SHORT && a.distanceM <= metres * LONG) {
            // The race is as long as announced; a run measured short may also have been stopped early.
            return metres to if (a.distanceM < metres) a.durationSec * metres / a.distanceM else a.durationSec
        }
        if (a.distanceM < metres) return null
        a.bestEfforts[Math.round(metres).toString()]?.let { return metres to it }
        val lap = Compare.alignLaps(w.steps, a.laps)?.get(step.index) ?: return null
        return if (lap.distanceM >= metres * SHORT && lap.distanceM <= metres * LONG) metres to lap.durationSec else null
    }

    fun offer(plan: Plan, activities: List<Activity>, state: InsightsState, today: IsoDate, lang: Lang = Lang.EN): RaceOffer? {
        val byId = activities.associateBy { it.id }
        val from = Dates.addDays(today, -WINDOW_DAYS)
        return plan.workouts
            .filter { (it.raceId != null || it.type == WorkoutType.TIME_TRIAL) && it.date in from..today }
            .filter { it.completedActivityId != null && it.completedActivityId !in state.raceDecisions }
            .sortedByDescending { it.date }
            .firstNotNullOfOrNull { w -> w.run(byId)?.let { offerFor(plan, w, it, today, lang) } }
    }

    private fun offerFor(plan: Plan, w: Workout, a: Activity, today: IsoDate, lang: Lang): RaceOffer? {
        val ps = plan.profile.paceState ?: return null
        val (metres, sec) = result(w, a) ?: return null
        val raceWeek = plan.weeks.lastOrNull { it.start <= w.date } ?: plan.weeks.firstOrNull() ?: return null
        val source = if (metres > RaceDistance.TEN_K.metres + 1) PaceSource.ENDURANCE else PaceSource.SPEED
        fun of(week: PlanWeek, s: PaceSource) = if (s == PaceSource.SPEED) week.speedVdot else week.enduranceVdot
        val delta = PaceMath.vdotFromRace(metres, sec) - (of(raceWeek, source) ?: return null)
        if (delta < MIN_GAIN || delta > MAX_GAIN) return null

        // The other source moves only as far as the two have to agree, and first, so every step on the way is valid.
        val margin = 0.05
        val other = if (source == PaceSource.SPEED) {
            max(0.0, ps.speed.vdot + delta - PaceStates.MAX_ENDURANCE_BELOW + margin - ps.endurance.vdot)
        } else max(0.0, ps.endurance.vdot + delta - PaceStates.MAX_ENDURANCE_ABOVE + margin - ps.speed.vdot)
        val otherSource = PaceSource.entries.first { it != source }
        val shifts = listOfNotNull(if (other > 0) otherSource to other else null, source to delta)
        val valid = runCatching { shifts.fold(ps) { st, (s, d) -> PaceStates.shiftVdot(st, s, d, ChangeAuthor.INSIGHTS, "", null) } }
        if (valid.isFailure) return null

        val week = plan.weeks.lastOrNull { it.start <= today } ?: raceWeek
        val speedNow = of(week, PaceSource.SPEED) ?: return null
        val enduranceNow = of(week, PaceSource.ENDURANCE) ?: return null
        val moved = shifts.toMap()
        val changes = shifts.map { (s, d) ->
            val bench = if (s == PaceSource.SPEED) ps.speed else ps.endurance
            val now = if (s == PaceSource.SPEED) speedNow else enduranceNow
            BaseChange(s, bench.distance, jsRound(PaceMath.predictRaceTime(now, bench.distance.metres)), jsRound(PaceMath.predictRaceTime(now + d, bench.distance.metres)), d)
        }
        val before = PaceStates.paces(speedNow, enduranceNow)
        val after = PaceStates.paces(speedNow + (moved[PaceSource.SPEED] ?: 0.0), enduranceNow + (moved[PaceSource.ENDURANCE] ?: 0.0))
        fun mid(r: PaceRange) = Math.round((r.fast + r.slow) / 2.0).toInt()
        val zones = PaceSource.entries.filter { it in moved }.flatMap { if (it == PaceSource.SPEED) listOf(PaceZone.THRESHOLD, PaceZone.INTERVAL) else listOf(PaceZone.EASY, PaceZone.MARATHON) }
        val examples = zones.map { PaceExample(it, mid(before.getValue(it)), mid(after.getValue(it))) }

        val km = Durations.formatDuration(sec)
        val bases = changes.joinToString(", ") { "${it.distance.label(lang)} ${Durations.formatDuration(it.currentTimeSec)} → ${Durations.formatDuration(it.proposedTimeSec)}" }
        val text = if (lang == Lang.PL) {
            "„${w.title}” (${w.date}): wynik $km jest lepszy, niż zakładał plan. Propozycja nowych czasów bazowych: $bases. Rodzaje treningów i terminy zostają, zmieniają się tylko tempa nadchodzących treningów."
        } else {
            "“${w.title}” (${w.date}): your time of $km is better than the plan expected. Proposed base times: $bases. Workout types and schedule stay as they are; only the paces of upcoming workouts change."
        }
        return RaceOffer(w.id, w.completedActivityId!!, w.date, w.title, metres, sec, changes, examples, text)
    }

    /** The state after [offer] was accepted or declined. Accepting also restarts monitoring of the sources it changed. */
    fun afterDecision(plan: Plan, state: InsightsState, offer: RaceOffer, accepted: Boolean, by: ChangeAuthor, at: String, today: IsoDate): InsightsState {
        val decided = state.copy(raceDecisions = state.raceDecisions + offer.activityId)
        if (!accepted) return decided
        val doneToday = plan.workouts.any { it.date == today && it.completedActivityId != null }
        val reset = if (doneToday) Dates.addDays(today, 1) else today
        return decided.copy(
            resetFrom = state.resetFrom + offer.changes.associate { it.source to reset },
            records = state.records + offer.changes.map { OfferRecord(at, it.source, it.distance, it.currentTimeSec, it.proposedTimeSec, "accepted", by, "race") },
        )
    }
}
