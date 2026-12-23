package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** One planned workout of the week and what became of it. */
@Serializable
data class WeekItem(
    val workoutId: String,
    val date: IsoDate,
    val title: String,
    val type: WorkoutType,
    val plannedKm: Double,
    /** "done", "missed", "skipped" or "upcoming". */
    val status: String,
    /** Kilometres of the linked Garmin run; null unless done. */
    val actualKm: Double? = null,
    /** From the Garmin comparison of a done workout: "ok", "shorter" or "longer". */
    val distance: String? = null,
    /** "ok", "fast" or "slow" for the run as a whole. */
    val pace: String? = null,
    /** Steps outside their pace range, with laps; null when there are no laps to judge. */
    val stepsOff: Int? = null,
    val stepsJudged: Int? = null,
    /** The Garmin comparison in a sentence, for done workouts. */
    val note: String? = null,
)

/** A run in the week that matches no planned workout. */
@Serializable
data class ExtraRun(val activityId: Long, val date: IsoDate, val name: String, val km: Double)

/** How the marathon estimate moved. Times are seconds. */
@Serializable
data class MarathonForecast(
    val thisWeekSec: Double,
    val previousWeekSec: Double? = null,
    /** Negative = faster than a week earlier. */
    val changeSec: Double? = null,
    val raceId: String? = null,
    val raceDate: IsoDate? = null,
    /** The estimate for race day, when the plan has a marathon ahead. */
    val raceDaySec: Double? = null,
)

@Serializable
data class WeekSummary(
    val weekStart: IsoDate,
    val weekEnd: IsoDate,
    /** True while the week has days to come. */
    val inProgress: Boolean,
    val phase: Phase?,
    val deload: Boolean,
    /** The week's kilometre target from the plan, and the sum of its workouts. */
    val targetKm: Double,
    val plannedKm: Double,
    /** Planned kilometres of the workouts dated up to today: what should be run by now. */
    val plannedSoFarKm: Double,
    /** Every run Garmin recorded in the week, planned or not. */
    val actualKm: Double,
    /** Actual against [plannedSoFarKm], in percent; null when nothing was due yet. */
    val volumePercent: Int?,
    val done: List<WeekItem>,
    val missed: List<WeekItem>,
    val skipped: List<WeekItem>,
    val upcoming: List<WeekItem>,
    val extraRuns: List<ExtraRun>,
    val marathon: MarathonForecast?,
    val text: String,
)

/** Builds the weekly summary: what was done and missed, kilometres planned against run, and how the marathon estimate moved. */
object WeeklySummary {
    /** Within this share of the planned kilometres counts as on plan. */
    private const val ON_PLAN = 0.1

    fun build(plan: Plan, activities: List<Activity>, today: IsoDate, anyDayOfWeek: IsoDate = today, lang: Lang = Lang.EN): WeekSummary {
        val start = Dates.mondayOf(anyDayOfWeek)
        val end = Dates.addDays(start, 6)
        val week = plan.weeks.firstOrNull { it.start == start }
        val runs = activities.filter { it.date in start..end }
        val byId = activities.associateBy { it.id }
        val inWeek = plan.workouts.filter { it.date in start..end }.sortedBy { it.date }

        fun item(w: Workout, status: String): WeekItem {
            val a = w.completedActivityId?.let { byId[it] }
            if (status != "done" || a == null) return WeekItem(w.id, w.date, w.title, w.type, w.plannedKm, status)
            val c = Compare.compare(w, a)
            val judged = c.steps.filter { it.verdict != null }
            return WeekItem(
                w.id, w.date, w.title, w.type, w.plannedKm, status, actualKm = c.actualKm, distance = c.distance, pace = c.pace,
                stepsOff = if (judged.isEmpty()) null else judged.count { it.verdict != "ok" },
                stepsJudged = if (judged.isEmpty()) null else judged.size,
                note = c.summary,
            )
        }

        val done = mutableListOf<WeekItem>()
        val missed = mutableListOf<WeekItem>()
        val skipped = mutableListOf<WeekItem>()
        val upcoming = mutableListOf<WeekItem>()
        for (w in inWeek) {
            when {
                w.completedActivityId != null && w.completedActivityId in byId -> done += item(w, "done")
                w.skipped != null -> skipped += item(w, "skipped")
                w.date < today -> missed += item(w, "missed")
                else -> upcoming += item(w, "upcoming")
            }
        }
        val linked = inWeek.mapNotNull { it.completedActivityId }.toSet()
        val extra = runs.filter { it.id !in linked }.sortedBy { it.startLocal }
            .map { ExtraRun(it.id, it.date, it.name, round1(it.distanceM / 1000)) }

        val planned = round1(inWeek.filter { it.skipped == null }.sumOf { it.plannedKm })
        val soFar = round1(inWeek.filter { it.skipped == null && it.date <= today }.sumOf { it.plannedKm })
        val actual = round1(runs.sumOf { it.distanceM } / 1000)
        val percent = if (soFar > 0) (actual / soFar * 100).roundToInt() else null
        val marathon = marathonForecast(plan, week, today)
        val inProgress = today <= end

        val summary = WeekSummary(
            start, end, inProgress, week?.phase, week?.deload ?: false, week?.targetKm ?: planned, planned, soFar, actual, percent,
            done, missed, skipped, upcoming, extra, marathon, "",
        )
        return summary.copy(text = text(summary, lang))
    }

    private fun marathonForecast(plan: Plan, week: PlanWeek?, today: IsoDate): MarathonForecast? {
        week ?: return null
        val all = Estimates.forPlan(plan)
        val now = all.firstOrNull { it.weekIndex == week.index }?.times?.get(RaceDistance.MARATHON) ?: return null
        val before = all.firstOrNull { it.weekIndex == week.index - 1 }?.times?.get(RaceDistance.MARATHON)
        val race = plan.profile.races.filter { it.distance == RaceDistance.MARATHON && it.date >= today }.minByOrNull { it.date }
        val raceDay = race?.let { Estimates.forRace(plan, it, all)?.times?.get(RaceDistance.MARATHON) }
        return MarathonForecast(now, before, before?.let { now - it }, race?.id, race?.date, raceDay)
    }

    private fun round1(n: Double) = (n * 10).roundToInt() / 10.0

    private fun km(x: Double, lang: Lang) = "%.1f".format(java.util.Locale.US, x).let { if (lang == Lang.PL) it.replace('.', ',') else it }

    private fun text(s: WeekSummary, lang: Lang): String {
        val pl = lang == Lang.PL
        fun km(x: Double) = km(x, lang)
        val parts = mutableListOf<String>()
        val range = "${s.weekStart} – ${s.weekEnd}"
        parts += if (pl) (if (s.inProgress) "Tydzień w toku ($range)." else "Tydzień $range.")
                 else (if (s.inProgress) "Week in progress ($range)." else "Week $range.")
        if (s.plannedSoFarKm > 0 || s.actualKm > 0) {
            val head = if (pl) "Przebiegnięte ${km(s.actualKm)} km" else "Ran ${km(s.actualKm)} km"
            parts += if (s.volumePercent == null) (if (pl) "$head (w planie nic jeszcze nie przypadało)." else "$head (nothing was planned yet).") else {
                val diff = s.actualKm - s.plannedSoFarKm
                val verdict = when {
                    abs(diff) <= s.plannedSoFarKm * ON_PLAN -> if (pl) "zgodnie z planem" else "on plan"
                    diff > 0 -> if (pl) "o ${km(diff)} km więcej niż w planie" else "${km(diff)} km more than planned"
                    else -> if (pl) "o ${km(-diff)} km mniej niż w planie" else "${km(-diff)} km less than planned"
                }
                if (pl) "$head z ${km(s.plannedSoFarKm)} km zaplanowanych do dziś (${s.volumePercent}%): $verdict."
                else "$head of ${km(s.plannedSoFarKm)} km planned so far (${s.volumePercent}%): $verdict."
            }
        }
        if (s.inProgress && s.plannedKm > s.plannedSoFarKm) {
            val left = km(s.plannedKm - s.plannedSoFarKm)
            parts += if (pl) "Do końca tygodnia w planie jeszcze $left km." else "$left km still planned until the end of the week."
        }
        parts += if (pl)
            "Zrobione: ${s.done.size}, pominięte: ${s.missed.size}" + (if (s.skipped.isNotEmpty()) ", odpuszczone: ${s.skipped.size}" else "") +
                (if (s.inProgress) ", przed Tobą: ${s.upcoming.size}" else "") + "."
        else
            "Done: ${s.done.size}, missed: ${s.missed.size}" + (if (s.skipped.isNotEmpty()) ", skipped: ${s.skipped.size}" else "") +
                (if (s.inProgress) ", still ahead: ${s.upcoming.size}" else "") + "."
        val off = s.done.filter { it.distance != "ok" || it.pace != "ok" || (it.stepsOff ?: 0) > 0 }
        if (off.isNotEmpty()) parts += (if (pl) "Odstępstwa od planu (Garmin): " else "Deviations from the plan (Garmin): ") + off.joinToString("; ") { "${it.title} (${it.date})" } + "."
        if (s.missed.isNotEmpty()) parts += (if (pl) "Pominięte: " else "Missed: ") + s.missed.joinToString(", ") { "${it.title} (${it.date})" } + "."
        if (s.extraRuns.isNotEmpty()) parts += if (pl) "Biegi spoza planu: ${s.extraRuns.size} (${km(s.extraRuns.sumOf { it.km })} km)."
            else "Runs outside the plan: ${s.extraRuns.size} (${km(s.extraRuns.sumOf { it.km })} km)."
        s.marathon?.let { m ->
            val now = Durations.formatDuration(m.thisWeekSec)
            val label = if (pl) "Prognoza na maraton" else "Marathon forecast"
            parts += if (m.changeSec == null) "$label: $now."
            else {
                val d = m.changeSec.roundToInt()
                when {
                    d == 0 -> if (pl) "$label bez zmian: $now." else "$label unchanged: $now."
                    d < 0 -> if (pl) "$label: $now, szybciej o ${-d} s niż tydzień wcześniej." else "$label: $now, ${-d} s faster than a week earlier."
                    else -> if (pl) "$label: $now, wolniej o $d s niż tydzień wcześniej." else "$label: $now, $d s slower than a week earlier."
                }
            }
            if (m.raceDaySec != null && m.raceDate != null) parts += if (pl) "Na dzień startu (${m.raceDate}) przy wykonaniu planu: ${Durations.formatDuration(m.raceDaySec)}."
                else "On race day (${m.raceDate}) if the plan is completed: ${Durations.formatDuration(m.raceDaySec)}."
        }
        return parts.joinToString(" ")
    }
}
