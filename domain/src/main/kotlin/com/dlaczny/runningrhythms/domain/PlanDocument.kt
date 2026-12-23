package com.dlaczny.runningrhythms.domain

/** One workout as a printed plan shows it. */
data class DocWorkout(
    val date: IsoDate,
    /** Short weekday name in the document's language ("Mon", "pon."). */
    val weekday: String,
    val type: WorkoutType,
    val title: String,
    /** "10.0 km · 55 min · 5:30–5:50/km"; for a skipped or race day the same plus nothing extra. */
    val summary: String,
    /** The steps in one line: "2 km easy · 5 × (1 km 4:20–4:30 + 2 min jog) · 1 km cooldown". */
    val steps: String,
    val note: String?,
    val done: Boolean,
    val skipped: Boolean,
)

data class DocWeek(
    val index: Int,
    val start: IsoDate,
    val title: String,
    val targetKm: Double,
    val workouts: List<DocWorkout>,
)

data class PlanDoc(
    val title: String,
    /** Period and totals. */
    val subtitle: String,
    val races: List<String>,
    val weeks: List<DocWeek>,
    /** Words the renderer prints itself (footer, labels), already in the document's language. */
    val footer: String,
    val noteLabel: String,
)

/**
 * Turns the plan into a printable document model: the weeks and workouts from [from] to [to], with
 * the runner's notes. Pure text, so the same content serves the PDF in the app and the AI's tool.
 */
object PlanDocument {

    fun build(plan: Plan, lang: Lang = Lang.EN, from: IsoDate? = null, to: IsoDate? = null, today: IsoDate = Dates.today()): PlanDoc {
        fun t(en: String, pl: String) = if (lang == Lang.PL) pl else en
        val first = from ?: plan.workouts.minOfOrNull { it.date } ?: plan.weeks.firstOrNull()?.start ?: today
        val last = to ?: plan.workouts.maxOfOrNull { it.date } ?: first
        val weeks = plan.weeks.mapNotNull { w ->
            val ws = plan.workouts.filter { Dates.mondayOf(it.date) == w.start && it.date >= first && it.date <= last }.sortedBy { it.date }
            if (ws.isEmpty()) null else DocWeek(
                index = w.index + 1,
                start = w.start,
                title = t("Week ${w.index + 1}", "Tydzień ${w.index + 1}") + " · " + phase(w.phase, lang) + if (w.deload) t(" · deload", " · odpoczynek") else "",
                targetKm = w.targetKm,
                workouts = ws.map { doc(it, lang) },
            )
        }
        val km = plan.workouts.filter { it.date in first..last }.sumOf { it.plannedKm }
        val races = plan.profile.races.sortedBy { it.date }.filter { it.date in first..last }.map { r ->
            val goal = r.goalTimeSec?.let { " · " + t("goal ", "cel ") + Durations.formatDuration(it) } ?: ""
            "${r.date} · ${r.name ?: raceName(r.distance, lang)}$goal"
        }
        return PlanDoc(
            title = t("Training plan", "Plan treningowy") + plan.profile.name.takeIf { it.isNotBlank() }?.let { " – $it" }.orEmpty(),
            subtitle = "$first – $last · ${weeks.size} " + t("weeks", "tyg.") + " · ${fmt(km)} km",
            races = races,
            weeks = weeks,
            footer = t("Running Rhythms · printed ", "Running Rhythms · wydrukowano ") + today,
            noteLabel = t("Note", "Notatka"),
        )
    }

    private fun doc(w: Workout, lang: Lang): DocWorkout {
        fun t(en: String, pl: String) = if (lang == Lang.PL) pl else en
        val paces = w.steps.flatMap { if (it is RepeatStep) it.steps else listOf(it as SimpleStep) }
            .filter { it.kind == SimpleStepKind.RUN }.mapNotNull { it.pace }
        val pace = paces.firstOrNull()?.let { if (it.fast == it.slow) Durations.formatPace(it.fast.toDouble()) else Durations.formatPace(it.fast.toDouble()) + "–" + Durations.formatPace(it.slow.toDouble()) }
        val summary = listOfNotNull(
            if (w.plannedKm > 0) "${fmt(w.plannedKm)} km" else null,
            if (w.estDurationSec > 0) "~" + Durations.formatDuration(w.estDurationSec) else null,
            pace?.let { "$it/km" },
        ).joinToString(" · ")
        return DocWorkout(
            date = w.date,
            weekday = weekday(Dates.weekday(w.date), lang),
            type = w.type,
            title = w.title,
            summary = summary,
            steps = w.steps.joinToString(" · ") { stepText(it, lang) },
            note = w.note?.trim()?.takeIf { it.isNotEmpty() },
            done = w.completedActivityId != null,
            skipped = w.skipped != null,
        )
    }

    private fun stepText(s: Step, lang: Lang): String = when (s) {
        is RepeatStep -> "${s.times} × (" + s.steps.joinToString(" + ") { simple(it, lang) } + ")"
        is SimpleStep -> simple(s, lang)
    }

    private fun simple(s: SimpleStep, lang: Lang): String {
        fun t(en: String, pl: String) = if (lang == Lang.PL) pl else en
        val size = when {
            s.untilLap == true -> t("until lap", "do lapu")
            s.distanceM != null -> if (s.distanceM >= 1000) "${fmt(s.distanceM / 1000)} km" else "${s.distanceM.toInt()} m"
            s.timeSec != null -> if (s.timeSec < 60) "${s.timeSec.toInt()} s" else Durations.formatDuration(s.timeSec)
            else -> ""
        }
        val kind = when (s.kind) {
            SimpleStepKind.WARMUP -> t("warm-up", "rozgrzewka")
            SimpleStepKind.COOLDOWN -> t("cool-down", "schłodzenie")
            SimpleStepKind.RUN -> ""
            SimpleStepKind.RECOVERY -> t("jog", "trucht")
            SimpleStepKind.REST -> t("rest", "przerwa")
        }
        val pace = s.pace?.takeIf { s.kind != SimpleStepKind.REST }?.let {
            if (it.fast == it.slow) Durations.formatPace(it.fast.toDouble()) else Durations.formatPace(it.fast.toDouble()) + "–" + Durations.formatPace(it.slow.toDouble())
        }
        return listOfNotNull(size.ifEmpty { null }, kind.ifEmpty { null }, pace).joinToString(" ")
    }

    private fun phase(p: Phase, lang: Lang): String = when (p) {
        Phase.RECOVERY -> if (lang == Lang.PL) "regeneracja" else "recovery"
        Phase.BASE -> if (lang == Lang.PL) "baza" else "base"
        Phase.BUILD -> if (lang == Lang.PL) "budowanie" else "build"
        Phase.PEAK -> if (lang == Lang.PL) "szczyt" else "peak"
        Phase.TAPER -> if (lang == Lang.PL) "tapering" else "taper"
    }

    private fun raceName(d: RaceDistance, lang: Lang): String = when (d) {
        RaceDistance.FIVE_K -> "5K"
        RaceDistance.TEN_K -> "10K"
        RaceDistance.HALF -> if (lang == Lang.PL) "półmaraton" else "half marathon"
        RaceDistance.MARATHON -> if (lang == Lang.PL) "maraton" else "marathon"
    }

    private fun weekday(d: Int, lang: Lang): String =
        (if (lang == Lang.PL) listOf("pon.", "wt.", "śr.", "czw.", "pt.", "sob.", "niedz.") else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"))[d]

    private fun fmt(km: Double): String = if (km == Math.rint(km)) km.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", km)
}
