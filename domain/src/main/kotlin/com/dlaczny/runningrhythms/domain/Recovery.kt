package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable

/**
 * A gentle return after illness (or another unplanned break): for a while only easy running without
 * pace targets, then a gradual rebuild. Recorded on the plan so a replan applies it again.
 *
 * [severity]: 1 = not feeling 100% (no hard sessions), 2 = ill (lower volume, no pace targets),
 * 3 = properly ill (only short easy runs). [sickDays] is how long the illness lasts from [from].
 */
@Serializable
data class RecoveryPeriod(
    val id: String,
    val from: IsoDate,
    val severity: Int,
    val sickDays: Int,
    val note: String? = null,
) {
    /** Last day of the illness itself. */
    val illnessEnd: IsoDate get() = Dates.addDays(from, sickDays - 1)

    /** Last day the period changes anything. */
    val end: IsoDate get() = Dates.addDays(from, sickDays + Recovery.rebuild(severity).sumOf { it.days } - 1)
}

/** One step of the rebuild after the illness: [days] long, volume at [kmFactor] of the plan. */
data class RebuildStage(val days: Int, val kmFactor: Double)

data class RecoveryResult(val plan: Plan, val changed: Int, val racesInside: List<Workout>)

object Recovery {
    const val MAX_SICK_DAYS = 21

    fun defaultSickDays(severity: Int) = when (severity) { 1 -> 3; 2 -> 5; else -> 7 }

    /** Easy-only stages after the illness; severity 1 needs none. */
    fun rebuild(severity: Int): List<RebuildStage> = when (severity) {
        1 -> emptyList()
        2 -> listOf(RebuildStage(7, 0.8))
        else -> listOf(RebuildStage(7, 0.7), RebuildStage(7, 0.85))
    }

    fun start(plan: Plan, period: RecoveryPeriod, today: IsoDate, lang: Lang = Lang.EN): RecoveryResult {
        require(period.severity in 1..3) { "severity must be 1, 2 or 3" }
        require(period.sickDays in 1..MAX_SICK_DAYS) { "sickDays must be 1 to $MAX_SICK_DAYS" }
        require(period.from >= today || period.from >= Dates.addDays(today, -2)) { "An illness cannot start earlier than two days ago" }
        val next = plan.copy(recovery = plan.recovery.orEmpty().filter { it.id != period.id } + period)
        return apply(next, today, lang)
    }

    /** Ends the period early and puts the eased workouts back. */
    fun end(plan: Plan, id: String, today: IsoDate): Plan {
        val rest = plan.recovery.orEmpty().filter { it.id != id }
        val restored = plan.workouts.map { w ->
            val o = w.eased?.original
            if (o != null && w.date >= today && w.completedActivityId == null)
                w.copy(type = o.type, title = o.title, description = o.description, steps = o.steps, plannedKm = o.plannedKm, estDurationSec = o.estDurationSec, eased = null)
            else w
        }
        return apply(plan.copy(workouts = restored, recovery = rest.ifEmpty { null }), today, Lang.EN).plan
    }

    /** Applies every recorded period to the workouts from [today] on. Safe to repeat. */
    fun apply(plan: Plan, today: IsoDate, lang: Lang): RecoveryResult {
        val periods = plan.recovery.orEmpty().filter { it.end >= today }
        if (periods.isEmpty()) return RecoveryResult(plan, 0, emptyList())
        var changed = 0
        val races = mutableListOf<Workout>()
        val out = plan.workouts.map { w ->
            if (w.date < today || w.completedActivityId != null || w.skipped != null) return@map w
            val period = periods.firstOrNull { w.date >= it.from && w.date <= it.end } ?: return@map w
            if (w.raceId != null || w.type == WorkoutType.RACE) { races += w; return@map w }
            val nw = ease(w, period, plan.paces, lang)
            if (nw != w) changed++
            nw
        }
        return RecoveryResult(plan.copy(workouts = out), changed, races)
    }

    private fun ease(w: Workout, p: RecoveryPeriod, paces: Paces, lang: Lang): Workout {
        val sick = w.date <= p.illnessEnd
        val factor: Double
        val withPace: Boolean
        val easyOnly: Boolean
        var cap = Double.MAX_VALUE
        if (sick) {
            when (p.severity) {
                1 -> { factor = if (w.type == WorkoutType.LONG) 0.7 else 0.85; withPace = true; easyOnly = false }
                2 -> { factor = 0.6; withPace = false; easyOnly = true }
                else -> { factor = 0.4; withPace = false; easyOnly = true; cap = 5.0 }
            }
        } else {
            val stages = rebuild(p.severity)
            var left = Dates.daysBetween(Dates.addDays(p.illnessEnd, 1), w.date)
            var f = 1.0
            for (s in stages) { if (left < s.days) { f = s.kmFactor; break }; left -= s.days }
            factor = f; withPace = true; easyOnly = true
        }
        val hard = w.type != WorkoutType.EASY && w.type != WorkoutType.LONG
        val keep = !easyOnly && !hard
        val base = w.eased?.original ?: EasedOriginal(w.type, w.title, w.description, w.steps, w.plannedKm, w.estDurationSec)
        val km = minOf(cap, roundTo(maxOf(3.0, base.plannedKm * factor), 0.5)).coerceAtMost(maxOf(base.plannedKm, 3.0))
        if (keep && !hard && base.plannedKm <= km + 0.01 && w.eased == null) return w
        val type = if (base.type == WorkoutType.LONG) WorkoutType.LONG else WorkoutType.EASY
        val kmText = fmt(roundTo(km, 0.5))
        val title = if (type == WorkoutType.LONG)
            txt(lang, "$kmText km easy long run", "$kmText km spokojny długi bieg")
        else txt(lang, "$kmText km easy run", "$kmText km spokojny bieg")
        val note = if (withPace) txt(lang, "Easy, conversational", "Spokojnie, można rozmawiać")
        else txt(lang, "By feel, no pace target. Stop if you feel worse.", "Na czucie, bez celu tempa. Przerwij, jeśli poczujesz się gorzej.")
        val description = if (sick) txt(
            lang,
            "Back to health: only easy running, no pace targets. If you have a fever or feel worse, skip it.",
            "Dochodzenie do zdrowia: tylko spokojne bieganie, bez celów tempa. Przy gorączce lub gorszym samopoczuciu odpuść.",
        ) else txt(
            lang,
            "Rebuilding after illness: easy running only while the volume comes back.",
            "Odbudowa po chorobie: tylko spokojne bieganie, kilometraż wraca stopniowo.",
        )
        val step = SimpleStep(SimpleStepKind.RUN, distanceM = km * 1000, zone = PaceZone.EASY, pace = if (withPace) paces.getValue(PaceZone.EASY) else null, note = note)
        return Generator.remeasure(
            w.copy(type = type, title = title, description = description, steps = listOf(step), eased = Eased(base)),
            paces,
        )
    }
}
