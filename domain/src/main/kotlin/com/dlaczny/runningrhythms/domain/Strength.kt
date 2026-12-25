package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Strength and mobility sessions next to the runs. They are not workouts: they have no distance,
// do not count towards weekly mileage, the plan check or Garmin, and never take a run's day.

@Serializable
enum class SupportKind {
    @SerialName("strength") STRENGTH,
    @SerialName("mobility") MOBILITY,
}

/** Strength & mobility settings. A profile without them (null) has never turned the feature on. */
@Serializable
data class SupportSettings(
    /** Off keeps the other settings, such as the equipment, for the next time. */
    val enabled: Boolean = true,
    val strengthPerWeek: Int = 1,
    val mobilityPerWeek: Int = 1,
    /** Length of one session, minutes. */
    val minutes: Int = 20,
    /** Preferred weekdays (0=Mon … 6=Sun); the app picks other days when these do not fit the runs. */
    val days: List<Weekday>? = null,
    /** What the runner has at home; exercises that need something else are not planned. */
    val equipment: List<Equipment> = emptyList(),
    /** Only one dumbbell or kettlebell at home, not a pair: exercises made for two show how to do them with one. */
    val singleWeight: Boolean = false,
)

/**
 * One exercise of a session. With an [id] it comes from the catalogue ([Exercises]), which gives it an
 * animation and instructions; [name] is then only a fallback, because screens name it in the phone's language.
 */
@Serializable
data class Exercise(
    val name: String,
    /** The dose, such as "3 × 12 per leg". */
    val detail: String,
    val id: String? = null,
) {
    val def: ExerciseDef? get() = Exercises.find(id)
    fun name(lang: Lang): String = def?.name(lang) ?: name
}

@Serializable
data class SupportSession(
    val id: String,
    val date: IsoDate,
    val kind: SupportKind,
    val title: String,
    val minutes: Int,
    val exercises: List<Exercise>,
    val note: String? = null,
    /** The runner marked it as done. */
    val done: Boolean = false,
    /** Added or edited by hand (the runner or the AI): a replan keeps it. */
    val manual: Boolean = false,
)

object Strength {
    const val MAX_PER_WEEK = 3
    val MINUTES = 10..60

    private val HARD = setOf(WorkoutType.TEMPO, WorkoutType.INTERVALS, WorkoutType.HILLS, WorkoutType.LONG, WorkoutType.PROGRESSION, WorkoutType.FARTLEK, WorkoutType.RACE)

    fun validate(s: SupportSettings) {
        require(s.strengthPerWeek in 0..MAX_PER_WEEK && s.mobilityPerWeek in 0..MAX_PER_WEEK) { "Sessions per week: 0–$MAX_PER_WEEK." }
        require(s.minutes in MINUTES) { "Session length: ${MINUTES.first}–${MINUTES.last} minutes." }
        require(s.days.orEmpty().all { it in 0..6 }) { "Days are numbers 0–6." }
    }

    /**
     * Sessions for every day from [from] (default the plan start) to the last workout. Strength goes on
     * easy or free days, not on or just before a hard run or a race; mobility fits nearly anywhere.
     */
    fun build(
        profile: Profile,
        weeks: List<PlanWeek>,
        workouts: List<Workout>,
        lang: Lang,
        newId: () -> String,
        from: IsoDate = profile.startDate,
    ): List<SupportSession>? {
        val s = profile.support?.takeIf { it.enabled } ?: return null
        validate(s)
        if (workouts.isEmpty() || s.strengthPerWeek + s.mobilityPerWeek == 0) return emptyList()
        val first = maxOf(from, profile.startDate)
        val last = workouts.maxOf { it.date }
        val byDate = workouts.associateBy { it.date }
        val races = workouts.filter { it.type == WorkoutType.RACE }.map { it.date }
        val deload = weeks.filter { it.deload }.map { it.start }.toSet()
        val phaseOf = weeks.associate { it.start to it.phase }
        val out = ArrayList<SupportSession>()
        var strengthN = 0
        var mobilityN = 0
        var monday = Dates.mondayOf(first)
        while (monday <= last) {
            val days = (0..6).map { Dates.addDays(monday, it) }.filter { it in first..last && !Generator.isTimeOff(profile, it) }
            val taper = phaseOf[monday] == Phase.TAPER
            val light = taper || monday in deload
            val chosen = ArrayList<IsoDate>()
            fun pick(kind: SupportKind): IsoDate? {
                val best = days.filter { it !in chosen && it !in races }
                    .map { it to score(it, kind, byDate, races, chosen, s) }
                    .filter { it.second < 100 }
                    .minByOrNull { it.second } ?: return null
                chosen += best.first
                return best.first
            }
            val strengthCount = if (taper) minOf(1, s.strengthPerWeek) else s.strengthPerWeek
            repeat(strengthCount) { pick(SupportKind.STRENGTH)?.let { d -> out += session(d, SupportKind.STRENGTH, strengthN++, s, light, lang, newId) } }
            repeat(s.mobilityPerWeek) { pick(SupportKind.MOBILITY)?.let { d -> out += session(d, SupportKind.MOBILITY, mobilityN++, s, light, lang, newId) } }
            monday = Dates.addDays(monday, 7)
        }
        return out.sortedBy { it.date }
    }

    private fun score(d: IsoDate, kind: SupportKind, byDate: Map<IsoDate, Workout>, races: List<IsoDate>, chosen: List<IsoDate>, s: SupportSettings): Int {
        val w = byDate[d]
        val tomorrow = byDate[Dates.addDays(d, 1)]
        var score = 0
        if (kind == SupportKind.STRENGTH) {
            if (w != null && w.type in HARD) score += 100
            if (tomorrow != null && tomorrow.type in HARD) score += 50
            if (races.any { r -> val n = Dates.daysBetween(d, r); n in 1..3 || n in -1..0 }) score += 100
            if (w == null) score += 5
        } else {
            if (w != null && w.type in HARD && w.type != WorkoutType.LONG) score += 20
            if (w != null) score += 3
        }
        if (chosen.any { Math.abs(Dates.daysBetween(it, d)) == 1 }) score += 10
        if (s.days != null && Dates.weekday(d) in s.days) score -= 20
        return score
    }

    /** What a session is made of, most important first; a short session stops early. */
    private val STRENGTH_A = listOf(Slot.SQUAT, Slot.GLUTES, Slot.CALVES, Slot.CORE, Slot.HIPS, Slot.UPPER, Slot.STABILITY, Slot.LUNGE)
    private val STRENGTH_B = listOf(Slot.HINGE, Slot.LUNGE, Slot.STABILITY, Slot.CALVES, Slot.HIPS, Slot.UPPER, Slot.CORE, Slot.GLUTES)
    private val MOBILITY_A = listOf(Slot.SPINE, Slot.HIP_FRONT, Slot.HAMSTRINGS, Slot.ANKLES, Slot.HIP_OPENER, Slot.THIGHS)
    private val MOBILITY_B = listOf(Slot.HIP_OPENER, Slot.ANKLES, Slot.HIP_FRONT, Slot.SPINE, Slot.THIGHS, Slot.HAMSTRINGS)

    /**
     * The [n]th session of its [kind]: one exercise per slot until [SupportSettings.minutes] are full. Exercises
     * rotate from session to session. A [light] week has one set less.
     */
    fun exercises(kind: SupportKind, n: Int, s: SupportSettings, lang: Lang, light: Boolean = false): List<Exercise> {
        val slots = when (kind) {
            SupportKind.STRENGTH -> if (n % 2 == 0) STRENGTH_A else STRENGTH_B
            SupportKind.MOBILITY -> if (n % 2 == 0) MOBILITY_A else MOBILITY_B
        }
        val out = LinkedHashMap<String, Exercise>()
        var left = s.minutes * 60
        // Longer sessions go round the slots again with the next exercise of each.
        for (round in 0..2) for (slot in slots) {
            val options = Exercises.rotation(slot, s.equipment)
            if (round >= options.size) continue
            val e = options[(n / 2 + round) % options.size]
            val sets = if (light && kind == SupportKind.STRENGTH) maxOf(1, e.sets - 1) else e.sets
            // An exercise that overshoots by more than half its length is one too many.
            if (out.size >= MIN_EXERCISES && left < e.estimate(sets) / 2) return out.values.toList()
            if (e.id in out) continue
            out[e.id] = Exercise(e.name(lang), e.dose(lang, sets), e.id)
            left -= e.estimate(sets)
        }
        return out.values.toList()
    }

    private const val MIN_EXERCISES = 3

    private fun session(date: IsoDate, kind: SupportKind, n: Int, s: SupportSettings, light: Boolean, lang: Lang, newId: () -> String): SupportSession {
        val title = when (kind) {
            SupportKind.STRENGTH -> (if (lang == Lang.PL) "Siła " else "Strength ") + if (n % 2 == 0) "A" else "B"
            SupportKind.MOBILITY -> if (lang == Lang.PL) "Mobilność" else "Mobility"
        }
        return SupportSession(newId(), date, kind, title, s.minutes, exercises(kind, n, s, lang, light))
    }

    /**
     * The sessions of a regenerated plan: what is behind [resume] or was done by hand stays,
     * the new ones fill the rest.
     */
    fun merge(old: Plan?, generated: List<SupportSession>?, resume: IsoDate): List<SupportSession>? {
        val kept = old?.supportSessions.orEmpty().filter { it.date < resume || it.done || it.manual }
        val keptKeys = kept.map { it.date to it.kind }.toSet()
        val added = generated.orEmpty().filter { it.date >= resume && (it.date to it.kind) !in keptKeys }
        return (kept + added).sortedBy { it.date }.ifEmpty { if (generated == null) null else emptyList() }
    }
}
