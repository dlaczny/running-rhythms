package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** One finished week as the check sees it. */
@Serializable
data class CheckWeek(val weekStart: IsoDate, val plannedKm: Double, val actualKm: Double, val percent: Int, val missed: Int, val done: Int)

/**
 * Is the plan still realistic? "on_track", "behind" (ran clearly less than planned), "ahead"
 * (clearly more) or "not_enough_data" (fewer than [PlanChecks.MIN_WEEKS] finished weeks since the plan began).
 */
@Serializable
data class PlanCheck(
    val asOf: IsoDate,
    val status: String,
    val weeks: List<CheckWeek>,
    /** Kilometres run against kilometres planned in those weeks, percent; null without data. */
    val volumePercent: Int?,
    val missedWorkouts: Int,
    /** Hard sessions (tempo, intervals, ...) the Garmin comparison found slower or faster than prescribed. */
    val slowKeyRuns: Int,
    val fastKeyRuns: Int,
    /** True when [status] is behind or ahead: a replan from the real mileage is worth offering. */
    val suggestReplan: Boolean,
    /** Average weekly kilometres actually run in those weeks (rounded to 0.5); where a replan would start. */
    val suggestedWeeklyKm: Double?,
    val text: String,
)

/** Looks at the last finished weeks (from Garmin runs) and says whether the plan still fits the runner. */
object PlanChecks {
    const val MIN_WEEKS = 2
    const val MAX_WEEKS = 3
    private const val BEHIND = 0.80
    private const val AHEAD = 1.15

    fun check(plan: Plan, activities: List<Activity>, today: IsoDate, lang: Lang = Lang.EN): PlanCheck {
        val pl = lang == Lang.PL
        val thisMonday = Dates.mondayOf(today)
        // Only whole weeks after the plan's start: a replan "from the real mileage" begins a new stretch.
        val planStart = plan.profile.startDate
        val starts = plan.weeks.map { it.start }.filter { it < thisMonday && it >= planStart }.takeLast(MAX_WEEKS)
        val summaries = starts.map { WeeklySummary.build(plan, activities, today, it, lang) }.filter { it.plannedKm > 0 }
        val weeks = summaries.map { CheckWeek(it.weekStart, it.plannedKm, it.actualKm, it.volumePercent ?: 0, it.missed.size, it.done.size) }
        val keyTypes = setOf(WorkoutType.TEMPO, WorkoutType.INTERVALS, WorkoutType.HILLS, WorkoutType.FARTLEK, WorkoutType.PROGRESSION)
        val key = summaries.flatMap { it.done }.filter { it.type in keyTypes }
        val slow = key.count { it.pace == "slow" }
        val fast = key.count { it.pace == "fast" }
        val missed = summaries.sumOf { it.missed.size }
        if (weeks.size < MIN_WEEKS) {
            val t = if (pl) "Za mało zakończonych tygodni od startu planu, żeby ocenić (potrzeba ${MIN_WEEKS}). Sprawdzę po kolejnym tygodniu."
                    else "Too few finished weeks since the plan began to judge (need $MIN_WEEKS). I'll check after another week."
            return PlanCheck(today, "not_enough_data", weeks, null, missed, slow, fast, false, null, t)
        }
        val planned = weeks.sumOf { it.plannedKm }
        val actual = weeks.sumOf { it.actualKm }
        val ratio = actual / planned
        val percent = (ratio * 100).roundToInt()
        val status = when { ratio < BEHIND -> "behind"; ratio > AHEAD -> "ahead"; else -> "on_track" }
        val avg = (actual / weeks.size * 2).roundToInt() / 2.0
        fun km(x: Double) = "%.1f".format(java.util.Locale.US, x).let { if (pl) it.replace('.', ',') else it }
        val n = weeks.size
        val parts = mutableListOf<String>()
        parts += when (status) {
            "behind" -> if (pl) "Przez ostatnie $n tyg. przebiegłeś ${km(actual)} km z ${km(planned)} zaplanowanych ($percent%). Plan idzie szybciej niż Twoja forma; warto przeliczyć go od faktycznego kilometrażu (~${km(avg)} km/tydz.)."
                      else "Over the last $n weeks you ran ${km(actual)} km of ${km(planned)} planned ($percent%). The plan is ahead of your form; consider replanning from your real mileage (~${km(avg)} km/week)."
            "ahead" -> if (pl) "Przez ostatnie $n tyg. przebiegłeś ${km(actual)} km z ${km(planned)} zaplanowanych ($percent%). Biegasz więcej niż w planie; można przeliczyć go od faktycznego kilometrażu (~${km(avg)} km/tydz.)."
                       else "Over the last $n weeks you ran ${km(actual)} km of ${km(planned)} planned ($percent%). You run more than planned; the plan can be rebuilt from your real mileage (~${km(avg)} km/week)."
            else -> if (pl) "Plan jest na dobrej drodze: przez ostatnie $n tyg. $percent% zaplanowanego kilometrażu (${km(actual)} z ${km(planned)} km)."
                    else "On track: over the last $n weeks you ran $percent% of the planned mileage (${km(actual)} of ${km(planned)} km)."
        }
        if (missed > 0) parts += if (pl) "Pominięte treningi: $missed." else "Missed workouts: $missed."
        if (slow >= 2) parts += if (pl) "Co najmniej $slow mocnych treningów wyszło wolniej niż w planie; sprawdź Pace Insights (tempa)." else "$slow hard sessions came out slower than prescribed; see Pace Insights (paces)."
        else if (fast >= 2) parts += if (pl) "$fast mocnych treningów wyszło szybciej niż w planie; sprawdź Pace Insights (tempa)." else "$fast hard sessions came out faster than prescribed; see Pace Insights (paces)."
        val suggest = status != "on_track"
        return PlanCheck(today, status, weeks, percent, missed, slow, fast, suggest, if (suggest) avg else null, parts.joinToString(" "))
    }
}
