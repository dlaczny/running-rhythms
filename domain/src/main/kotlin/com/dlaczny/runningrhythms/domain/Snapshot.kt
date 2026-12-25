package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable

/** What a change log entry keeps from before the change: the plan, the race list and the shoes. */
@Serializable
data class Snapshot(val plan: Plan? = null, val races: List<Race>? = null, val shoes: ShoeData? = null)

/** Plain lines (English or Polish) saying what changed between two snapshots, for the change log and the AI. */
object PlanDiff {
    private fun tr(lang: Lang, en: String, pl: String) = if (lang == Lang.PL) pl else en

    private fun raceText(r: Race, lang: Lang) = buildString {
        append(r.name ?: distName(r.distance, lang)); append(" ${r.date}")
        append(if (r.priority == RacePriority.A) tr(lang, " (goal race", " (na wynik") else tr(lang, " (training race", " (treningowy"))
        r.goalTimeSec?.let { append(tr(lang, ", goal ", ", cel ") + Durations.formatDuration(it)) }
        append(")")
    }

    private fun distName(d: RaceDistance, lang: Lang) = when (d) {
        RaceDistance.FIVE_K -> "5 km"; RaceDistance.TEN_K -> "10 km"
        RaceDistance.HALF -> tr(lang, "Half marathon", "Półmaraton"); RaceDistance.MARATHON -> tr(lang, "Marathon", "Maraton")
    }

    private fun days(d: List<Int>?, lang: Lang) = d?.joinToString(",") {
        (if (lang == Lang.PL) listOf("pn", "wt", "śr", "cz", "pt", "so", "nd") else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"))[it]
    } ?: "—"

    fun lines(before: Snapshot, after: Snapshot, max: Int = 30, lang: Lang = Lang.EN): List<String> {
        val out = mutableListOf<String>()
        val rb = before.races ?: before.plan?.profile?.races.orEmpty()
        val ra = after.races ?: after.plan?.profile?.races.orEmpty()
        for (r in ra) {
            val old = rb.firstOrNull { it.id == r.id }
            if (old == null) out += tr(lang, "Race added: ", "Start dodany: ") + raceText(r, lang)
            else if (old != r) out += tr(lang, "Race changed: ", "Start zmieniony: ") + "${raceText(old, lang)} → ${raceText(r, lang)}"
        }
        rb.filter { r -> ra.none { it.id == r.id } }.forEach { out += tr(lang, "Race removed: ", "Start usunięty: ") + raceText(it, lang) }

        val pb = before.plan?.profile
        val pa = after.plan?.profile
        if (pb != null && pa != null) {
            fun field(name: String, a: Any?, b: Any?) { if (a != b) out += "$name: $a → $b" }
            field(tr(lang, "Run days", "Dni biegowe"), days(pb.runDays, lang), days(pa.runDays, lang))
            field(tr(lang, "Alternate-week days", "Dni co drugi tydzień"), days(pb.altRunDays, lang), days(pa.altRunDays, lang))
            field(tr(lang, "Long run day", "Dzień długiego biegu"), days(listOf(pb.longRunDay), lang), days(listOf(pa.longRunDay), lang))
            field(tr(lang, "Level", "Poziom"), pb.level.name.lowercase(), pa.level.name.lowercase())
            field(tr(lang, "Weekly mileage", "Kilometraż tygodniowy"), pb.currentWeeklyKm, pa.currentWeeklyKm)
            field(tr(lang, "Longest run", "Najdłuższy bieg"), pb.longestRecentRunKm, pa.longestRecentRunKm)
            if (pb.recentRace != pa.recentRace) { val inW = tr(lang, " in ", " w "); out += tr(lang, "Current result: ", "Aktualny wynik: ") + "${pb.recentRace.distanceKm} km$inW${Durations.formatDuration(pb.recentRace.timeSec)} → ${pa.recentRace.distanceKm} km$inW${Durations.formatDuration(pa.recentRace.timeSec)}" }
            if (pb.timeOff.orEmpty() != pa.timeOff.orEmpty()) { val none = tr(lang, "none", "brak"); out += tr(lang, "Time off: ", "Urlopy/przerwy: ") + "${pb.timeOff.orEmpty().joinToString { "${it.from}–${it.to}" }.ifEmpty { none }} → ${pa.timeOff.orEmpty().joinToString { "${it.from}–${it.to}" }.ifEmpty { none }}" }
            field(tr(lang, "Strength & mobility", "Siła i mobilność"), support(pb.support, lang), support(pa.support, lang))
        } else if (pb == null && pa != null) out += tr(lang, "Plan created", "Plan utworzony")
        else if (pb != null && pa == null) out += tr(lang, "Plan deleted", "Plan usunięty")

        // Workouts by day: a regenerated plan has new ids, so the day is what the reader recognises.
        fun label(w: Workout) = "${w.title} (${w.plannedKm} km)" + if (w.skipped != null) tr(lang, " [skipped]", " [pominięty]") else ""
        val wb = before.plan?.workouts.orEmpty().groupBy { it.date }
        val wa = after.plan?.workouts.orEmpty().groupBy { it.date }
        val workoutLines = mutableListOf<String>()
        for (date in (wb.keys + wa.keys).sorted()) {
            val o = wb[date].orEmpty().map(::label).sorted()
            val n = wa[date].orEmpty().map(::label).sorted()
            when {
                o == n -> {}
                o.isEmpty() -> workoutLines += "$date: " + tr(lang, "new workout ", "nowy trening ") + n.joinToString(" + ")
                n.isEmpty() -> workoutLines += "$date: " + tr(lang, "removed ", "usunięty ") + o.joinToString(" + ")
                else -> workoutLines += "$date: ${o.joinToString(" + ")} → ${n.joinToString(" + ")}"
            }
        }
        out += workoutLines.take(max)
        if (workoutLines.size > max) out += tr(lang, "…and ${workoutLines.size - max} more workout changes", "…i ${workoutLines.size - max} innych zmian treningów")

        // Single sessions only when the settings stayed: new settings lay out all of them again.
        if (pb != null && pa != null && pb.support == pa.support) {
            val sb = before.plan.supportSessions.orEmpty().associateBy { it.id }
            val sa = after.plan.supportSessions.orEmpty().associateBy { it.id }
            val lines = (sb.keys + sa.keys).mapNotNull { id -> sessionLine(sb[id], sa[id], lang)?.let { ((sa[id] ?: sb[id])!!.date) to it } }.sortedBy { it.first }.map { it.second }
            // A regenerated plan gives every session a new id; listing them all says nothing.
            if (lines.size <= MAX_SESSION_LINES) out += lines
        }
        return out
    }

    private const val MAX_SESSION_LINES = 10

    private fun support(s: SupportSettings?, lang: Lang): String = if (s?.enabled != true) tr(lang, "off", "wyłączone") else buildString {
        append(tr(lang, "${s.strengthPerWeek} × strength, ${s.mobilityPerWeek} × mobility, ${s.minutes} min", "${s.strengthPerWeek} × siła, ${s.mobilityPerWeek} × mobilność, ${s.minutes} min"))
        s.days?.let { append(", " + days(it, lang)) }
        append(tr(lang, ", equipment: ", ", sprzęt: ") + s.equipment.joinToString { it.label(lang) }.ifEmpty { tr(lang, "none", "brak") })
        if (s.singleWeight) append(tr(lang, ", one weight", ", jeden ciężar"))
    }

    private fun sessionLine(a: SupportSession?, b: SupportSession?, lang: Lang): String? {
        fun list(s: SupportSession) = s.exercises.joinToString { "${it.name(lang)} ${it.detail}" }
        return when {
            a == b -> null
            a == null -> "${b!!.date}: " + tr(lang, "new session ", "nowa sesja ") + b.title
            b == null -> "${a.date}: " + tr(lang, "removed session ", "usunięta sesja ") + a.title
            a.done != b.done -> "${b.date}: ${b.title} " + if (b.done) tr(lang, "done", "zrobiona") else tr(lang, "not done", "niezrobiona")
            a.date != b.date -> "${b.title}: ${a.date} → ${b.date}"
            a.exercises != b.exercises -> "${b.date}: ${b.title}: ${list(a)} → ${list(b)}"
            else -> "${b.date}: ${a.title} (${a.minutes} min) → ${b.title} (${b.minutes} min)"
        }
    }
}
