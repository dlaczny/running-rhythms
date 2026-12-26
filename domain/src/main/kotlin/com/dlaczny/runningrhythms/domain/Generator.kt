package com.dlaczny.runningrhythms.domain

import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// Builds a continuous, periodised training plan toward a calendar of races.
//
// The plan is a chain of blocks, one per main ("A") race. Each block:
//   recovery – easy running straight after the previous main race
//   base     – aerobic volume, one contact with hills a week, some steady running
//   build    – threshold, VO2max or race-pace work, volume rising (max +10 %/week, every 4th week lighter)
//   peak     – race-specific sessions at goal pace, longest long runs
//   taper    – volume drops, a little race pace stays, race at the end
// Tune-up ("B") races sit inside a block as a lighter week with the race as its hard session.
//
// Rules every normal week follows (PlanStandardsTest checks them):
//   - the week's workouts add up to its target distance;
//   - hard sessions are sized from the week's distance, not fixed, so most running stays easy;
//   - at most two hard sessions, and a long run with faster parts is one of them;
//   - the long run grows by at most 10 % and 1.5 km at a time.

class PlanInputException(message: String) : IllegalArgumentException(message)

/** Picks the text for [lang]: English (the default and fallback) or Polish. */
internal fun txt(lang: Lang, en: String, pl: String): String = if (lang == Lang.PL) pl else en

/** What the runner has already done, so a plan made mid-week builds on it. */
data class GenerateOptions(
    /**
     * First day the new plan may put a workout on. Its week keeps only the days from here on, and
     * gets only the volume that is left.
     */
    val resumeFrom: IsoDate? = null,
    /** Completed runs, with their local date. */
    val done: List<DoneRun> = emptyList(),
    /** Ids for new workouts; tests replace it to get stable output. */
    val newId: () -> String = { UUID.randomUUID().toString() },
    val now: () -> Instant = Instant::now,
    /** Language of every text in the plan (titles, descriptions, step notes, error messages). */
    val lang: Lang = Lang.EN,
    /** Put a time trial in some lighter build weeks. */
    val timeTrials: Boolean = true,
)

data class DoneRun(val date: IsoDate, val km: Double)

object Generator {
    /** The longest plan, first week to last race. */
    const val MAX_WEEKS = 104

    /**
     * Version of the training rules in this file. A plan made with older rules (or none recorded)
     * works as before, but the app offers to regenerate it. Raise it when the rules change noticeably.
     */
    const val RULES = 3

    /** Volume factors relative to peak, the last entry being race week. */
    private val TAPER_WEEKS = mapOf(
        RaceDistance.FIVE_K to listOf(0.6),
        RaceDistance.TEN_K to listOf(0.7, 0.55),
        RaceDistance.HALF to listOf(0.75, 0.5),
        RaceDistance.MARATHON to listOf(0.8, 0.65, 0.45),
    )

    private val PEAK_KM = mapOf(
        RaceDistance.FIVE_K to mapOf(Level.BEGINNER to 28.0, Level.INTERMEDIATE to 40.0, Level.ADVANCED to 55.0),
        RaceDistance.TEN_K to mapOf(Level.BEGINNER to 32.0, Level.INTERMEDIATE to 45.0, Level.ADVANCED to 65.0),
        RaceDistance.HALF to mapOf(Level.BEGINNER to 38.0, Level.INTERMEDIATE to 52.0, Level.ADVANCED to 72.0),
        RaceDistance.MARATHON to mapOf(Level.BEGINNER to 42.0, Level.INTERMEDIATE to 50.0, Level.ADVANCED to 80.0),
    )

    private val LONG_RUN_CAP_KM = mapOf(
        RaceDistance.FIVE_K to 12.0, RaceDistance.TEN_K to 16.0, RaceDistance.HALF to 21.0, RaceDistance.MARATHON to 32.0,
    )

    /**
     * Easy weeks after a main race before the next block loads again, as volume factors of the level
     * before the race. The first loading week after them runs at [RETURN_FACTOR], so volume comes
     * back over two to four weeks and the first hard session waits about two weeks (four after a marathon).
     */
    private val RECOVERY_WEEKS = mapOf(
        RaceDistance.FIVE_K to emptyList(),
        RaceDistance.TEN_K to listOf(0.7),
        RaceDistance.HALF to listOf(0.6, 0.8),
        RaceDistance.MARATHON to listOf(0.3, 0.5, 0.7),
    )
    private const val RETURN_FACTOR = 0.9

    /** How much of the long run is left when training resumes after a main race. */
    private val LONG_RUN_KEPT = mapOf(
        RaceDistance.FIVE_K to 0.95, RaceDistance.TEN_K to 0.9, RaceDistance.HALF to 0.8, RaceDistance.MARATHON to 0.65,
    )

    /** The longest a training run may take, seconds: past about three hours it costs more than it gives. */
    private const val LONG_RUN_MAX_SEC = 3 * 3600.0

    /** Below this weekly distance a week has easy running and strides only. */
    private const val MIN_KM_FOR_QUALITY = 15.0

    /** Races in date order. */
    fun sortedRaces(p: Profile): List<Race> = p.races.sortedBy { it.date }

    fun raceTitle(r: Race, lang: Lang = Lang.EN): String = r.name?.trim()?.ifEmpty { null } ?: r.distance.label(lang)

    fun validateProfile(p: Profile, lang: Lang = Lang.EN) {
        fun fail(msg: String): Nothing = throw PlanInputException(msg)
        val days = p.runDays.toSet()
        if (days.size < 3 || days.size > 7) fail(txt(lang, "Choose 3 to 7 running days per week.", "Wybierz od 3 do 7 dni biegowych w tygodniu."))
        if (p.longRunDay !in days) fail(txt(lang, "The long run day must be one of the running days.", "Dzień długiego biegu musi być jednym z dni biegowych."))
        p.altRunDays?.let { altDays ->
            val alt = altDays.toSet()
            if (alt.size < 3 || alt.size > 7) fail(txt(lang, "Choose 3 to 7 running days in alternate weeks too.", "Wybierz od 3 do 7 dni biegowych także w tygodniach naprzemiennych."))
            if (p.longRunDay !in alt) fail(txt(lang, "The long run day must be a running day in alternate weeks too.", "Dzień długiego biegu musi być dniem biegowym także w tygodniach naprzemiennych."))
        }
        if (p.races.isEmpty()) fail(txt(lang, "Add at least one race.", "Dodaj co najmniej jeden start."))
        val races = sortedRaces(p)
        val weeks = mutableMapOf<IsoDate, Race>()
        for (r in races) {
            if (r.date < p.startDate) fail(txt(lang, "${raceTitle(r, lang)} is before the plan's start date.", "${raceTitle(r, lang)} jest przed datą początku planu."))
            weeks[Dates.mondayOf(r.date)]?.let { clash ->
                fail(txt(lang, "${raceTitle(clash, lang)} and ${raceTitle(r, lang)} fall in the same week; the plan allows one race per week.", "${raceTitle(clash, lang)} i ${raceTitle(r, lang)} wypadają w tym samym tygodniu; plan dopuszcza jeden start w tygodniu."))
            }
            weeks[Dates.mondayOf(r.date)] = r
        }
        if (races.map { it.id }.toSet().size != races.size) fail(txt(lang, "Two races have the same id.", "Dwa starty mają to samo id."))
        val span = Dates.daysBetween(Dates.mondayOf(p.startDate), Dates.mondayOf(races.last().date)) / 7 + 1
        if (span > MAX_WEEKS) fail(txt(lang, "A plan can be at most $MAX_WEEKS weeks long; remove later races or start later.", "Plan może mieć najwyżej $MAX_WEEKS tygodni; usuń odleglejsze starty albo zacznij później."))
        for (off in p.timeOff.orEmpty()) {
            if (off.from > off.to) fail(txt(lang, "Time off ends before it starts.", "Urlop kończy się przed swoim początkiem."))
            races.firstOrNull { it.date >= off.from && it.date <= off.to }?.let { inside ->
                fail(txt(lang, "${raceTitle(inside, lang)} falls during time off (${off.from} – ${off.to}).", "${raceTitle(inside, lang)} wypada w czasie urlopu (${off.from} – ${off.to})."))
            }
        }
        if (!(p.recentRace.distanceKm > 0) || !(p.recentRace.timeSec > 0)) fail(txt(lang, "Enter the distance and time of your latest race.", "Podaj dystans i czas ostatniego startu."))
        if (!(p.currentWeeklyKm >= 0) || !(p.longestRecentRunKm >= 0)) fail(txt(lang, "Weekly mileage and longest run can't be negative.", "Tygodniowy kilometraż i najdłuższy bieg nie mogą być ujemne."))
    }

    /** True for the first week back after a week or more off: the time to ease back in. */
    private fun isReturnDay(p: Profile, date: IsoDate): Boolean =
        p.timeOff.orEmpty().any { o -> Dates.daysBetween(o.from, o.to) >= 6 && date > o.to && date <= Dates.addDays(o.to, 7) }

    /** True when the date falls in one of the profile's time-off periods. */
    fun isTimeOff(p: Profile, date: IsoDate): Boolean = p.timeOff.orEmpty().any { date >= it.from && date <= it.to }

    // ---------- step helpers ----------

    private fun avgPace(p: Paces, zone: PaceZone?): Double {
        val r = p.getValue(zone ?: PaceZone.EASY)
        return (r.fast + r.slow) / 2.0
    }

    data class Measure(val metres: Double, val seconds: Double)

    /** Distance (m) and time (s) a list of steps covers. Rest steps are walking: time only. */
    fun measureSteps(steps: List<Step>, paces: Paces): Measure {
        var metres = 0.0
        var seconds = 0.0
        for (s in steps) {
            when (s) {
                is RepeatStep -> {
                    val inner = measureSteps(s.steps, paces)
                    metres += inner.metres * s.times
                    seconds += inner.seconds * s.times
                }
                is SimpleStep -> {
                    val pace = s.pace?.let { (it.fast + it.slow) / 2.0 } ?: avgPace(paces, s.zone)
                    if (s.kind == SimpleStepKind.REST) {
                        seconds += s.timeSec ?: 0.0
                    } else if (s.distanceM != null) {
                        metres += s.distanceM
                        seconds += s.distanceM / 1000 * pace
                    } else if (s.timeSec != null) {
                        seconds += s.timeSec
                        metres += s.timeSec / pace * 1000
                    }
                }
            }
        }
        return Measure(metres, seconds)
    }

    private class Stepper(private val paces: Paces) {
        private fun withPace(s: SimpleStep) = if (s.zone != null) s.copy(pace = paces.getValue(s.zone)) else s

        fun dist(kind: SimpleStepKind, metres: Double, zone: PaceZone, note: String? = null) =
            withPace(SimpleStep(kind, distanceM = roundTo(metres, 100.0), zone = zone, note = note))

        fun time(kind: SimpleStepKind, seconds: Double, zone: PaceZone, note: String? = null) =
            withPace(SimpleStep(kind, timeSec = jsRound(seconds), zone = zone, note = note))

        fun rest(seconds: Double, note: String? = null) = SimpleStep(SimpleStepKind.REST, timeSec = seconds, note = note)
    }

    // ---------- session templates ----------

    private data class SessionContext(
        val paces: Paces,
        val race: RaceDistance,
        val level: Level,
        /** 0 at the start of the phase, 1 at its end. */
        val progress: Double,
        /** Alternates templates between weeks. */
        val variant: Int,
        /** Weeks until the block's target race: 0 in race week. */
        val weeksToRace: Int,
        /** The week's distance; hard sessions are sized from it. */
        val weekKm: Double,
        /** Loading weeks left in the block, this one included: 1 in the last week before the taper. */
        val loadingLeft: Int,
        val lang: Lang = Lang.EN,
    ) {
        fun t(en: String, pl: String) = txt(lang, en, pl)

        val hillForm: String
            get() = t("Short, quick steps, tall posture, active arm drive.", "Krótkie, szybkie kroki, wyprostowana sylwetka, energiczna praca rąk.")
    }

    private data class Session(
        val type: WorkoutType,
        val title: String,
        val description: String,
        val steps: List<Step>,
        val raceId: String? = null,
    )

    private fun beginner(ctx: SessionContext) = ctx.level == Level.BEGINNER

    /** Warm-up and cool-down around the main part, shorter in low-volume weeks. */
    private fun warmCool(ctx: SessionContext, inner: List<Step>): List<Step> {
        val s = Stepper(ctx.paces)
        val low = ctx.weekKm < 30
        val wu = if (beginner(ctx) || low) 1500.0 else 2000.0
        val cd = if (low) 1000.0 else 1500.0
        return listOf(s.dist(SimpleStepKind.WARMUP, wu, PaceZone.EASY, ctx.t("Easy effort, conversational", "Spokojny wysiłek, można rozmawiać"))) + inner +
            s.dist(SimpleStepKind.COOLDOWN, cd, PaceZone.EASY, ctx.t("Easy jog to finish", "Wolny trucht na koniec"))
    }

    /** Whole repetitions of [size] km that fit in [workKm], within [range]. */
    private fun fit(workKm: Double, size: Double, range: IntRange): Int = floor(workKm / size + 0.05).toInt().coerceIn(range)

    /** Km covered in [seconds] at the middle of [zone]. */
    private fun kmIn(ctx: SessionContext, seconds: Double, zone: PaceZone) = seconds / avgPace(ctx.paces, zone)

    /** A distance as the text shows it: a decimal comma in Polish. */
    private fun num(ctx: SessionContext, x: Double) = fmt(x).let { if (ctx.lang == Lang.PL) it.replace('.', ',') else it }

    // ---------- hills ----------
    //
    // Hill work is run by effort: uphill steps keep a zone only for distance estimates and carry no
    // pace. Getting to the hill and back down it end on the lap button; their size is an estimate.

    private fun uphill(s: Stepper, seconds: Double, zone: PaceZone, note: String) =
        s.time(SimpleStepKind.RUN, seconds, zone, note).copy(pace = null)

    private fun jogDown(ctx: SessionContext, s: Stepper, estSeconds: Double) =
        s.time(SimpleStepKind.RECOVERY, estSeconds, PaceZone.EASY, ctx.t("Jog down, press lap at the bottom", "Trucht w dół, przycisk okrążenia na dole")).copy(pace = null, untilLap = true)

    private fun hillWarmCool(ctx: SessionContext, inner: List<Step>): List<Step> {
        val all = warmCool(ctx, inner)
        val warmup = (all.first() as SimpleStep).copy(untilLap = true, note = ctx.t("Easy to the hill, lap at the bottom", "Spokojnie pod podbieg, okrążenie na dole"))
        return listOf(warmup) + all.drop(1)
    }

    /** Three hill formats in rotation: alternating, drop set and endurance reps, all about 90 s uphill per rep. */
    private fun hills(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        // About 6 × 60 s uphill in a 28 km week, growing with volume and through the phase.
        val sets = workKm * 130 * (0.75 + 0.25 * ctx.progress) / 90
        return when (ctx.loadingLeft / 2 % 3) {
            0 -> {
                val n = fit(sets, 1.0, 3..8)
                Session(
                    WorkoutType.HILLS,
                    ctx.t("Alternating hill reps $n×(60 s + 30 s)", "Podbiegi naprzemienne $n×(60 s + 30 s)"),
                    ctx.t("Each set: 60 s uphill hard (7–8/10), jog down, then 30 s uphill harder (8–9/10), jog down. Pick a steady 4–8 % grade, long enough for 60 s. ${ctx.hillForm}", "Każda seria: 60 s pod górę mocno (7–8/10), trucht w dół, potem 30 s pod górę mocniej (8–9/10), trucht w dół. Wybierz równy podbieg o nachyleniu 4–8 %, wystarczająco długi na 60 s. ${ctx.hillForm}"),
                    hillWarmCool(
                        ctx,
                        listOf(
                            RepeatStep(
                                n,
                                listOf(
                                    uphill(s, 60.0, PaceZone.THRESHOLD, ctx.t("Uphill, effort 7–8/10", "Pod górę, wysiłek 7–8/10")), jogDown(ctx, s, 60.0),
                                    uphill(s, 30.0, PaceZone.INTERVAL, ctx.t("Uphill, effort 8–9/10", "Pod górę, wysiłek 8–9/10")), jogDown(ctx, s, 105.0),
                                ),
                            ),
                        ),
                    ),
                )
            }
            1 -> {
                val n = fit(sets, 1.0, 4..10)
                Session(
                    WorkoutType.HILLS,
                    ctx.t("Descending hill reps $n×60 s + $n×30 s", "Podbiegi malejące $n×60 s + $n×30 s"),
                    ctx.t("First $n × 60 s uphill at 7–8/10, then $n × 30 s at 8–9/10, jogging down after each. Save your strength on the long reps so you can push the short ones on tired legs. ${ctx.hillForm}", "Najpierw $n × 60 s pod górę na 7–8/10, potem $n × 30 s na 8–9/10, po każdym trucht w dół. Oszczędzaj siły na długich odcinkach, żeby docisnąć krótkie na zmęczonych nogach. ${ctx.hillForm}"),
                    hillWarmCool(
                        ctx,
                        listOf(
                            RepeatStep(n, listOf(uphill(s, 60.0, PaceZone.THRESHOLD, ctx.t("Uphill, effort 7–8/10", "Pod górę, wysiłek 7–8/10")), jogDown(ctx, s, 75.0))),
                            RepeatStep(n, listOf(uphill(s, 30.0, PaceZone.INTERVAL, ctx.t("Uphill, effort 8–9/10", "Pod górę, wysiłek 8–9/10")), jogDown(ctx, s, 50.0))),
                        ),
                    ),
                )
            }
            else -> {
                val n = fit(sets, 1.0, 4..12)
                Session(
                    WorkoutType.HILLS,
                    ctx.t("Endurance hill reps $n×90 s", "Podbiegi wytrzymałościowe $n×90 s"),
                    ctx.t("90 s uphill at a controlled effort (6–7/10), jogging down after each. Don't start too fast: aim to finish every rep at the same spot or a little higher. ${ctx.hillForm}", "90 s pod górę w kontrolowanym tempie (6–7/10), po każdym trucht w dół. Nie zaczynaj zbyt szybko: staraj się kończyć każdy odcinek w tym samym miejscu albo trochę wyżej. ${ctx.hillForm}"),
                    hillWarmCool(ctx, listOf(RepeatStep(n, listOf(uphill(s, 90.0, PaceZone.MARATHON, ctx.t("Uphill, effort 6–7/10", "Pod górę, wysiłek 6–7/10")), jogDown(ctx, s, 90.0))))),
                )
            }
        }
    }

    // ---------- running sessions ----------
    //
    // Paces are ranges around the runner's zones. Steady and over/under paces are derived from the
    // half marathon zone. Every session takes the km of hard running it may hold ([workKm]) and picks
    // the number and length of its reps to fit. Beginners get an RPE cue.

    /** HM pace shifted by seconds per km: positive is slower. */
    private fun fromHalf(ctx: SessionContext, fastOffset: Double, slowOffset: Double): PaceRange {
        val h = ctx.paces.getValue(PaceZone.HALF)
        val hm = (h.fast + h.slow) / 2.0
        return PaceRange(jsRound(hm + fastOffset).toInt(), jsRound(hm + slowOffset).toInt())
    }

    /** Intervals: reps at or just below threshold with a walk or standing rest. */
    private fun thresholdIntervals(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val metres = when {
            ctx.variant % 2 == 1 && workKm >= 4.8 -> 1600.0
            workKm >= 3.0 -> 1000.0
            else -> 800.0
        }
        val n = fit(workKm, metres / 1000, 3..8)
        val label = if (metres >= 1000) "${fmt(metres / 1000)}km" else "${fmt(metres)}m"
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("$n×$label threshold intervals", "$n×$label interwały progowe"),
            ctx.t("Reps at or just below lactate threshold: hard but controlled, you can speak only in short sentences. Walk or stand between reps.", "Odcinki w okolicy progu mleczanowego lub tuż pod nim: mocno, ale pod kontrolą, możesz mówić najwyżej krótkimi zdaniami. Między odcinkami marsz lub postój."),
            warmCool(
                ctx,
                listOf(
                    RepeatStep(
                        n,
                        listOf(
                            s.dist(SimpleStepKind.RUN, metres, PaceZone.THRESHOLD, if (beginner(ctx)) "RPE 7–8/10" else ctx.t("Threshold pace", "Tempo progowe")),
                            s.rest(if (metres > 1000) 90.0 else 60.0, ctx.t("Walk or stand", "Marsz lub postój")),
                        ),
                    ),
                ),
            ),
        )
    }

    /** VO2max intervals: 3-minute reps (2-minute ones in small weeks) with a jog almost as long. The key session for 5K and 10K, a now-and-then one for longer races. */
    private fun vo2Intervals(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val min = if (workKm >= 3 * kmIn(ctx, 180.0, PaceZone.INTERVAL)) 3 else 2
        val n = fit(workKm, kmIn(ctx, min * 60.0, PaceZone.INTERVAL), 3..6)
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("$n×$min min VO2max intervals", "$n×$min min interwały VO2max"),
            ctx.t("Hard, even reps at an effort you could hold for about 10–12 minutes. The last rep should look like the first; jog easily between them.", "Mocne, równe odcinki na wysiłku, który utrzymasz przez ok. 10–12 minut. Ostatni ma wyglądać jak pierwszy; pomiędzy nimi wolny trucht."),
            warmCool(
                ctx,
                listOf(
                    RepeatStep(
                        n,
                        listOf(
                            s.time(SimpleStepKind.RUN, min * 60.0, PaceZone.INTERVAL, if (beginner(ctx)) "RPE 8–9/10" else ctx.t("Hard and even", "Mocno i równo")),
                            s.time(SimpleStepKind.RECOVERY, min * 60.0 - 30, PaceZone.EASY, ctx.t("Jog", "Trucht")),
                        ),
                    ),
                ),
            ),
        )
    }

    /** Fartlek on the flat: one minute quicker, one minute easy. A gentle way into speed in the base phase. */
    private fun fartlek(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val n = fit(workKm, kmIn(ctx, 60.0, PaceZone.TEN_K), 6..10)
        return Session(
            WorkoutType.FARTLEK,
            "Fartlek $n×1 min",
            ctx.t("On the flat: one minute quicker, one minute easy, $n times. Quick but relaxed, about 7–8/10; this is play with speed, not a test.", "Po płaskim: minuta szybciej, minuta spokojnie, $n razy. Szybko, ale swobodnie, ok. 7–8/10; to zabawa szybkością, nie sprawdzian."),
            warmCool(
                ctx,
                listOf(
                    RepeatStep(
                        n,
                        listOf(
                            s.time(SimpleStepKind.RUN, 60.0, PaceZone.TEN_K, if (beginner(ctx)) "RPE 7/10" else ctx.t("Quicker, relaxed", "Szybciej, swobodnie")),
                            s.time(SimpleStepKind.RECOVERY, 60.0, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
                        ),
                    ),
                ),
            ),
        )
    }

    /** The short-rep variant, above threshold, mostly in 5K plans. */
    private fun shortIntervals(ctx: SessionContext, workKm: Double, title: String? = null): Session {
        val s = Stepper(ctx.paces)
        val metres = if (ctx.variant % 2 == 0) 200.0 else 400.0
        val n = fit(workKm, metres / 1000, 5..12)
        return Session(
            WorkoutType.INTERVALS,
            title ?: ctx.t("$n×${fmt(metres)} m intervals", "$n×${fmt(metres)} m interwały"),
            ctx.t("Short, fast reps above threshold that sharpen your speed. Smooth and quick, not a sprint; walk or stand between reps.", "Krótkie, szybkie odcinki powyżej progu, które wyostrzają szybkość. Płynnie i szybko, bez sprintu; między odcinkami marsz lub postój."),
            warmCool(
                ctx,
                listOf(
                    RepeatStep(
                        n,
                        listOf(
                            s.dist(SimpleStepKind.RUN, metres, if (metres == 200.0) PaceZone.REP else PaceZone.INTERVAL, ctx.t("Fast and relaxed", "Szybko i swobodnie")),
                            s.rest(if (metres == 200.0) 60.0 else 90.0, ctx.t("Walk or stand", "Marsz lub postój")),
                        ),
                    ),
                ),
            ),
        )
    }

    /** Tempo: sustained running below threshold, one block or longer reps with a jog. */
    private fun tempo(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val minutes = 5 * fit(workKm * avgPace(ctx.paces, PaceZone.THRESHOLD) / 60, 5.0, 2..6)
        if (ctx.variant % 2 == 0 || minutes < 20) {
            return Session(
                WorkoutType.TEMPO,
                "Tempo $minutes min",
                ctx.t("One continuous stretch just below threshold: comfortably hard, you can say only a few words.", "Jeden ciągły odcinek tuż poniżej progu: wygodnie mocno, możesz powiedzieć najwyżej kilka słów."),
                warmCool(ctx, listOf(s.time(SimpleStepKind.RUN, minutes * 60.0, PaceZone.THRESHOLD, if (beginner(ctx)) "RPE 6–7/10" else ctx.t("Comfortably hard", "Wygodnie mocno")))),
            )
        }
        val half = jsRound(minutes / 2.0).toInt()
        return Session(
            WorkoutType.TEMPO,
            "Tempo 2×$half min",
            ctx.t("Tempo split into two longer blocks with a short jog between.", "Tempo podzielone na dwa dłuższe odcinki z krótkim truchtem pomiędzy."),
            warmCool(
                ctx,
                listOf(
                    RepeatStep(
                        2,
                        listOf(
                            s.time(SimpleStepKind.RUN, half * 60.0, PaceZone.THRESHOLD, ctx.t("Comfortably hard", "Wygodnie mocno")),
                            s.time(SimpleStepKind.RECOVERY, 120.0, PaceZone.EASY, ctx.t("Jog", "Trucht")),
                        ),
                    ),
                ),
            ),
        )
    }

    /** Steady state, between LT1 and LT2: up to 10 km without a break. */
    private fun steadyState(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val km = (floor(workKm * 2 + 0.05) / 2).coerceIn(2.0, 10.0)
        return Session(
            WorkoutType.TEMPO,
            ctx.t("${fmt(km)} km steady run", "${fmt(km)} km tempo równe (steady)"),
            ctx.t("Continuous, even effort between easy and threshold: you can say a few words but wouldn't feel like chatting (RPE 6–7/10, about 75–85 % of max heart rate). Builds a big aerobic base at little recovery cost.", "Ciągły, równy wysiłek między spokojnym a progowym: powiesz kilka słów, ale nie chciałoby ci się rozmawiać (RPE 6–7/10, ok. 75–85 % tętna maksymalnego). Buduje dużą bazę tlenową przy niewielkim koszcie regeneracji."),
            warmCool(ctx, listOf(s.dist(SimpleStepKind.RUN, km * 1000, PaceZone.MARATHON, ctx.t("Steady, RPE 6–7/10", "Równo, RPE 6–7/10")).copy(pace = fromHalf(ctx, 15.0, 20.0)))),
        )
    }

    /**
     * Reps at goal race pace, the most specific session of a block. They grow from a few short
     * reps to about the size that fits the week.
     */
    private fun racePaceReps(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val options = when (ctx.race) {
            RaceDistance.FIVE_K -> listOf(3 to 0.8, 3 to 1.0, 4 to 1.0, 5 to 1.0)
            RaceDistance.TEN_K -> listOf(3 to 1.0, 4 to 1.0, 3 to 1.5, 3 to 2.0, 4 to 2.0)
            else -> listOf(3 to 1.0, 3 to 1.5, 3 to 2.0, 2 to 4.0, 3 to 3.0, 3 to 3.2, 4 to 3.2)
        }
        val grown = workKm * (0.7 + 0.3 * ctx.progress)
        val (n, km) = options.lastOrNull { (n, km) -> n * km <= grown + 0.2 } ?: options.first()
        val rest = if (km >= 3) 180.0 else 120.0
        val distance = ctx.race.label(ctx.lang)
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("$n×${num(ctx, km)} km at race pace ($distance)", "$n×${num(ctx, km)} km w tempie startowym ($distance)"),
            ctx.t("Goal race pace with a full rest between reps. Aim for even splits, not a fast finish, and learn how the pace feels. A good day to try your race shoes and fuelling.", "Docelowe tempo startowe z pełną przerwą między odcinkami. Pilnuj równych podziałów, a nie szybkiego finiszu, i zapamiętaj, jak to tempo się czuje. Dobry dzień na próbę butów startowych i odżywiania."),
            warmCool(ctx, listOf(RepeatStep(n, listOf(s.dist(SimpleStepKind.RUN, km * 1000, ctx.race.zone, ctx.t("Goal race pace, even", "Docelowe tempo startowe, równo")), s.rest(rest, ctx.t("Walk or easy jog", "Marsz lub wolny trucht")))))),
        )
    }

    /** Marathon pace on a weekday: one continuous stretch, or two with an easy km between, growing toward 14 km. */
    private fun marathonPace(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val km = fit(workKm * (0.7 + 0.3 * ctx.progress), 1.0, 3..14)
        val split = km >= 8 && ctx.loadingLeft % 8 >= 4
        val note = if (beginner(ctx)) "RPE 5–6/10" else ctx.t("Marathon pace, relaxed", "Tempo maratonu, swobodnie")
        val main = if (split) listOf(
            s.dist(SimpleStepKind.RUN, km / 2 * 1000.0, PaceZone.MARATHON, note),
            s.dist(SimpleStepKind.RECOVERY, 1000.0, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
            s.dist(SimpleStepKind.RUN, km / 2 * 1000.0, PaceZone.MARATHON, note),
        ) else listOf(s.dist(SimpleStepKind.RUN, km * 1000.0, PaceZone.MARATHON, note))
        val size = if (split) "2×${km / 2}" else "$km"
        return Session(
            WorkoutType.TEMPO,
            ctx.t("$size km at marathon pace", "$size km w tempie maratonu"),
            ctx.t("Goal marathon pace until it feels ordinary. It should be comfortable at this length; if it is hard work, slow down a little. Practise drinking and gels.", "Docelowe tempo maratonu, aż stanie się zwyczajne. Na tym dystansie ma być wygodne; jeśli to ciężka praca, trochę zwolnij. Przećwicz picie i żele."),
            warmCool(ctx, main),
        )
    }

    /** Over-unders: continuous km alternating just slower and just faster than HM pace. */
    private fun overUnders(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val km = 2 * fit(workKm, 2.0, 2..7)
        val under = s.dist(SimpleStepKind.RUN, 1000.0, PaceZone.HALF, if (beginner(ctx)) ctx.t("Slower, RPE 5–6/10", "Wolniej, RPE 5–6/10") else ctx.t("Slower: focused, working recovery", "Wolniej: skupiony, wymagający odpoczynek"))
            .copy(pace = fromHalf(ctx, 15.0, 25.0))
        val over = s.dist(SimpleStepKind.RUN, 1000.0, PaceZone.HALF, if (beginner(ctx)) ctx.t("Faster, RPE 7.5/10", "Szybciej, RPE 7,5/10") else ctx.t("Faster: a touch quicker than race pace", "Szybciej: odrobinę szybciej niż tempo startowe"))
            .copy(pace = fromHalf(ctx, -12.0, -8.0))
        return Session(
            WorkoutType.TEMPO,
            ctx.t("$km km alternating slower and faster", "$km km na przemian wolniej i szybciej"),
            ctx.t("No breaks: each kilometre alternates slightly slower and slightly faster than half marathon pace, like surges in a race. The slower kilometres are focused running, not a jog.", "Bez przerw: każdy kilometr na przemian trochę wolniej i trochę szybciej niż tempo półmaratonu, jak zrywy na zawodach. Wolniejsze kilometry to skupiony bieg, nie trucht."),
            warmCool(ctx, listOf(RepeatStep(km / 2, listOf(under, over)))),
        )
    }

    /** Two long reps at goal pace, 3 weeks out: tells you whether the goal is realistic. */
    private fun raceReadyTest(ctx: SessionContext, workKm: Double): Session {
        val s = Stepper(ctx.paces)
        val km = if (beginner(ctx)) 3 else jsRound(workKm / 2).toInt().coerceIn(3, 5)
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("Race-readiness test 2×${km} km at half marathon pace", "Test formy startowej 2×${km} km w tempie półmaratonu"),
            ctx.t("The hardest and most telling session. If you land within about 5 s/km of goal pace, hold it on race day; if you're clearly short (and heat or illness isn't to blame), adjust your race pace.", "Najcięższy i najbardziej miarodajny trening. Jeśli mieścisz się w ok. 5 s/km od tempa docelowego, trzymaj je na starcie; jeśli wyraźnie brakuje (a nie winny jest upał lub choroba), skoryguj tempo startowe."),
            warmCool(ctx, listOf(RepeatStep(2, listOf(s.dist(SimpleStepKind.RUN, km * 1000.0, PaceZone.HALF, ctx.t("Goal half marathon pace", "Docelowe tempo półmaratonu")), s.rest(240.0, ctx.t("Walk or easy jog, 4–5 min", "Marsz lub wolny trucht, 4–5 min")))))),
        )
    }

    /**
     * Time trial: a hard, even effort over 5 km (3 km for beginners and small weeks), run in a lighter week. The
     * result shows current fitness; if it differs clearly from the plan's paces, update the recent
     * race (or the pace state) and regenerate.
     */
    private fun timeTrial(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val km = if (beginner(ctx) || ctx.weekKm < 22) 3 else 5
        return Session(
            WorkoutType.TIME_TRIAL,
            ctx.t("${km} km time trial", "Test czasowy ${km} km"),
            ctx.t(
                "A hard, even effort over $km km on flat ground, rested and fuelled. Start a touch conservative, hold steady splits and give what is left over the last kilometre. Your time tells you where your fitness is now.",
                "Mocny, równy wysiłek na $km km po płaskim, na wypoczętych nogach. Zacznij odrobinę zachowawczo, trzymaj równe kilometry, a na ostatnim daj wszystko, co zostało. Wynik pokaże, w jakiej formie jesteś teraz.",
            ),
            warmCool(ctx, listOf(s.dist(SimpleStepKind.RUN, km * 1000.0, PaceZone.FIVE_K, ctx.t("All-out but even, finish empty", "Maksymalnie, ale równo; na mecie bez zapasu")))),
        )
    }

    /** Early in race week: short and quick before a 5K or 10K, a few minutes of race pace before a longer race. */
    private fun sharpener(ctx: SessionContext): Session {
        if (ctx.race == RaceDistance.FIVE_K || ctx.race == RaceDistance.TEN_K) {
            return shortIntervals(ctx.copy(variant = 1), 2.0, ctx.t("Pre-race sharpener 5×400 m", "Wyostrzenie przed startem 5×400 m"))
        }
        val s = Stepper(ctx.paces)
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("Pre-race sharpener 3×1 km", "Wyostrzenie przed startem 3×1 km"),
            ctx.t("Three easy-feeling kilometres at goal race pace, just to remind your legs of it. Stop while you still want more.", "Trzy lekkie kilometry w docelowym tempie startowym, tylko żeby przypomnieć je nogom. Skończ, gdy chce się jeszcze."),
            warmCool(ctx, listOf(RepeatStep(3, listOf(s.dist(SimpleStepKind.RUN, 1000.0, ctx.race.zone, ctx.t("Goal race pace, relaxed", "Docelowe tempo startowe, swobodnie")), s.time(SimpleStepKind.RECOVERY, 120.0, PaceZone.EASY, ctx.t("Jog", "Trucht")))))),
        )
    }

    // ---------- choosing the week's hard sessions ----------

    /** A hard session the week would like: how much of the week it may take, and the least that is worth running. */
    private class KeySession(val share: Double, val minKm: Double, val build: (Double) -> Session)

    /** The most of a week that may be faster than easy, all sessions together. */
    private fun hardShare(phase: Phase, race: RaceDistance, level: Level): Double {
        val share = when (phase) {
            Phase.RECOVERY -> 0.0
            Phase.BASE -> 0.20
            Phase.BUILD -> 0.25
            Phase.PEAK -> if (race == RaceDistance.HALF || race == RaceDistance.MARATHON) 0.30 else 0.25
            Phase.TAPER -> 0.20
        }
        return if (level == Level.BEGINNER) share * 0.8 else share
    }

    /** Km faster than easy in a list of steps. */
    private fun hardKm(steps: List<Step>, paces: Paces): Double = steps.sumOf { st ->
        when (st) {
            is RepeatStep -> hardKm(st.steps, paces) * st.times
            is SimpleStep -> if (st.kind == SimpleStepKind.RUN && st.zone != null && st.zone != PaceZone.EASY) measureSteps(listOf(st), paces).metres / 1000 else 0.0
        }
    }

    /**
     * True when the long run of a loading week has faster parts. That is every second week of build
     * and peak for the half and marathon (never a lighter week, which falls on multiples of four),
     * and every fourth for shorter races, whose speed work belongs on weekdays.
     */
    private fun structuredLong(phase: Phase, ctx: SessionContext, deload: Boolean): Boolean {
        if (deload || (phase != Phase.BUILD && phase != Phase.PEAK)) return false
        if (ctx.race == RaceDistance.HALF && ctx.weeksToRace == 3) return false // the race-readiness test is hard enough
        val longRace = ctx.race == RaceDistance.HALF || ctx.race == RaceDistance.MARATHON
        // A beginner's single hard session of the week is better spent on speed before a 5K or 10K.
        return if (longRace) ctx.loadingLeft % 2 == 1 else ctx.level != Level.BEGINNER && ctx.loadingLeft % 4 == 1
    }

    /** The week's hard sessions besides the long run, most important first. */
    private fun keySessions(phase: Phase, ctx: SessionContext, deload: Boolean, structuredLong: Boolean): List<KeySession> {
        val left = ctx.loadingLeft
        val threshold = { share: Double -> KeySession(share, 2.0) { if (left / 2 % 2 == 0) tempo(ctx, it) else thresholdIntervals(ctx, it) } }
        val steady = { share: Double -> KeySession(share, 2.5) { steadyState(ctx, it) } }
        val vo2 = KeySession(0.09, 1.2) { vo2Intervals(ctx, it) }
        if (deload) return if (phase == Phase.BASE) listOf(steady(0.12)) else listOf(threshold(0.12))
        return when (phase) {
            Phase.RECOVERY -> emptyList()
            // Hills every other week, with fartlek on the flat between; those weeks get hill sprints
            // after an easy run instead, so there is one contact with hills a week.
            Phase.BASE -> listOf(
                if (hillWeek(ctx)) KeySession(0.10, 1.5) { hills(ctx, it) } else KeySession(0.10, 1.0) { fartlek(ctx, it) },
                steady(0.12),
            )
            Phase.BUILD, Phase.PEAK -> when (ctx.race) {
                RaceDistance.FIVE_K -> when {
                    phase == Phase.PEAK -> listOf(KeySession(0.12, 2.0) { racePaceReps(ctx, it) }, threshold(0.12))
                    left % 2 == 0 -> listOf(vo2, threshold(0.14))
                    else -> listOf(KeySession(0.06, 1.0) { shortIntervals(ctx, it) }, threshold(0.14))
                }
                RaceDistance.TEN_K -> when {
                    phase == Phase.PEAK -> listOf(KeySession(0.15, 2.5) { racePaceReps(ctx, it) }, vo2)
                    left % 2 == 0 -> listOf(threshold(0.15), steady(0.10))
                    else -> listOf(vo2, threshold(0.12))
                }
                RaceDistance.HALF -> when {
                    ctx.weeksToRace == 3 -> listOf(KeySession(0.24, 6.0) { raceReadyTest(ctx, it) })
                    // The threshold run only steps in where the intervals don't fit.
                    vo2Week(phase, ctx) -> listOf(vo2, if (structuredLong) threshold(0.14) else steady(0.08))
                    left % 4 == 1 -> listOf(threshold(0.14))
                    structuredLong -> listOf(KeySession(0.16, 3.0) { racePaceReps(ctx, it) })
                    else -> listOf(KeySession(0.17, 4.0) { overUnders(ctx, it) }, steady(0.08))
                }
                RaceDistance.MARATHON -> when {
                    vo2Week(phase, ctx) -> listOf(vo2, threshold(0.13))
                    structuredLong -> listOf(threshold(0.13))
                    else -> listOf(KeySession(if (phase == Phase.PEAK) 0.24 else 0.18, 3.0) { marathonPace(ctx, it) }, threshold(0.08))
                }
            }
            // One short session a week keeps the feel of race pace while volume drops.
            Phase.TAPER -> listOf(KeySession(0.14, 2.0) { if (ctx.race == RaceDistance.MARATHON) marathonPace(ctx, it) else racePaceReps(ctx, it) })
        }
    }

    /**
     * Build weeks of a half or marathon plan with VO2max intervals: about every third week before a
     * half and every fourth before a marathon, where threshold and race pace matter more. Lighter
     * weeks fall on multiples of four, so none of these are lost to them.
     */
    private fun vo2Week(phase: Phase, ctx: SessionContext) = phase == Phase.BUILD && when (ctx.race) {
        RaceDistance.HALF -> ctx.loadingLeft % 12 in setOf(3, 6, 9, 11)
        RaceDistance.MARATHON -> ctx.loadingLeft % 4 == 1
        else -> false
    }

    /** Base weeks whose hill contact is a full hill session; the others have hill sprints. */
    private fun hillWeek(ctx: SessionContext) = ctx.loadingLeft % 2 == 1

    /**
     * Long runs: mostly easy, with faster parts in some weeks of build and peak (see [structuredLong]).
     * The faster km are sized from the week, and the steps always add up to the distance in the title.
     */
    private fun longRun(km: Double, phase: Phase, ctx: SessionContext, structured: Boolean): Session {
        val s = Stepper(ctx.paces)
        val metres = roundTo(km * 1000, 500.0)
        val label = "${fmt(roundTo(km, 0.5))}km"
        // Runs over 90 minutes are the place to practise eating and drinking.
        val fuel = if (metres / 1000 * avgPace(ctx.paces, PaceZone.EASY) > 90 * 60) {
            ctx.t(" Practise fuelling: 30–40 g of carbohydrates an hour to start with.", " Przećwicz odżywianie: na początek 30–40 g węglowodanów na godzinę.")
        } else ""
        fun session(type: WorkoutType, en: String, pl: String, textEn: String, textPl: String, steps: List<Step>) =
            Session(type, ctx.t("$label $en", "$label $pl"), ctx.t(textEn, textPl) + fuel, steps)
        fun easy(m: Double) = s.dist(SimpleStepKind.RUN, m, PaceZone.EASY, if (beginner(ctx)) "RPE 3–4/10" else ctx.t("Easy", "Spokojnie"))

        /** [n] fast parts of [fastM] with easy running around them; the first easy part takes the rounding. */
        fun alternating(n: Int, fastM: Double, fast: SimpleStep): List<Step> {
            val between = floor((metres - n * fastM) / (n + 1) / 100) * 100
            return listOf(easy(metres - n * (fastM + between)), RepeatStep(n, listOf(fast, easy(between))))
        }

        if (!structured) {
            return session(
                WorkoutType.LONG, "long run", "długi bieg",
                "Easy, so you can talk. Time on your feet matters, not pace.", "Spokojnie, tak by można rozmawiać. Liczy się czas na nogach, nie tempo.",
                listOf(s.dist(SimpleStepKind.RUN, metres, PaceZone.EASY, if (beginner(ctx)) "RPE 3–4/10" else ctx.t("Easy, conversational", "Spokojnie, można rozmawiać"))),
            )
        }
        val marathon = ctx.race == RaceDistance.MARATHON
        val scale = if (beginner(ctx)) 0.8 else 1.0

        fun racePace(): Session {
            val total = min(ctx.weekKm * scale * (if (marathon) 0.15 + 0.05 * ctx.progress else 0.13), km * 0.45)
            val sets = if (total >= 9) 3 else 2
            val fastM = max(1000.0, floor(total / sets * 2 + 0.05) * 500)
            val race = ctx.race.label(ctx.lang)
            return session(
                WorkoutType.LONG, "long run with race-pace segments", "długi bieg z tempem startowym",
                "Segments at goal pace ($race) separated by easy running, finishing easy.", "Odcinki w docelowym tempie ($race) przedzielone spokojnym biegiem, na końcu spokojnie.",
                alternating(sets, fastM, s.dist(SimpleStepKind.RUN, fastM, ctx.race.zone, ctx.t("Goal race pace", "Docelowe tempo startowe"))),
            )
        }

        fun fastFinish(): Session {
            val finishM = max(1000.0, floor(min(if (marathon) 4.0 else 3.0, ctx.weekKm * scale * 0.1)) * 1000)
            return session(
                WorkoutType.LONG, "long run with a fast finish", "długi bieg z szybkim finiszem",
                "Easy for most of the run, then the last ${fmt(finishM / 1000)} km at half marathon effort on tired legs. Keep the start relaxed.",
                "Przez większość biegu spokojnie, potem ostatnie ${fmt(finishM / 1000)} km w wysiłku półmaratonu na zmęczonych nogach. Start trzymaj swobodnie.",
                listOf(easy(metres - finishM), s.dist(SimpleStepKind.RUN, finishM, PaceZone.HALF, ctx.t("Fast finish, controlled", "Szybki finisz, pod kontrolą"))),
            )
        }

        fun surges(): Session {
            val surgeM = kmIn(ctx, 60.0, PaceZone.HALF) * 1000
            val lead = 2000.0
            val n = floor((metres - lead) / 1500).toInt().coerceIn(3, 10)
            val between = floor((metres - lead - n * surgeM) / n / 100) * 100
            return session(
                WorkoutType.LONG, "long run with surges", "długi bieg z przyspieszeniami",
                "Easy running with $n one-minute surges at half marathon effort spread over the run. The surges teach your legs to change gear; between them go back to fully easy.",
                "Spokojny bieg z $n minutowymi przyspieszeniami w wysiłku półmaratonu, rozłożonymi na cały bieg. Przyspieszenia uczą nóg zmiany biegu; pomiędzy nimi wracaj do w pełni spokojnego tempa.",
                listOf(
                    easy(metres - n * (surgeM + between)),
                    RepeatStep(n, listOf(s.time(SimpleStepKind.RUN, 60.0, PaceZone.HALF, ctx.t("Surge, steady", "Przyspieszenie, równo")), easy(between))),
                ),
            )
        }

        fun progression(): Session {
            val steadyM = roundTo(min(ctx.weekKm * scale * 0.08, km * 0.25) * 1000, 100.0)
            val finishM = roundTo(min(ctx.weekKm * scale * 0.05, km * 0.15) * 1000, 100.0)
            val half = ctx.race == RaceDistance.HALF
            val finishPace = if (half) fromHalf(ctx, 0.0, 10.0) else ctx.paces.getValue(if (marathon) PaceZone.MARATHON else PaceZone.HALF)
            return session(
                WorkoutType.PROGRESSION, "progression run", "bieg progresywny",
                "Easy for the first two thirds, then steady, then close to race effort at the end. No sudden jumps in pace and don't turn the end into a time trial: an easy start is what makes the finish possible.",
                "Pierwsze dwie trzecie spokojnie, potem równo, a na końcu blisko wysiłku startowego. Bez nagłych skoków tempa i bez zamieniania końca w czasówkę: to spokojny początek umożliwia finisz.",
                listOf(
                    easy(metres - steadyM - finishM),
                    s.dist(SimpleStepKind.RUN, steadyM, PaceZone.MARATHON, if (beginner(ctx)) "RPE 5–6/10" else ctx.t("Steady", "Równo")).copy(pace = fromHalf(ctx, 15.0, 30.0)),
                    s.dist(SimpleStepKind.RUN, finishM, if (marathon) PaceZone.MARATHON else PaceZone.HALF, if (beginner(ctx)) ctx.t("RPE 7–8/10, never all-out", "RPE 7–8/10, nigdy na maksa") else ctx.t("Close to race effort", "Blisko wysiłku startowego")).copy(pace = finishPace),
                ),
            )
        }

        fun steadyBlocks(): Session {
            val blocks = fit(ctx.weekKm * scale * 0.12, 1.5, 2..4)
            return session(
                WorkoutType.LONG, "long run with steady segments", "długi bieg z równymi odcinkami",
                "Alternating easy running and steady segments (zone 3), finishing easy.", "Na przemian spokojny bieg i równe odcinki (strefa 3), na końcu spokojnie.",
                alternating(blocks, 1500.0, s.dist(SimpleStepKind.RUN, 1500.0, PaceZone.MARATHON, ctx.t("Steady", "Równo")).copy(pace = fromHalf(ctx, 15.0, 20.0))),
            )
        }

        return when (ctx.race) {
            RaceDistance.MARATHON -> when {
                phase == Phase.PEAK -> racePace()
                ctx.loadingLeft % 8 == 5 -> surges()
                ctx.loadingLeft % 8 == 1 -> fastFinish()
                else -> racePace()
            }
            RaceDistance.HALF -> when (ctx.loadingLeft % 8) {
                1 -> racePace()
                3 -> fastFinish()
                5 -> progression()
                else -> surges()
            }
            else -> if (ctx.loadingLeft % 8 == 1) progression() else steadyBlocks()
        }
    }

    /** Short fast efforts after an easy run: flat strides, or hill sprints in the base phase. */
    private enum class Finisher { STRIDES, HILL_SPRINTS }

    private fun easyRun(km: Double, ctx: SessionContext, finisher: Finisher? = null): Session {
        val s = Stepper(ctx.paces)
        val steps = mutableListOf<Step>(s.dist(SimpleStepKind.RUN, roundTo(km * 1000, 500.0), PaceZone.EASY, ctx.t("Easy, conversational", "Spokojnie, można rozmawiać")))
        val title = ctx.t("${fmt(roundTo(km, 0.5))} km easy run", "${fmt(roundTo(km, 0.5))} km spokojny bieg")
        return when (finisher) {
            Finisher.STRIDES -> {
                steps += RepeatStep(4, listOf(s.time(SimpleStepKind.RUN, 20.0, PaceZone.REP, ctx.t("Stride: smooth and fast", "Przebieżka: płynnie i szybko")), s.rest(40.0, ctx.t("Walk back", "Marsz z powrotem"))))
                Session(WorkoutType.EASY, ctx.t("$title + strides", "$title + przebieżki"), ctx.t("Easy aerobic run, then four short, relaxed strides for good form.", "Spokojny bieg tlenowy, potem cztery krótkie, swobodne przebieżki dla dobrej techniki."), steps)
            }
            Finisher.HILL_SPRINTS -> {
                steps += RepeatStep(6, listOf(uphill(s, 10.0, PaceZone.REP, ctx.t("Hill sprint: fast but relaxed", "Sprint pod górę: szybko, bez spinania")), s.rest(90.0, ctx.t("Walk down", "Marsz w dół"))))
                Session(
                    WorkoutType.EASY,
                    ctx.t("$title + hill sprints", "$title + sprinty pod górę"),
                    ctx.t("Easy aerobic run, then six 10-second sprints up a steep hill with a full walk down. Builds power and technique with almost no fatigue. ${ctx.hillForm}", "Spokojny bieg tlenowy, potem sześć 10-sekundowych sprintów pod stromą górkę z pełnym marszem w dół. Buduje moc i technikę prawie bez zmęczenia. ${ctx.hillForm}"),
                    steps,
                )
            }
            null -> Session(WorkoutType.EASY, title, ctx.t("Easy aerobic run at a pace where you can chat freely. Most of your training should look like this.", "Spokojny bieg tlenowy w tempie, przy którym można swobodnie rozmawiać. Większość treningu powinna tak wyglądać."), steps)
        }
    }

    // ---------- blocks and weekly volume ----------
    //
    // A continuous plan is a chain of blocks. Each block ends with a target race: every "A" race,
    // plus the last race of the plan whatever its priority. A block after an earlier target opens with
    // recovery weeks, then builds again: base → build → peak → taper.

    private data class Block(val target: Race, val from: Int, val to: Int, val phases: List<Phase>)

    private fun blockPhases(weeks: Int, target: Race, recovery: Int, followsRace: Boolean): List<Phase> {
        val fullTaper = if (target.priority == RacePriority.A) TAPER_WEEKS.getValue(target.distance).size else 1
        val main = weeks - recovery
        // Race week is always taper; longer tapers only when the block has room to build first.
        val taper = max(1, min(fullTaper, main - 1))
        val rest = main - taper
        val peak = if (rest > 0) max(1, jsRound(rest * 0.2).toInt()) else 0
        // Fitness carries over from an earlier block, so later blocks need less base.
        val base = jsRound(rest * (if (followsRace) 0.25 else 0.4)).toInt()
        val build = rest - peak - base
        return List(recovery) { Phase.RECOVERY } + List(base) { Phase.BASE } + List(build) { Phase.BUILD } +
            List(peak) { Phase.PEAK } + List(taper) { Phase.TAPER }
    }

    private fun goalOf(r: Race) = r.goalTimeSec?.takeIf { it != 0.0 }?.let { RaceGoal(r.distance, it) }

    private fun buildBlocks(p: Profile, firstMonday: IsoDate): List<Block> {
        val races = sortedRaces(p)
        fun weekOf(d: IsoDate) = Dates.daysBetween(firstMonday, Dates.mondayOf(d)) / 7
        val targets = races.filterIndexed { i, r -> r.priority == RacePriority.A || i == races.size - 1 }
        val blocks = mutableListOf<Block>()
        targets.forEachIndexed { k, target ->
            val from = if (k == 0) 0 else blocks[k - 1].to + 1
            val to = weekOf(target.date)
            val prev = if (k == 0) null else targets[k - 1]
            // With races close together recovery takes at most half of the way to the next one.
            val recovery = if (prev != null) minOf(RECOVERY_WEEKS.getValue(prev.distance).size, max(1, (to - from) / 2), to - from) else 0
            blocks += Block(target, from, to, blockPhases(to - from + 1, target, recovery, prev != null))
        }
        return blocks
    }

    private const val DELOAD_FACTOR = 0.8

    private data class WeekVolume(val km: Double, val deload: Boolean)

    /**
     * Weeks before the race over which the ceiling climbs from the block's base volume to its peak.
     * Before that window the runner holds the base volume; the peak is reached one week before the last loading week and held there.
     */
    private val RAMP_WEEKS = mapOf(
        RaceDistance.FIVE_K to 8, RaceDistance.TEN_K to 10, RaceDistance.HALF to 12, RaceDistance.MARATHON to 18,
    )

    /** The base volume held before the final ramp, as a share of the block's peak. */
    private fun baseShare(d: RaceDistance) = if (d == RaceDistance.MARATHON) 0.75 else 0.65

    /** Share of a later marathon's peak that shorter races on the way there may reach. */
    private const val STEPPING_STONE_SHARE = 0.75

    /** Peak weekly km a block aims for. Races before a later marathon stop short of its peak. */
    private fun blockPeakKm(p: Profile, blocks: List<Block>, k: Int): Double {
        val own = PEAK_KM.getValue(blocks[k].target.distance).getValue(p.level)
        if (blocks.drop(k + 1).none { it.target.distance == RaceDistance.MARATHON }) return own
        return min(own, PEAK_KM.getValue(RaceDistance.MARATHON).getValue(p.level) * STEPPING_STONE_SHARE)
    }

    /**
     * Weekly km for every week of the plan, carrying fitness from one block into the next.
     *
     * `level` is the current loading volume. It rises at most 10 % a week, with a lighter week
     * every fourth, toward a ceiling that holds at the base volume and climbs to the block's peak
     * over the last weeks (18 for a marathon). It is never reset: tapers, recovery weeks and
     * the start of the next block leave it where it was, so a run of races builds on itself
     * instead of starting again from a low base. Lighter weeks are counted back from the taper, so
     * the last three loading weeks of a block, with its longest runs, are never cut short.
     */
    private fun weeklyVolumes(p: Profile, blocks: List<Block>, afterLongRace: Set<Int>): List<WeekVolume> {
        val out = mutableListOf<WeekVolume>()
        var level = max(p.currentWeeklyKm, 10.0)
        blocks.forEachIndexed { k, b ->
            val peak = max(level, blockPeakKm(p, blocks, k))
            val base = min(peak, max(level, peak * baseShare(b.target.distance)))
            val taperFactors = if (b.target.priority == RacePriority.A) TAPER_WEEKS.getValue(b.target.distance) else listOf(0.75)
            val nTaper = b.phases.count { it == Phase.TAPER }
            val taper = if (nTaper == 0) taperFactors else taperFactors.takeLast(min(nTaper, taperFactors.size))
            val recovery = if (k == 0) emptyList() else RECOVERY_WEEKS.getValue(blocks[k - 1].target.distance)
            val loadingWeeks = b.phases.count { it != Phase.RECOVERY && it != Phase.TAPER }
            val ramp = min(RAMP_WEEKS.getValue(b.target.distance), loadingWeeks)
            val levelAtStart = level
            var loading = 0
            var taperIdx = 0
            var recoveryIdx = 0
            for (phase in b.phases) {
                when (phase) {
                    Phase.RECOVERY -> out += WeekVolume(levelAtStart * recovery[recoveryIdx++], false)
                    Phase.TAPER -> out += WeekVolume(level * (taper.getOrNull(taperIdx++) ?: 0.6), false)
                    else -> {
                        val deload = (loading > 0 && (loadingWeeks - loading) % 4 == 0) || out.size in afterLongRace
                        val returning = loading == 0 && recoveryIdx > 0
                        val intoRamp = loading - (loadingWeeks - ramp)
                        val ceiling = if (intoRamp <= 0 || ramp <= 2) base
                        else base + (peak - base) * min(1.0, intoRamp.toDouble() / (ramp - 2))
                        if (!deload && loading > 0) level = max(level, min(level * 1.1, ceiling))
                        out += WeekVolume(level * (if (deload) DELOAD_FACTOR else if (returning) RETURN_FACTOR else 1.0), deload)
                        loading++
                    }
                }
            }
        }
        return out.map { it.copy(km = roundTo(it.km, 1.0)) }
    }

    /** Quality days spread away from the long run and from each other. */
    private fun pickQualityDays(runDays: List<Weekday>, longDay: Weekday, count: Int): List<Weekday> {
        fun gap(a: Int, b: Int) = min(abs(a - b), 7 - abs(a - b))
        val candidates = runDays.filter { it != longDay }
        val chosen = mutableListOf<Weekday>()
        while (chosen.size < count && chosen.size < candidates.size) {
            var best: Weekday? = null
            var bestScore = -1
            var bestGap = 0
            for (d in candidates) {
                if (d in chosen) continue
                // Rest from every hard day first; on a tie, prefer distance from other quality sessions
                // over distance from the long run, since back-to-back sessions are the harder combination.
                val fromQuality = (chosen.map { gap(d, it) } + 7).min()
                val nearest = min(gap(d, longDay), fromQuality)
                val score = nearest * 10 + fromQuality
                if (score > bestScore) {
                    best = d
                    bestScore = score
                    bestGap = nearest
                }
            }
            // A second hard day needs an easy or free day on both sides; without one the week has a single hard session.
            if (best == null || (chosen.isNotEmpty() && bestGap < 2)) break
            chosen += best
        }
        return chosen.sorted()
    }

    // ---------- plan ----------

    private fun toWorkout(date: IsoDate, session: Session, paces: Paces, id: String): Workout {
        val m = measureSteps(session.steps, paces)
        return Workout(
            id = id,
            date = date,
            type = session.type,
            title = session.title,
            description = session.description,
            steps = session.steps,
            plannedKm = jsRound(m.metres / 100) / 10,
            estDurationSec = jsRound(m.seconds),
            raceId = session.raceId,
        )
    }

    private fun raceSession(r: Race, paces: Paces, lang: Lang): Session {
        val s = Stepper(paces)
        if (r.priority == RacePriority.A) {
            return Session(
                WorkoutType.RACE,
                txt(lang, "Race day: ${raceTitle(r, lang)}", "Dzień startu: ${raceTitle(r, lang)}"),
                txt(lang, "Start controlled, settle into goal pace and save energy for the final third. Enjoy it, you've earned it.", "Zacznij kontrolowanie, ustaw się w docelowym tempie i zachowaj siły na ostatnią trzecią część. Ciesz się, zasłużyłeś na to."),
                listOf(s.dist(SimpleStepKind.RUN, r.distance.metres, r.distance.zone, txt(lang, "Goal race pace", "Docelowe tempo startowe"))),
                raceId = r.id,
            )
        }
        // A tune-up race stands in for the long run: strong but not all-out, with a warm-up and a
        // cool-down. Longer ones start at marathon effort and race only the last 5 km.
        val steps = when (r.distance) {
            RaceDistance.HALF -> listOf(
                s.dist(SimpleStepKind.WARMUP, 2000.0, PaceZone.EASY, txt(lang, "Easy jog to the start", "Wolny trucht na start")),
                s.dist(SimpleStepKind.RUN, r.distance.metres - 5000.0, PaceZone.MARATHON, txt(lang, "Strong but controlled", "Mocno, ale kontrolowanie")),
                s.dist(SimpleStepKind.RUN, 5000.0, PaceZone.HALF, txt(lang, "You can race the last 5 km if you feel good", "Ostatnie 5 km możesz pobiec na ostro, jeśli czujesz się dobrze")),
                s.dist(SimpleStepKind.COOLDOWN, 1500.0, PaceZone.EASY, txt(lang, "Easy jog to finish", "Wolny trucht na koniec")),
            )
            RaceDistance.MARATHON -> listOf(s.dist(SimpleStepKind.RUN, r.distance.metres, PaceZone.MARATHON, txt(lang, "Steady, not all-out", "Równo, nie na maksa")))
            else -> listOf(
                s.dist(SimpleStepKind.WARMUP, 2000.0, PaceZone.EASY, txt(lang, "Easy jog with a few strides", "Wolny trucht z kilkoma przebieżkami")),
                s.dist(SimpleStepKind.RUN, r.distance.metres, r.distance.zone, txt(lang, "Strong but controlled", "Mocno, ale kontrolowanie")),
                s.dist(SimpleStepKind.COOLDOWN, 1500.0, PaceZone.EASY, txt(lang, "Easy jog to finish", "Wolny trucht na koniec")),
            )
        }
        val how = if (r.distance == RaceDistance.HALF) {
            txt(lang, "Start at marathon effort and run the last 5 km at half marathon pace if you feel good.", "Zacznij na wysiłku maratońskim, a ostatnie 5 km pobiegnij w tempie półmaratonu, jeśli czujesz się dobrze.")
        } else {
            txt(lang, "Run strong but controlled, not all-out.", "Biegnij mocno, ale kontrolowanie, nie na maksa.")
        }
        return Session(
            WorkoutType.RACE,
            txt(lang, "Tune-up race: ${raceTitle(r, lang)}", "Start kontrolny: ${raceTitle(r, lang)}"),
            txt(lang, "A training race in place of this week's long run. $how Practise your race-morning routine; the result will show your current fitness.", "Start treningowy zamiast długiego biegu w tym tygodniu. $how Przećwicz poranną rutynę startową; wynik pokaże twoją aktualną formę."),
            steps,
            raceId = r.id,
        )
    }

    /**
     * A short rehearsal of the tune-up race's pace, four or more days before it: enough to stay sharp
     * without tiring the legs.
     */
    private fun tuneUpPrimer(ctx: SessionContext, race: Race): Session {
        val s = Stepper(ctx.paces)
        val repM = if ((race.distance == RaceDistance.HALF || race.distance == RaceDistance.MARATHON) && ctx.weekKm >= 35) 2000.0 else 1000.0
        val zone = if (race.distance == RaceDistance.MARATHON) PaceZone.MARATHON else race.distance.zone
        return Session(
            WorkoutType.TEMPO,
            ctx.t("Race-pace primer 3×${fmt(repM / 1000)} km", "Rozruch w tempie startowym 3×${fmt(repM / 1000)} km"),
            ctx.t("A short pace rehearsal before the weekend race. Smooth and controlled, no effort beyond what's needed.", "Krótka próba tempa przed weekendowym startem. Płynnie i kontrolowanie, bez wysiłku ponad miarę."),
            warmCool(ctx, listOf(RepeatStep(3, listOf(s.dist(SimpleStepKind.RUN, repM, zone, ctx.t("Race pace, relaxed", "Tempo startowe, swobodnie")), s.time(SimpleStepKind.RECOVERY, 120.0, PaceZone.EASY, ctx.t("Jog", "Trucht")))))),
        )
    }

    private data class WeekContext(
        val runDays: List<Weekday>,
        val longRunDay: Weekday,
        /** Most hard sessions this week, a long run with faster parts included. */
        val maxHard: Int,
        val minEasyKm: Double,
        val ctx: SessionContext,
        val targetKm: Double,
        val phase: Phase,
        val deload: Boolean,
        val longKm: Double,
        /** First week back after time off: easy running only. */
        val returning: Boolean,
        /** A lighter week that carries a time trial in place of its quality session. */
        val timeTrial: Boolean = false,
        /** The longest training run so far: other runs stay at or under it. */
        val longestKm: Double = longKm,
        /** First weekday a hard session may fall on; later than Monday after a long tune-up race. */
        val hardFrom: Weekday = 0,
    )

    private fun km(s: Session, paces: Paces) = measureSteps(s.steps, paces).metres / 1000

    /**
     * Fills the remaining run days with easy runs so the week reaches its target. An easy run
     * stays well short of the long run (and at most 14 km): with few run days the week then falls
     * short of its target rather than turning easy days into extra long runs.
     */
    private fun fillEasy(
        sessions: LinkedHashMap<Weekday, Session>,
        w: WeekContext,
        days: List<Weekday>,
        finisher: Finisher? = null,
        capKm: Double = min(14.0, w.longKm * (if (w.runDays.size <= 3) 0.8 else 0.7)),
    ) {
        val used = sessions.values.sumOf { km(it, w.ctx.paces) }
        // Run days are days the runner *can* run. When the week's volume is already spent, extra days
        // stay as rest; a week keeps at least three runs, or every available day if there are fewer.
        // Rest goes first to the day after a hard session.
        val budgetDays = floor(max(0.0, w.targetKm * 1.05 + 0.5 - used) / w.minEasyKm).toInt()
        val keep = min(days.size, max(budgetDays, 3 - sessions.size))
        val hardDays = sessions.filterValues { it.type != WorkoutType.EASY }.keys
        fun afterHard(d: Weekday) = (d + 6) % 7 in hardDays
        val kept = days.sortedBy { if (afterHard(it)) 1 else 0 }.jsTake(keep).sortedBy { days.indexOf(it) }
        val each = min(max(w.minEasyKm, capKm), max(w.minEasyKm, (w.targetKm - used) / max(1, kept.size)))
        // Rounded down to half a kilometre: the finisher and the rounding stay inside the week's target.
        kept.forEachIndexed { i, d -> sessions[d] = easyRun(max(w.minEasyKm, floor(each * 2) / 2), w.ctx, if (i == 0) finisher else null) }
    }

    private fun shakeout(w: WeekContext) = easyRun(min(5.0, w.minEasyKm), w.ctx, Finisher.STRIDES)
        .copy(title = w.ctx.t("Pre-race shakeout + strides", "Rozbieganie przed startem + przebieżki"), description = w.ctx.t("Short and easy to loosen up the legs. Smooth strides, not hard.", "Krótko i spokojnie, żeby rozruszać nogi. Przebieżki płynne, nie na ostro."))

    /** The week of a block's target race: shakeout the run day before, one sharpener early in the week. */
    private fun targetRaceWeek(w: WeekContext, race: Race, blockPaces: Paces): LinkedHashMap<Weekday, Session> {
        val sessions = LinkedHashMap<Weekday, Session>()
        val raceDay = Dates.weekday(race.date)
        sessions[raceDay] = raceSession(race, blockPaces, w.ctx.lang)
        val before = w.runDays.filter { it < raceDay }
        val shake = before.lastOrNull()
        if (shake != null) sessions[shake] = shakeout(w)
        val early = before.firstOrNull { it != shake && raceDay - it >= 3 }
        if (early != null) sessions[early] = sharpener(w.ctx)
        return sessions
    }

    /**
     * A week holding a tune-up race inside a block. The race replaces the long run. One short pace
     * rehearsal four or more days out, only easy running in the days before (a shakeout the day
     * before), and short recovery runs afterwards.
     */
    private fun bRaceWeek(w: WeekContext, race: Race, racePaces: Paces): LinkedHashMap<Weekday, Session> {
        val sessions = LinkedHashMap<Weekday, Session>()
        val raceDay = Dates.weekday(race.date)
        sessions[raceDay] = raceSession(race, racePaces, w.ctx.lang)
        val before = w.runDays.filter { it < raceDay }
        val shake = before.lastOrNull()?.takeIf { raceDay - it <= 2 }
        if (shake != null) sessions[shake] = shakeout(w)
        val qDay = before.firstOrNull { raceDay - it >= 4 }
        if (qDay != null && w.phase != Phase.RECOVERY && !w.returning) sessions[qDay] = tuneUpPrimer(w.ctx, race)
        w.runDays.filter { it > raceDay }.forEach { d ->
            sessions[d] = easyRun(w.minEasyKm, w.ctx).copy(title = w.ctx.t("${fmt(w.minEasyKm)} km recovery run", "${fmt(w.minEasyKm)} km bieg regeneracyjny"), description = w.ctx.t("Very easy, just to loosen the legs after the race.", "Bardzo spokojnie, tylko po to, by rozluźnić nogi po starcie."))
        }
        fillEasy(sessions, w.copy(targetKm = w.targetKm * 0.85), w.runDays.filter { it !in sessions }, null, 8.0)
        return sessions
    }

    private fun normalWeek(w: WeekContext): LinkedHashMap<Weekday, Session> {
        val sessions = LinkedHashMap<Weekday, Session>()
        if (w.phase == Phase.RECOVERY || w.returning) {
            val description = if (w.returning) {
                w.ctx.t("Back after a break: an easy, shorter long run. Let your legs get used to running again.", "Powrót po przerwie: spokojny, krótszy długi bieg. Daj nogom przyzwyczaić się do biegania.")
            } else {
                w.ctx.t("Recovery week: an easy, shorter long run. No pressure on pace.", "Tydzień regeneracji: spokojny, krótszy długi bieg. Zero presji na tempo.")
            }
            sessions[w.longRunDay] = easyRun(w.longKm, w.ctx).copy(type = WorkoutType.LONG, title = w.ctx.t("${fmt(roundTo(w.longKm, 0.5))} km easy long run", "${fmt(roundTo(w.longKm, 0.5))} km spokojny długi bieg"), description = description)
            fillEasy(sessions, w, w.runDays.filter { it !in sessions })
            return sessions
        }
        val structured = w.maxHard > 0 && w.targetKm >= MIN_KM_FOR_QUALITY && structuredLong(w.phase, w.ctx, w.deload)
        val long = longRun(w.longKm, w.phase, w.ctx, structured)
        sessions[w.longRunDay] = long
        val hard = hardSessions(w, long, structured)
        val days = pickQualityDays(w.runDays.filter { it >= w.hardFrom || it == w.longRunDay }, w.longRunDay, hard.size)
        days.zip(hard).forEach { (day, q) -> sessions[day] = q }
        val hillSprints = !w.deload && if (w.phase == Phase.BASE) !hillWeek(w.ctx) else w.phase != Phase.TAPER && w.ctx.loadingLeft % 4 == 2
        fillEasy(sessions, w, w.runDays.filter { it !in sessions }, if (hillSprints) Finisher.HILL_SPRINTS else Finisher.STRIDES)
        return sessions
    }

    /**
     * The week's hard sessions besides the long run, cut to size. Three limits hold: the share of the
     * week that may be faster than easy, the km the long run and the easy runs leave free, and the
     * longest run so far. A session that would shrink below its useful minimum is left out, and its
     * day becomes an easy run.
     */
    private fun hardSessions(w: WeekContext, long: Session, structured: Boolean): List<Session> {
        val paces = w.ctx.paces
        val slots = min(w.maxHard - (if (structured) 1 else 0), if (w.deload) 1 else 2)
        val others = w.runDays.count { it != w.longRunDay }
        if (slots <= 0 || others < 2 || w.targetKm < MIN_KM_FOR_QUALITY) return emptyList()
        if (w.timeTrial) return listOf(timeTrial(w.ctx))
        var hardLeft = w.targetKm * hardShare(w.phase, w.ctx.race, w.ctx.level) - hardKm(long.steps, paces)
        var kmLeft = w.targetKm * 1.03 - km(long, paces)
        val out = mutableListOf<Session>()
        val scale = if (w.ctx.level == Level.BEGINNER) 0.8 else 1.0
        // Four runs a week where the days allow it; a small week gives up one easy run rather than its only hard session.
        fun add(key: KeySession, easyRuns: Int): Boolean {
            val room = min(kmLeft - easyRuns * w.minEasyKm, max(w.longestKm, w.longKm))
            var work = min(w.targetKm * key.share * scale, hardLeft)
            var session = key.build(work)
            val least = key.minKm * scale
            while (km(session, paces) > room && work >= least) {
                work *= 0.9
                session = key.build(work)
            }
            // Sessions round up to whole reps, so the result is checked too, with half a km of slack.
            if (work < least || km(session, paces) > room || hardKm(session.steps, paces) > hardLeft + 0.5) return false
            out += session
            hardLeft -= hardKm(session.steps, paces)
            kmLeft -= km(session, paces)
            return true
        }
        val keys = keySessions(w.phase, w.ctx, w.deload, structured)
        for (key in keys) {
            if (out.size < min(slots, others - 1)) add(key, min(others - out.size - 1, max(1, 2 - out.size)))
        }
        if (out.isEmpty() && others > 2) for (key in keys) if (add(key, 1)) break
        return out
    }

    /**
     * Fits a resumed week into the volume that is left. Sessions are kept in order of importance (long
     * run, then quality, then easy runs) while they fit; if none fits, one easy run uses what is left,
     * and under the minimum easy distance the rest of the week stays free.
     */
    private fun trimToBudget(sessions: LinkedHashMap<Weekday, Session>, budgetKm: Double, w: WeekContext): LinkedHashMap<Weekday, Session> {
        val total = sessions.values.sumOf { km(it, w.ctx.paces) }
        if (total <= budgetKm + 1) return sessions
        fun rank(s: Session) = when (s.type) {
            WorkoutType.LONG -> 0
            WorkoutType.EASY -> 2
            else -> 1
        }
        val kept = LinkedHashMap<Weekday, Session>()
        var used = 0.0
        for ((day, s) in sessions.entries.sortedBy { rank(it.value) }) {
            if (used + km(s, w.ctx.paces) <= budgetKm + 1) {
                kept[day] = s
                used += km(s, w.ctx.paces)
            }
        }
        if (kept.isEmpty() && budgetKm >= w.minEasyKm) {
            val day = if (w.longRunDay in w.runDays) w.longRunDay else w.runDays[0]
            kept[day] = easyRun(budgetKm, w.ctx)
        }
        return LinkedHashMap(kept.entries.sortedBy { it.key }.associate { it.key to it.value })
    }

    fun generatePlan(profile: Profile, opts: GenerateOptions = GenerateOptions()): Plan {
        validateProfile(profile, opts.lang)
        val races = sortedRaces(profile)
        val lastRace = races.last()
        val state = profile.paceState?.also { PaceStates.validate(it) }
        val paces = if (state != null) PaceStates.paces(state) else PaceMath.planPaces(profile.recentRace)
        val firstMonday = Dates.mondayOf(profile.startDate)
        val blocks = buildBlocks(profile, firstMonday)
        // The week after a half or marathon run as a tune-up is a lighter one, with any hard session late in it.
        val afterLongRaces = races.filter { it.priority == RacePriority.B && it.distance.metres > 20000 }
            .map { Dates.daysBetween(firstMonday, Dates.mondayOf(it.date)) / 7 + 1 }.toSet()
        val volumes = weeklyVolumes(profile, blocks, afterLongRaces)

        // With a pace state, fitness grows through the plan: each loading week (base, build, peak)
        // adds an equal share of the expected gain, so paces get a little faster week by week.
        // Without one (older plans), every week uses the paces from the recent race.
        val loadingBefore = blocks.flatMap { it.phases }
            .runningFold(0) { n, ph -> if (ph == Phase.BASE || ph == Phase.BUILD || ph == Phase.PEAK) n + 1 else n }
        val totalLoading = loadingBefore.last()
        val gain = if (state != null) PaceStates.expectedGain(profile.level, totalLoading) else 0.0
        fun fitnessAt(w: Int): Pair<Double, Double>? = state?.let {
            val share = if (totalLoading == 0) 0.0 else loadingBefore[w].toDouble() / totalLoading
            (it.speed.vdot + gain * share) to (it.endurance.vdot + gain * share)
        }
        fun pacesFor(w: Int, goal: RaceGoal?): Paces = fitnessAt(w)
            ?.let { (speed, endurance) -> PaceMath.withGoal(PaceStates.paces(speed, endurance), goal) }
            ?: PaceMath.planPaces(profile.recentRace, goal)
        fun daySet(days: List<Weekday>) = days.toSet().sorted()
        // Weeks are numbered from the plan's first week; alternate days apply to every second one.
        fun runDaysFor(w: Int) = daySet(if (profile.altRunDays != null && w % 2 == 1) profile.altRunDays else profile.runDays)
        val usualDays = max(profile.runDays.size, profile.altRunDays?.size ?: 0)
        // The shortest easy run grows with the week, so small weeks are not filled past their target.
        fun minEasyKm(weekKm: Double) = if (profile.level == Level.BEGINNER) 3.0 else (floor(weekKm / 8 * 2) / 2).coerceIn(3.0, 5.0)
        val raceByWeek = races.associateBy { Dates.mondayOf(it.date) }

        val weeks = mutableListOf<PlanWeek>()
        val workouts = mutableListOf<Workout>()
        var prevLong = max(profile.longestRecentRunKm, 5.0)
        var lastTrialWeek = -100

        blocks.forEachIndexed { k, block ->
            val longCap = LONG_RUN_CAP_KM.getValue(block.target.distance) *
                (if (profile.level == Level.BEGINNER && block.target.distance == RaceDistance.MARATHON) 0.94 else 1.0)
            val blockPeakKm = volumes.subList(block.from, block.to + 1).maxOf { it.km }
            if (k > 0) prevLong = min(prevLong * LONG_RUN_KEPT.getValue(blocks[k - 1].target.distance), longCap)
            val loadingWeeks = block.phases.count { it == Phase.BASE || it == Phase.BUILD || it == Phase.PEAK }
            block.phases.forEachIndexed { i, phase ->
                val w = block.from + i
                val start = Dates.addDays(firstMonday, w * 7)
                // Time off: drop blocked days and lay the week out on the days that are left. The long
                // run keeps its day when free, otherwise moves to the latest free day.
                val allRunDays = runDaysFor(w)
                val resumeFrom = opts.resumeFrom
                val resumeWeek = resumeFrom != null && resumeFrom > start && Dates.mondayOf(resumeFrom) == start
                // Days free of time off set the week's volume; a resumed week then only uses the days still ahead.
                val freeDays = allRunDays.filter { !isTimeOff(profile, Dates.addDays(start, it)) }
                val runDays = if (resumeWeek) freeDays.filter { Dates.addDays(start, it) >= resumeFrom!! } else freeDays
                val blockedDays = allRunDays.size - freeDays.size
                val longRunDay = if (profile.longRunDay in runDays) profile.longRunDay else runDays.lastOrNull() ?: profile.longRunDay
                // Coming back from a week or more off: only easy running, and less of it.
                val returning = runDays.any { isReturnDay(profile, Dates.addDays(start, it)) }
                val (plannedKm, plannedDeload) = volumes[w]
                val afterLongRace = w in afterLongRaces
                val deload = plannedDeload || returning
                // Fewer run days than usual (alternate weeks) means a little less volume; time off removes its share.
                val dayFactor = (freeDays.size.toDouble() / allRunDays.size) * min(1.0, (allRunDays.size + 1).toDouble() / (usualDays + 1))
                val targetKm = roundTo(plannedKm * dayFactor * (if (returning && !plannedDeload) DELOAD_FACTOR else 1.0), 1.0)
                val fitness = fitnessAt(w)
                weeks += PlanWeek(w, start, phase, deload, targetKm, block.target.id, fitness?.first, fitness?.second)
                val weekPaces = pacesFor(w, goalOf(block.target))

                val phaseStart = block.phases.indexOf(phase)
                val phaseLen = block.phases.count { it == phase }
                val ctx = SessionContext(
                    paces = weekPaces,
                    race = block.target.distance,
                    level = profile.level,
                    progress = if (phaseLen > 1 && phase != Phase.TAPER) (i - phaseStart).toDouble() / (phaseLen - 1) else 1.0,
                    variant = w,
                    weeksToRace = block.to - w,
                    weekKm = targetKm,
                    loadingLeft = loadingWeeks - block.phases.take(i).count { it == Phase.BASE || it == Phase.BUILD || it == Phase.PEAK },
                    lang = opts.lang,
                )

                // Long run: grows by up to 10 % and 1.5 km a loading week toward the race cap. It stays under
                // half the week, a little more late in a marathon block, and under about three hours.
                val minEasyKm = minEasyKm(targetKm)
                val longShare = if (block.target.distance == RaceDistance.MARATHON && profile.level != Level.BEGINNER) {
                    when (phase) { Phase.BUILD -> 0.55; Phase.PEAK -> 0.58; else -> 0.5 }
                } else 0.5
                val limit = floor(minOf(longCap, targetKm * longShare, LONG_RUN_MAX_SEC / avgPace(weekPaces, PaceZone.EASY)) * 2) / 2
                val longKm: Double
                if (phase == Phase.RECOVERY) {
                    longKm = max(minEasyKm, min(limit, prevLong * 0.7))
                } else if (phase == Phase.TAPER) {
                    longKm = max(minEasyKm, min(limit, prevLong * targetKm / blockPeakKm * 0.85))
                } else if (deload || blockedDays > 0) {
                    longKm = max(minEasyKm, min(limit, prevLong * (if (deload) DELOAD_FACTOR else 1.0)))
                } else {
                    longKm = max(minEasyKm, min(limit, floor(min(prevLong * 1.1, prevLong + 1.5) * 2) / 2))
                    prevLong = max(prevLong, longKm)
                }

                // The week being resumed: only the volume that is left goes on its remaining days.
                var sessionKm = targetKm
                if (resumeWeek) {
                    val doneKm = opts.done.filter { it.date >= start && it.date < resumeFrom!! }.sumOf { it.km }
                    sessionKm = roundTo(
                        max(0.0, min(targetKm - doneKm, if (freeDays.isNotEmpty()) targetKm * runDays.size / freeDays.size else 0.0)),
                        1.0,
                    )
                }
                // A time trial in a lighter build week, at most one every 7 weeks, never in the last 4 weeks before the race.
                val race = raceByWeek[start]
                val timeTrial = opts.timeTrials && plannedDeload && !returning && !resumeWeek && !afterLongRace && race == null && phase == Phase.BUILD &&
                    runDays.size >= 3 && targetKm >= MIN_KM_FOR_QUALITY && ctx.weeksToRace >= 4 && w - lastTrialWeek >= 7
                if (timeTrial) lastTrialWeek = w
                // After a marathon the first week has no running until Thursday.
                val restFirst = k > 0 && i == 0 && phase == Phase.RECOVERY && blocks[k - 1].target.distance == RaceDistance.MARATHON
                val wc = WeekContext(
                    runDays = if (restFirst) runDays.filter { it >= 3 }.ifEmpty { runDays } else runDays,
                    longRunDay = longRunDay, maxHard = if (profile.level == Level.BEGINNER) 1 else 2, minEasyKm = minEasyKm,
                    ctx = ctx, targetKm = sessionKm, phase = phase, deload = deload,
                    longKm = if (returning) max(minEasyKm, longKm * 0.7) else longKm, returning = returning, timeTrial = timeTrial,
                    longestKm = prevLong, hardFrom = if (afterLongRace) 3 else 0,
                )
                var sessions = when {
                    runDays.isEmpty() && race == null -> LinkedHashMap()
                    race == block.target -> targetRaceWeek(wc, race, weekPaces)
                    race != null -> bRaceWeek(wc, race, pacesFor(w, goalOf(race)))
                    else -> normalWeek(wc)
                }
                if (resumeWeek && race == null) sessions = trimToBudget(sessions, sessionKm, wc)

                for ((day, session) in sessions) {
                    val date = Dates.addDays(start, day)
                    if (date < profile.startDate || date > lastRace.date) continue
                    // Nothing after the target race in its own week: the next block starts on Monday.
                    if (race == block.target && date > race.date) continue
                    if (session.type != WorkoutType.RACE && isTimeOff(profile, date)) continue
                    workouts += toWorkout(date, session, weekPaces, opts.newId())
                }
            }
        }

        val sorted = workouts.sortedBy { it.date }
        val support = Strength.build(profile, weeks, sorted, opts.lang, opts.newId, opts.resumeFrom ?: profile.startDate)
        return Plan(opts.now().toString(), profile, paces, weeks, sorted, supportSessions = support, rules = RULES)
    }

    /** Recomputes distance and duration after a workout's steps were edited. */
    fun remeasure(workout: Workout, paces: Paces): Workout {
        val m = measureSteps(workout.steps, paces)
        return workout.copy(plannedKm = jsRound(m.metres / 100) / 10, estDurationSec = jsRound(m.seconds))
    }
}
