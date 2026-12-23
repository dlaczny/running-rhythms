package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** How one step of the workout went. Pace is seconds per km. */
@Serializable
data class StepResult(
    val label: String,
    val plannedM: Double?,
    val plannedSec: Double?,
    val targetPace: PaceRange?,
    val actualM: Double,
    val actualSec: Double,
    val actualPace: Double?,
    /** "ok", "fast" or "slow" against [targetPace]; null when the step has no target pace. */
    val verdict: String?,
    /** Seconds per km outside the target range: negative = faster than the range. */
    val offBySec: Int?,
    val avgHr: Double?,
)

/** A finished workout set against the run that matched it. */
@Serializable
data class Comparison(
    val workoutId: String,
    val activityId: Long,
    val plannedKm: Double,
    val actualKm: Double,
    val plannedSec: Double,
    val actualSec: Double,
    val plannedPace: Double?,
    val actualPace: Double?,
    /** "ok", "shorter" or "longer" by more than [Compare.DISTANCE_TOLERANCE]. */
    val distance: String,
    /** "ok", "fast" or "slow" for the run as a whole. */
    val pace: String,
    /** Per step, when Garmin's laps line up with the workout's steps; empty otherwise. */
    val steps: List<StepResult>,
    val stepsNote: String?,
    val summary: String,
)

/** Compares a planned workout with the Garmin run linked to it: distance, pace and, with laps, every step. */
object Compare {
    const val DISTANCE_TOLERANCE = 0.1
    /** Seconds per km a pace may stray outside its target range before it counts as off. */
    const val PACE_SLACK = 5
    /** Share of the planned pace the whole run may differ by before it counts as off. */
    private const val OVERALL_TOLERANCE = 0.06

    private fun tr(lang: Lang, en: String, pl: String) = if (lang == Lang.PL) pl else en

    fun compare(w: Workout, a: Activity, lang: Lang = Lang.EN): Comparison {
        val actualKm = a.distanceM / 1000
        val distDiff = if (w.plannedKm > 0) (actualKm - w.plannedKm) / w.plannedKm else 0.0
        val distance = when {
            distDiff < -DISTANCE_TOLERANCE -> "shorter"
            distDiff > DISTANCE_TOLERANCE -> "longer"
            else -> "ok"
        }
        val plannedPace = if (w.plannedKm > 0 && w.estDurationSec > 0) w.estDurationSec / w.plannedKm else null
        val actualPace = if (actualKm > 0 && a.durationSec > 0) a.durationSec / actualKm else null
        val pace = if (plannedPace == null || actualPace == null) "ok" else when {
            actualPace < plannedPace * (1 - OVERALL_TOLERANCE) -> "fast"
            actualPace > plannedPace * (1 + OVERALL_TOLERANCE) -> "slow"
            else -> "ok"
        }
        val (steps, note) = stepResults(w, a, lang)
        return Comparison(
            w.id, a.id, w.plannedKm, actualKm, w.estDurationSec, a.durationSec, plannedPace, actualPace,
            distance, pace, steps, note, summary(w, actualKm, distance, distDiff, plannedPace, actualPace, pace, steps, lang),
        )
    }

    /** The workout's steps in the order they run, repeats unrolled. */
    fun flatten(steps: List<Step>): List<SimpleStep> = steps.flatMap {
        when (it) {
            is SimpleStep -> listOf(it)
            is RepeatStep -> List(it.times) { _ -> it.steps }.flatten()
        }
    }

    private fun stepLabel(s: SimpleStep, lang: Lang): String = when (s.kind) {
        SimpleStepKind.WARMUP -> tr(lang, "Warm-up", "Rozgrzewka")
        SimpleStepKind.COOLDOWN -> tr(lang, "Cool-down", "Schłodzenie")
        SimpleStepKind.RUN -> s.note?.takeIf { it.isNotBlank() } ?: tr(lang, "Rep", "Odcinek")
        SimpleStepKind.RECOVERY -> tr(lang, "Jog", "Trucht")
        SimpleStepKind.REST -> tr(lang, "Rest", "Przerwa")
    }

    private fun stepResults(w: Workout, a: Activity, lang: Lang): Pair<List<StepResult>, String?> {
        if (a.laps.isEmpty()) return emptyList<StepResult>() to tr(lang, "No laps from Garmin: comparing the whole run only.", "Brak okrążeń z Garmina: porównanie tylko całego biegu.")
        val flat = flatten(w.steps)
        if (flat.isEmpty()) return emptyList<StepResult>() to null
        // A run that followed the structured workout has one lap per step, in order.
        if (a.laps.size != flat.size) {
            return emptyList<StepResult>() to tr(lang, "Laps (${a.laps.size}) do not match the workout's steps (${flat.size}): comparing the whole run only.", "Okrążenia (${a.laps.size}) nie pasują do kroków treningu (${flat.size}): porównanie tylko całego biegu.")
        }
        val out = flat.zip(a.laps).map { (step, lap) ->
            val actualPace = if (lap.distanceM > 0 && lap.durationSec > 0) lap.durationSec / (lap.distanceM / 1000) else null
            val target = step.pace
            var verdict: String? = null
            var off: Int? = null
            if (target != null && actualPace != null && step.kind != SimpleStepKind.REST) {
                when {
                    actualPace < target.fast - PACE_SLACK -> { verdict = "fast"; off = (actualPace - target.fast).roundToInt() }
                    actualPace > target.slow + PACE_SLACK -> { verdict = "slow"; off = (actualPace - target.slow).roundToInt() }
                    else -> verdict = "ok"
                }
            }
            StepResult(stepLabel(step, lang), step.distanceM, step.timeSec, target, lap.distanceM, lap.durationSec, actualPace, verdict, off, lap.avgHr)
        }
        return out to null
    }

    private fun summary(
        w: Workout, actualKm: Double, distance: String, distDiff: Double, plannedPace: Double?, actualPace: Double?, pace: String,
        steps: List<StepResult>, lang: Lang,
    ): String {
        fun km(x: Double) = "%.1f".format(java.util.Locale.US, x).let { if (lang == Lang.PL) it.replace('.', ',') else it }
        val parts = mutableListOf<String>()
        parts += when (distance) {
            "shorter" -> tr(lang, "Shorter than planned: ${km(actualKm)} km instead of ${km(w.plannedKm)} km (${(distDiff * 100).roundToInt()}%).", "Krócej niż w planie: ${km(actualKm)} km zamiast ${km(w.plannedKm)} km (${(distDiff * 100).roundToInt()}%).")
            "longer" -> tr(lang, "Longer than planned: ${km(actualKm)} km instead of ${km(w.plannedKm)} km (+${(distDiff * 100).roundToInt()}%).", "Dłużej niż w planie: ${km(actualKm)} km zamiast ${km(w.plannedKm)} km (+${(distDiff * 100).roundToInt()}%).")
            else -> tr(lang, "Distance on plan: ${km(actualKm)} km.", "Dystans zgodny z planem: ${km(actualKm)} km.")
        }
        if (plannedPace != null && actualPace != null) {
            val d = (actualPace - plannedPace).roundToInt()
            parts += when (pace) {
                "fast" -> tr(lang, "Faster on average by ${abs(d)} s/km (${Durations.formatPace(actualPace)}/km, plan ${Durations.formatPace(plannedPace)}/km).", "Średnio szybciej o ${abs(d)} s/km (${Durations.formatPace(actualPace)}/km, plan ${Durations.formatPace(plannedPace)}/km).")
                "slow" -> tr(lang, "Slower on average by ${abs(d)} s/km (${Durations.formatPace(actualPace)}/km, plan ${Durations.formatPace(plannedPace)}/km).", "Średnio wolniej o ${abs(d)} s/km (${Durations.formatPace(actualPace)}/km, plan ${Durations.formatPace(plannedPace)}/km).")
                else -> tr(lang, "Pace on plan (${Durations.formatPace(actualPace)}/km).", "Tempo w planie (${Durations.formatPace(actualPace)}/km).")
            }
        }
        if (steps.isNotEmpty()) {
            val judged = steps.filter { it.verdict != null }
            val off = judged.filter { it.verdict != "ok" }
            parts += if (judged.isEmpty()) "" else if (off.isEmpty()) tr(lang, "All reps within the pace range.", "Wszystkie odcinki w zakresie temp.") else {
                val fast = off.count { it.verdict == "fast" }
                val slow = off.count { it.verdict == "slow" }
                tr(lang, "Outside the pace range: ${off.size} of ${judged.size} reps", "Poza zakresem temp: ${off.size} z ${judged.size} odcinków") + listOfNotNull(
                    fast.takeIf { it > 0 }?.let { "$it " + tr(lang, "too fast", "za szybko") }, slow.takeIf { it > 0 }?.let { "$it " + tr(lang, "too slow", "za wolno") },
                ).joinToString(", ", " (", ")") + "."
            }
        }
        return parts.filter { it.isNotEmpty() }.joinToString(" ")
    }
}

/** What to do with a planned workout that was never run. */
@Serializable
data class RescheduleSuggestion(
    val workoutId: String,
    val workoutDate: IsoDate,
    val title: String,
    /** "move" to [newDate], or "skip". */
    val action: String,
    val newDate: IsoDate?,
    val reason: String,
)

object Reschedule {
    private val QUALITY = setOf(
        WorkoutType.TEMPO, WorkoutType.INTERVALS, WorkoutType.HILLS, WorkoutType.PROGRESSION, WorkoutType.FARTLEK, WorkoutType.LONG, WorkoutType.TIME_TRIAL,
    )

    /** Planned runs in the last [lookbackDays] days that have no matching run and were not skipped. */
    fun missed(plan: Plan, today: IsoDate, lookbackDays: Int = 10): List<Workout> {
        val from = Dates.addDays(today, -lookbackDays)
        return plan.workouts.filter {
            it.date < today && it.date >= from && it.completedActivityId == null && it.skipped == null && it.raceId == null
        }.sortedBy { it.date }
    }

    private fun tr(lang: Lang, en: String, pl: String) = if (lang == Lang.PL) pl else en

    fun suggest(plan: Plan, w: Workout, today: IsoDate, horizonDays: Int = 5, lang: Lang = Lang.EN): RescheduleSuggestion {
        fun skip(reason: String) = RescheduleSuggestion(w.id, w.date, w.title, "skip", null, reason)
        if (w.type !in QUALITY) {
            return skip(tr(lang, "This is an ordinary easy run: skipping it hardly changes the plan, so there is no point squeezing it in.", "To zwykły spokojny bieg: pominięcie prawie nic nie zmienia w planie, nie ma co go dosuwać."))
        }
        val occupied = plan.workouts.filter { it.date >= today }.associateBy { it.date }
        val nextRace = plan.workouts.filter { it.raceId != null && it.date >= today }.minByOrNull { it.date }?.date
        for (offset in 0..horizonDays) {
            val d = Dates.addDays(today, offset)
            if (d in occupied) continue
            if (plan.profile.timeOff.orEmpty().any { d >= it.from && d <= it.to }) continue
            if (plan.sickDays.orEmpty().contains(d)) continue
            if (nextRace != null && Dates.daysBetween(d, nextRace) in 0..3) continue
            // Not next to another hard session, and a long run keeps three days from the next one.
            val gap = if (w.type == WorkoutType.LONG) 3 else 1
            val clash = plan.workouts.any {
                it.type in QUALITY && it.id != w.id && abs(Dates.daysBetween(it.date, d)) <= gap
            } || plan.workouts.any { it.raceId != null && abs(Dates.daysBetween(it.date, d)) <= 1 }
            if (clash) continue
            return RescheduleSuggestion(
                w.id, w.date, w.title, "move", d,
                tr(lang, "A free day with no hard session next to it: you can make up \"${w.title}\" without stacking two hard days.", "Wolny dzień bez mocnego treningu obok: da się odrobić „${w.title}” bez sklejania dwóch ciężkich dni."),
            )
        }
        return skip(tr(lang, "There is no free day in the next few days that would not stack two hard sessions or run into race week.", "W najbliższych dniach nie ma wolnego dnia, który nie skleiłby dwóch mocnych treningów lub nie wszedł w tydzień startu."))
    }

    fun suggestAll(plan: Plan, today: IsoDate, lang: Lang = Lang.EN): List<RescheduleSuggestion> = missed(plan, today).map { suggest(plan, it, today, lang = lang) }
}
