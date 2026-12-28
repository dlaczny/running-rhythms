package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Pace Insights: after the hard sessions, are the planned paces still right? Speed sessions (tempo,
// intervals, reps) are judged for the speed source, race-pace work in long runs for the endurance
// source. When the runner is clearly faster or slower than prescribed over several sessions, the
// app offers a new base race time for that source. Accepting changes only the paces of the
// workouts still to come (the plan is rebuilt from today), never the structure.

@Serializable
enum class InsightStatus {
    /** Too few sessions since the last reset to say anything. */
    @SerialName("monitoring") MONITORING,
    @SerialName("on_point") ON_POINT,
    /** Clearly faster than prescribed: a faster base time is offered. */
    @SerialName("ahead") AHEAD,
    /** Clearly slower than prescribed: a slower base time is offered. */
    @SerialName("review") REVIEW,
    /** Paces within the sessions vary too much to recommend anything. */
    @SerialName("variable") VARIABLE,
    /** Pace is off but the heart rate does not back it up (faster at a high heart rate, slower at an easy one): no change. */
    @SerialName("hold") HOLD,
}

/** One finished hard session as the insight sees it. [deviationPct]: positive = slower than the target range's middle. */
@Serializable
data class SessionSignal(
    val workoutId: String,
    val date: IsoDate,
    val title: String,
    val source: PaceSource,
    val deviationPct: Double,
    /** Spread of the reps' paces, percent of the target (standard deviation). */
    val spreadPct: Double,
    val reps: Int,
    val repsInRange: Int,
    /** Average heart rate of the counted reps as a percent of max heart rate; null without heart rate data. */
    val hrPctMax: Double? = null,
)

@Serializable
data class PaceExample(val zone: PaceZone, val nowPace: Int, val newPace: Int)

/** A proposed new base time for one pace source. [shiftSec] is negative for a faster time. */
@Serializable
data class PaceOffer(
    val source: PaceSource,
    val distance: RaceDistance,
    val currentTimeSec: Double,
    val proposedTimeSec: Double,
    val shiftSec: Double,
    /** Change of fitness in VDOT points that accepting applies to the source. */
    val vdotDelta: Double,
    val examples: List<PaceExample>,
    val text: String,
    /** One line per run the offer rests on: date, session, pace against target and heart rate. */
    val evidence: List<String> = emptyList(),
)

@Serializable
data class SourceInsight(
    val source: PaceSource,
    val status: InsightStatus,
    /** The last sessions counted (newest last), at most [PaceInsights.WINDOW]. */
    val sessions: List<SessionSignal>,
    /** Sessions still needed before a recommendation (0 once there are enough). */
    val sessionsNeeded: Int,
    val offer: PaceOffer?,
    val text: String,
)

/** What happened to an offer. */
@Serializable
data class OfferRecord(
    val at: String,
    val source: PaceSource,
    val distance: RaceDistance,
    val fromSec: Double,
    val toSec: Double,
    /** "accepted" or "declined". */
    val outcome: String,
    val by: ChangeAuthor,
    /** For a declined offer: too_hard, too_easy, dont_trust, recording_issue, overtraining_worry or other. */
    val reason: String? = null,
)

/** What the app remembers between evaluations: where monitoring restarted and the decisions made. */
@Serializable
data class InsightsState(
    /** Sessions before this date are not counted for the source (set when an offer was accepted or declined). */
    val resetFrom: Map<PaceSource, IsoDate> = emptyMap(),
    val records: List<OfferRecord> = emptyList(),
    /** Races and time trials (their activity ids) whose offer was accepted or declined. */
    val raceDecisions: List<Long> = emptyList(),
)

@Serializable
data class PaceInsightsReport(
    val asOf: IsoDate,
    /** The most actionable of the sources: an offer first, then variable, on point, monitoring. */
    val combined: InsightStatus,
    val sources: List<SourceInsight>,
    val history: List<OfferRecord>,
    val text: String,
    /** A recent race or time trial that shows clearly better fitness than the plan expects. */
    val raceOffer: RaceOffer? = null,
)

object PaceInsights {
    /** Sessions looked at per source. */
    const val WINDOW = 5
    /** Sessions (with heart rate) needed before the first recommendation. */
    const val MIN_SESSIONS = 3
    /** The sessions an offer rests on must span at least this many days: one good or bad week is not a trend. */
    const val MIN_SPAN_DAYS = 10
    /** Days after an accepted or declined offer during which no new offer appears. */
    const val COOLDOWN_DAYS = 14
    /** Runs this many days after an illness do not count. */
    private const val SICK_BUFFER_DAYS = 4
    /** Effort ceiling for a rep zone, as a share of max heart rate: running faster than prescribed above it is effort, not fitness. */
    private val HR_CEILING = mapOf(
        PaceZone.THRESHOLD to 0.92, PaceZone.TEN_K to 0.95, PaceZone.FIVE_K to 0.97, PaceZone.INTERVAL to 0.98, PaceZone.REP to 0.99,
        PaceZone.HALF to 0.90, PaceZone.MARATHON to 0.88,
    )
    /** Slower than prescribed counts as lost fitness only when the heart rate was within this share of the ceiling. */
    private const val HR_SLACK = 0.05
    /** Median deviation (fraction of the target pace) at which paces count as off. */
    private const val OFF = 0.02
    /** A single session counts towards "faster/slower" beyond this. */
    private const val SESSION_OFF = 0.012
    /** Spread of reps (fraction) above which a session is variable. */
    private const val VARIABLE_SPREAD = 0.045
    /** Share of the deviation the offer follows: cautious on purpose. */
    private const val DAMPING = 0.7
    private const val MAX_SHIFT_UP = 0.025
    private const val MAX_SHIFT_DOWN = 0.02
    private const val MIN_SHIFT_SEC = 5.0
    private const val MIN_REP_M = 200.0

    val DECLINE_REASONS = listOf("too_hard", "too_easy", "dont_trust", "recording_issue", "overtraining_worry", "other")

    private val SPEED_ZONES = setOf(PaceZone.THRESHOLD, PaceZone.TEN_K, PaceZone.FIVE_K, PaceZone.INTERVAL, PaceZone.REP)
    private val ENDURANCE_ZONES = setOf(PaceZone.MARATHON, PaceZone.HALF)

    private fun tr(lang: Lang, en: String, pl: String) = if (lang == Lang.PL) pl else en

    /** Where counting starts for [source]: the plan's start, or the last accept or decline. */
    private fun from(plan: Plan, state: InsightsState, source: PaceSource): IsoDate =
        listOfNotNull(plan.profile.startDate, state.resetFrom[source]).max()

    /** The session's signal for [source], or null when it does not count (no laps, no matching steps, not run as planned). */
    fun signal(w: Workout, a: Activity, source: PaceSource, lang: Lang = Lang.EN, maxHr: Int? = null): SessionSignal? {
        if (w.raceId != null || w.skipped != null) return null
        val zones = if (source == PaceSource.SPEED) SPEED_ZONES else ENDURANCE_ZONES
        val flat = Compare.flatten(w.steps)
        val c = Compare.compare(w, a, lang)
        if (c.steps.size != flat.size || c.steps.isEmpty()) return null
        // An incomplete session (a short run, missing reps) says little about the paces.
        if (c.distance == "shorter") return null
        val hrs = mutableListOf<Double>()
        val ceilings = mutableListOf<Double>()
        val devs = flat.zip(c.steps).mapNotNull { (step, r) ->
            val target = step.pace
            val pace = r.actualPace
            if (step.kind != SimpleStepKind.RUN || step.zone !in zones || target == null || pace == null || r.actualM < MIN_REP_M) null
            else {
                val mid = (target.fast + target.slow) / 2.0
                if (r.avgHr != null && maxHr != null && maxHr > 0) { hrs += r.avgHr / maxHr; ceilings += HR_CEILING.getValue(step.zone!!) }
                Triple((pace - mid) / mid, r.verdict == "ok", mid)
            }
        }
        if (devs.isEmpty()) return null
        val mean = devs.map { it.first }.average()
        val sd = if (devs.size < 2) 0.0 else sqrt(devs.map { (it.first - mean) * (it.first - mean) }.sum() / (devs.size - 1))
        // Heart rate counts only when every counted rep has it; the ceiling is the zone's, averaged over the reps.
        val hr = if (hrs.size == devs.size) (hrs.average() / ceilings.average()) * 100 else null
        return SessionSignal(w.id, w.date, w.title, source, mean * 100, sd * 100, devs.size, devs.count { it.second }, hr)
    }

    /** Every counted session of [source] since monitoring began, oldest first. */
    fun sessions(plan: Plan, activities: List<Activity>, state: InsightsState, source: PaceSource, lang: Lang = Lang.EN, maxHr: Int? = null): List<SessionSignal> {
        val start = from(plan, state, source)
        val byId = activities.associateBy { it.id }
        val sick = plan.sickDays.orEmpty()
        // Runs during or just after an illness say nothing about fitness.
        fun afterIllness(d: IsoDate) = sick.any { it <= d && Dates.daysBetween(it, d) <= SICK_BUFFER_DAYS }
        return plan.workouts.filter { it.date >= start && it.completedActivityId != null && !afterIllness(it.date) }
            .sortedBy { it.date }
            .mapNotNull { w -> w.run(byId)?.let { signal(w, it, source, lang, maxHr) } }
    }

    private fun median(xs: List<Double>): Double {
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    fun evaluate(plan: Plan, activities: List<Activity>, state: InsightsState, today: IsoDate, lang: Lang = Lang.EN, athlete: Athlete? = null, races: List<Race> = plan.profile.races): PaceInsightsReport {
        val maxHr = athlete?.heartRate?.maxHr ?: athlete?.heartRate?.zoneFloors?.getOrNull(4)?.let { (it / 0.9).roundToInt() }
        val sources = PaceSource.entries.map { insight(plan, activities, state, today, it, lang, maxHr) }
        // Accepting rebuilds the plan, which needs a race still to come.
        val race = if (races.any { it.date >= today }) RaceResults.offer(plan, activities, state, today, lang) else null
        val combined = if (race != null) InsightStatus.AHEAD else listOf(InsightStatus.AHEAD, InsightStatus.REVIEW).firstOrNull { s -> sources.any { it.status == s && it.offer != null } }
            ?: listOf(InsightStatus.HOLD, InsightStatus.VARIABLE, InsightStatus.ON_POINT, InsightStatus.MONITORING).first { s -> sources.any { it.status == s } }
        val text = (listOfNotNull(race?.text) + sources.map { it.text }).joinToString(" ")
        return PaceInsightsReport(today, combined, sources, state.records.takeLast(20), text, race)
    }

    private fun insight(plan: Plan, activities: List<Activity>, state: InsightsState, today: IsoDate, source: PaceSource, lang: Lang, maxHr: Int?): SourceInsight {
        val name = if (source == PaceSource.SPEED) tr(lang, "Speed paces", "Tempa szybkościowe") else tr(lang, "Endurance paces", "Tempa wytrzymałościowe")
        val counted = sessions(plan, activities, state, source, lang, maxHr)
        val all = counted.takeLast(WINDOW)
        val ps = plan.profile.paceState
        if (ps == null) {
            return SourceInsight(source, InsightStatus.MONITORING, all, 0, null, "$name: " + tr(lang, "this plan has no separate pace sources, so there is nothing to adjust. Regenerate the plan to enable it.", "ten plan nie ma osobnych źródeł tempa, więc nie ma czego korygować. Przelicz plan, żeby to włączyć."))
        }
        if (all.size < MIN_SESSIONS) {
            val need = MIN_SESSIONS - all.size
            return SourceInsight(source, InsightStatus.MONITORING, all, need, null,
                "$name: " + tr(lang, "watching. $need more hard session(s) with laps needed before I can say whether the paces fit.", "obserwuję. Potrzeba jeszcze $need mocnych treningów z okrążeniami, żeby ocenić, czy tempa pasują."))
        }
        // Heart rate is required to back a change; without it nothing is proposed.
        if (all.any { it.hrPctMax == null }) {
            val n = all.count { it.hrPctMax == null }
            return SourceInsight(source, InsightStatus.MONITORING, all, 0, null,
                "$name: " + tr(lang, "$n of the last ${all.size} sessions have no heart rate (or max heart rate is unknown), so I do not propose a change. Sync runs with laps and heart rate from Garmin.", "w $n z ostatnich ${all.size} treningów brakuje tętna (albo nie znam tętna maksymalnego), więc nie proponuję zmiany. Zsynchronizuj biegi z okrążeniami i tętnem z Garmina."))
        }
        val span = Dates.daysBetween(all.first().date, all.last().date)
        if (span < MIN_SPAN_DAYS) {
            return SourceInsight(source, InsightStatus.MONITORING, all, 0, null,
                "$name: " + tr(lang, "these sessions cover only $span days; I want a trend over at least $MIN_SPAN_DAYS days before proposing a change.", "te treningi obejmują tylko $span dni; chcę zobaczyć trend z co najmniej $MIN_SPAN_DAYS dni, zanim zaproponuję zmianę."))
        }
        val variable = all.count { it.spreadPct / 100 > VARIABLE_SPREAD }
        if (variable * 2 >= all.size) {
            return SourceInsight(source, InsightStatus.VARIABLE, all, 0, null,
                "$name: " + tr(lang, "your pace varies a lot within the sessions, so I make no recommendation. Steadier reps would give a clearer picture.", "tempo mocno się waha w treningach, więc nie rekomenduję zmiany. Równiejsze odcinki dadzą wyraźniejszy obraz."))
        }
        val med = median(all.map { it.deviationPct }) / 100
        val faster = all.count { it.deviationPct / 100 < -SESSION_OFF }
        val slower = all.count { it.deviationPct / 100 > SESSION_OFF }
        val need = Math.ceil(all.size * 0.6).toInt()
        val status = when {
            med <= -OFF && faster >= need -> InsightStatus.AHEAD
            med >= OFF && slower >= need -> InsightStatus.REVIEW
            else -> InsightStatus.ON_POINT
        }
        // The heart rate has to agree with the pace: faster at a normal heart rate, slower at a working one.
        if (status != InsightStatus.ON_POINT) {
            val hr = median(all.map { it.hrPctMax!! }) / 100   // 1.0 = at the zone's effort ceiling
            if (status == InsightStatus.AHEAD && hr > 1.0) {
                return SourceInsight(source, InsightStatus.HOLD, all, 0, null, "$name: " + tr(lang, "you run faster than prescribed, but at a high heart rate (above the usual effort for these zones). That is effort, not new fitness, so I change nothing.", "biegasz szybciej niż w planie, ale przy wysokim tętnie (powyżej typowego wysiłku dla tych stref). To wysiłek, nie nowa forma, więc nic nie zmieniam."))
            }
            if (status == InsightStatus.REVIEW && hr < 1.0 - HR_SLACK - 0.1) {
                return SourceInsight(source, InsightStatus.HOLD, all, 0, null, "$name: " + tr(lang, "you run slower than prescribed, but at a low heart rate. That looks like holding back or fatigue rather than lost fitness, so I change nothing.", "biegasz wolniej niż w planie, ale przy niskim tętnie. To wygląda na zachowawczy bieg albo zmęczenie, a nie utratę formy, więc nic nie zmieniam."))
            }
        }
        if (status == InsightStatus.ON_POINT) {
            return SourceInsight(source, status, all, 0, null, "$name: " + tr(lang, "on point, the paces fit your running.", "w punkt, tempa pasują do Twojego biegania."))
        }
        val last = state.records.filter { it.source == source }.maxOfOrNull { it.at.take(10) }
        if (last != null && Dates.daysBetween(last, today) < COOLDOWN_DAYS) {
            return SourceInsight(source, InsightStatus.MONITORING, all, 0, null, "$name: " + tr(lang, "a proposal was decided on $last; the next one can come after $COOLDOWN_DAYS days.", "o poprzedniej propozycji zdecydowano $last; kolejna może pojawić się po $COOLDOWN_DAYS dniach."))
        }
        val offer = offerFor(plan, state, source, med, today, lang, all)
        val pct = "%.1f".format(java.util.Locale.US, abs(med * 100)).let { if (lang == Lang.PL) it.replace('.', ',') else it }
        val text = if (offer == null) {
            "$name: " + tr(lang, "you run ${if (status == InsightStatus.AHEAD) "faster" else "slower"} than prescribed (about $pct%), but a change would break the balance between speed and endurance times. Adjust the other time first.",
                "biegasz ${if (status == InsightStatus.AHEAD) "szybciej" else "wolniej"} niż w planie (około $pct%), ale zmiana zaburzyłaby relację czasów szybkości i wytrzymałości. Najpierw skoryguj drugi czas.")
        } else offer.text
        return SourceInsight(source, status, all, 0, offer, text)
    }

    /** The proposed time for [source] given the median deviation [dev] (fraction), or null when it would not validate. */
    private fun offerFor(plan: Plan, state: InsightsState, source: PaceSource, dev: Double, today: IsoDate, lang: Lang, basis: List<SessionSignal>): PaceOffer? {
        val ps = plan.profile.paceState ?: return null
        val bench = if (source == PaceSource.SPEED) ps.speed else ps.endurance
        val week = plan.weeks.lastOrNull { it.start <= today } ?: return null
        val nowVdot = (if (source == PaceSource.SPEED) week.speedVdot else week.enduranceVdot) ?: return null
        val nowTime = PaceMath.predictRaceTime(nowVdot, bench.distance.metres)
        // Pace and race time scale the same way, so the deviation carries over to the time.
        val raw = (dev * DAMPING).coerceIn(-MAX_SHIFT_DOWN, MAX_SHIFT_UP)
        val shift = (nowTime * raw / 5).roundToInt() * 5.0
        if (abs(shift) < MIN_SHIFT_SEC) return null
        val proposed = jsRound(nowTime + shift)
        val delta = PaceMath.vdotFromRace(bench.distance.metres, proposed) - nowVdot
        // The shifted state has to stay valid next to the other source.
        if (runCatching { PaceStates.shiftVdot(ps, source, delta, ChangeAuthor.INSIGHTS, "", null) }.isFailure) return null
        val speedNow = if (source == PaceSource.SPEED) nowVdot else week.speedVdot ?: nowVdot
        val endNow = if (source == PaceSource.ENDURANCE) nowVdot else week.enduranceVdot ?: nowVdot
        val before = PaceStates.paces(speedNow, endNow)
        val after = PaceStates.paces(if (source == PaceSource.SPEED) speedNow + delta else speedNow, if (source == PaceSource.ENDURANCE) endNow + delta else endNow)
        val zones = if (source == PaceSource.SPEED) listOf(PaceZone.THRESHOLD, PaceZone.INTERVAL) else listOf(PaceZone.MARATHON, PaceZone.EASY)
        val examples = zones.map { z ->
            fun mid(r: PaceRange) = ((r.fast + r.slow) / 2.0).roundToInt()
            PaceExample(z, mid(before.getValue(z)), mid(after.getValue(z)))
        }
        val faster = shift < 0
        val dist = bench.distance.label
        val name = if (source == PaceSource.SPEED) tr(lang, "speed", "szybkość") else tr(lang, "endurance", "wytrzymałość")
        val text = tr(lang,
            "Your $name sessions run ${"%.1f".format(java.util.Locale.US, abs(dev * 100))}% ${if (faster) "faster" else "slower"} than prescribed. Proposal: base $dist time ${Durations.formatDuration(nowTime)} → ${Durations.formatDuration(proposed)} (${if (faster) "-" else "+"}${abs(shift).roundToInt()} s). Workout types and schedule stay as they are; only the paces of upcoming workouts change.",
            "Twoje treningi na $name wychodzą o ${"%.1f".format(java.util.Locale.US, abs(dev * 100)).replace('.', ',')}% ${if (faster) "szybciej" else "wolniej"} niż w planie. Propozycja: bazowy czas na $dist ${Durations.formatDuration(nowTime)} → ${Durations.formatDuration(proposed)} (${if (faster) "-" else "+"}${abs(shift).roundToInt()} s). Rodzaje treningów i terminy zostają, zmieniają się tylko tempa nadchodzących treningów.")
        val evidence = basis.map { b ->
            val d = "%.1f".format(java.util.Locale.US, abs(b.deviationPct)).let { if (lang == Lang.PL) it.replace('.', ',') else it }
            val dir = if (b.deviationPct < 0) tr(lang, "faster", "szybciej") else tr(lang, "slower", "wolniej")
            "${b.date} ${b.title}: $d% $dir, " + tr(lang, "heart rate ${b.hrPctMax!!.roundToInt()}% of the usual effort for the zone", "tętno ${b.hrPctMax.roundToInt()}% typowego wysiłku dla strefy")
        }
        return PaceOffer(source, bench.distance, nowTime, proposed, shift, delta, examples, text, evidence)
    }

    /** The state after an offer was accepted or declined: sessions before [today]'s workouts no longer count. */
    fun afterDecision(plan: Plan, state: InsightsState, offer: PaceOffer, outcome: String, by: ChangeAuthor, at: String, today: IsoDate, reason: String? = null): InsightsState {
        val doneToday = plan.workouts.any { it.date == today && it.completedActivityId != null }
        val reset = if (doneToday) Dates.addDays(today, 1) else today
        val rec = OfferRecord(at, offer.source, offer.distance, offer.currentTimeSec, offer.proposedTimeSec, outcome, by, reason)
        return state.copy(resetFrom = state.resetFrom + (offer.source to reset), records = state.records + rec)
    }

    /** The current offer for [source], or an error text when there is none. */
    fun offer(report: PaceInsightsReport, source: PaceSource): PaceOffer =
        report.sources.firstOrNull { it.source == source }?.offer
            ?: throw PaceStateException("There is no pace offer for the ${source.name.lowercase()} source right now (see get_pace_insights).")

    fun validReason(reason: String?): String = (reason ?: "other").also {
        if (it !in DECLINE_REASONS) throw PaceStateException("reason must be one of ${DECLINE_REASONS.joinToString()}.")
    }
}
