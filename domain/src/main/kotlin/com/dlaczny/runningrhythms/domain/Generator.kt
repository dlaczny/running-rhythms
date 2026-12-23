package com.dlaczny.runningrhythms.domain

import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// Builds a continuous, periodised training plan toward a calendar of races. Ported from the earlier prototype's
// shared/generator.ts; the golden-file tests check that both give the same plans.
//
// The plan is a chain of blocks, one per main ("A") race. Each block:
//   recovery – easy weeks straight after the previous main race
//   base     – aerobic volume, hills and steady running
//   build    – intervals and threshold work, volume rising (max +10 %/week, every 4th week a deload)
//   peak     – race-specific sessions at goal pace, longest long runs
//   taper    – volume drops, intensity stays, race at the end
// Tune-up ("B") races sit inside a block as a lighter week with the race as its hard session.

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

    /** Easy weeks after a main race before the next block builds, as volume factors of that block's peak. */
    private val RECOVERY_WEEKS = mapOf(
        RaceDistance.FIVE_K to emptyList(),
        RaceDistance.TEN_K to listOf(0.7),
        RaceDistance.HALF to listOf(0.65),
        RaceDistance.MARATHON to listOf(0.5, 0.7),
    )

    private val LEVEL_SCALE = mapOf(Level.BEGINNER to 0.75, Level.INTERMEDIATE to 1.0, Level.ADVANCED to 1.25)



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

    private fun reps(base: Double, extra: Double, ctx: SessionContext): Int =
        max(2.0, jsRound((base + extra * ctx.progress) * LEVEL_SCALE.getValue(ctx.level))).toInt()

    private fun beginner(ctx: SessionContext) = ctx.level == Level.BEGINNER

    private fun warmCool(ctx: SessionContext, inner: List<Step>): List<Step> {
        val s = Stepper(ctx.paces)
        val wu = if (ctx.level == Level.BEGINNER) 1500.0 else 2000.0
        return listOf(s.dist(SimpleStepKind.WARMUP, wu, PaceZone.EASY, ctx.t("Easy effort, conversational", "Spokojny wysiłek, można rozmawiać"))) + inner +
            s.dist(SimpleStepKind.COOLDOWN, 1500.0, PaceZone.EASY, ctx.t("Easy jog to finish", "Wolny trucht na koniec"))
    }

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

    /** Three hill formats in rotation: alternating, drop set and endurance reps. */
    private fun hills(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        return when (ctx.variant % 3) {
            0 -> {
                val n = min(8, reps(3.0, 2.0, ctx))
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
                val n = min(10, reps(5.0, 3.0, ctx))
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
                val n = min(15, reps(6.0, 5.0, ctx))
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
    // half marathon zone. Beginners get each session's beginner version and an RPE cue.

    /** HM pace shifted by seconds per km: positive is slower. */
    private fun fromHalf(ctx: SessionContext, fastOffset: Double, slowOffset: Double): PaceRange {
        val h = ctx.paces.getValue(PaceZone.HALF)
        val hm = (h.fast + h.slow) / 2.0
        return PaceRange(jsRound(hm + fastOffset).toInt(), jsRound(hm + slowOffset).toInt())
    }

    /** Intervals: reps at or just below threshold with a walk or standing rest. */
    private fun thresholdIntervals(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val long = ctx.variant % 2 == 1
        val metres = if (long) 1600.0 else 1000.0
        val n = if (long) reps(3.0, 2.0, ctx) else reps(4.0, 3.0, ctx)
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
                            s.rest(if (long) 90.0 else 60.0, ctx.t("Walk or stand", "Marsz lub postój")),
                        ),
                    ),
                ),
            ),
        )
    }

    /** The short-rep variant, above threshold, mostly in 5K plans. */
    private fun shortIntervals(ctx: SessionContext, title: String? = null): Session {
        val s = Stepper(ctx.paces)
        val metres = if (ctx.variant % 2 == 0) 200.0 else 400.0
        val n = if (metres == 200.0) reps(8.0, 4.0, ctx) else reps(6.0, 3.0, ctx)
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
    private fun tempo(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val minutes = (jsRound((15 + 15 * ctx.progress) * LEVEL_SCALE.getValue(ctx.level) / 5) * 5).toInt()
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

    /**
     * 10 km steady state, between LT1 and LT2. The way in, building from about 6.5 km to the full
     * 10 km, is used by beginners and by everyone in the base phase.
     */
    private fun steadyState(ctx: SessionContext, buildUp: Boolean = beginner(ctx)): Session {
        val s = Stepper(ctx.paces)
        val km = if (buildUp) roundTo(6.5 + 3.5 * ctx.progress, 0.5) else 10.0
        return Session(
            WorkoutType.TEMPO,
            ctx.t("${fmt(km)} km steady run", "${fmt(km)} km tempo równe (steady)"),
            ctx.t("Continuous, even effort between easy and threshold: you can say a few words but wouldn't feel like chatting (RPE 6–7/10, about 75–85 % of max heart rate). Builds a big aerobic base at little recovery cost.", "Ciągły, równy wysiłek między spokojnym a progowym: powiesz kilka słów, ale nie chciałoby ci się rozmawiać (RPE 6–7/10, ok. 75–85 % tętna maksymalnego). Buduje dużą bazę tlenową przy niewielkim koszcie regeneracji."),
            warmCool(ctx, listOf(s.dist(SimpleStepKind.RUN, km * 1000, PaceZone.MARATHON, ctx.t("Steady, RPE 6–7/10", "Równo, RPE 6–7/10")).copy(pace = fromHalf(ctx, 15.0, 20.0)))),
        )
    }

    /** 3–4 × 3.2 km at half marathon pace with growing recoveries; beginners 3 × 2.4 km. */
    private fun halfPaceReps(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        if (beginner(ctx)) {
            return Session(
                WorkoutType.INTERVALS,
                ctx.t("3×2.4 km at half marathon pace", "3×2,4 km w tempie półmaratonu"),
                ctx.t("Goal half marathon pace with a full 3 minutes' rest. Focus on even splits, not a fast finish.", "Docelowe tempo półmaratonu z pełnymi 3 minutami przerwy. Pilnuj równych podziałów, a nie szybkiego finiszu."),
                warmCool(ctx, listOf(RepeatStep(3, listOf(s.dist(SimpleStepKind.RUN, 2400.0, PaceZone.HALF, ctx.t("Goal half marathon pace, even", "Docelowe tempo półmaratonu, równo")), s.rest(180.0, ctx.t("Walk or easy jog", "Marsz lub wolny trucht")))))),
            )
        }
        val n = if (ctx.progress >= 0.5) 4 else 3
        val rests = listOf(90.0, 120.0, 150.0)
        val inner = mutableListOf<Step>()
        for (i in 0 until n) {
            val last = i == n - 1 && n == 4
            inner += if (last) {
                s.dist(SimpleStepKind.RUN, 3200.0, PaceZone.HALF, ctx.t("A touch faster: race-style finish on tired legs", "Odrobinę szybciej: finisz jak na zawodach, na zmęczonych nogach")).copy(pace = fromHalf(ctx, -8.0, -2.0))
            } else {
                s.dist(SimpleStepKind.RUN, 3200.0, PaceZone.HALF, ctx.t("Goal half marathon pace ±5 s", "Docelowe tempo półmaratonu ±5 s"))
            }
            if (i < n - 1) inner += s.rest(rests[min(i, rests.size - 1)], ctx.t("Walk or easy jog", "Marsz lub wolny trucht"))
        }
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("$n×3.2 km at half marathon pace", "$n×3,2 km w tempie półmaratonu"),
            ctx.t("The closest thing to a race in training. Find your rhythm in the first reps; the rests get longer as you go. A good day to practise fuelling, shoes and race kit.", "Najbliższa zawodom symulacja w treningu. Rytm złap na pierwszych odcinkach; przerwy z czasem się wydłużają. Dobry dzień, żeby przećwiczyć odżywianie, buty i strój startowy."),
            warmCool(ctx, inner),
        )
    }

    /** Over-unders: continuous km alternating just slower and just faster than HM pace. */
    private fun overUnders(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val km = if (beginner(ctx)) 6 else 10 + 2 * jsRound((if (ctx.level == Level.ADVANCED) 3 else 2) * ctx.progress).toInt()
        val under = s.dist(SimpleStepKind.RUN, 1000.0, PaceZone.HALF, if (beginner(ctx)) ctx.t("Slower, RPE 5–6/10", "Wolniej, RPE 5–6/10") else ctx.t("Slower: focused, working recovery", "Wolniej: skupiony, wymagający odpoczynek"))
            .copy(pace = fromHalf(ctx, 15.0, 25.0))
        val over = s.dist(SimpleStepKind.RUN, 1000.0, PaceZone.HALF, if (beginner(ctx)) ctx.t("Faster, RPE 7.5/10", "Szybciej, RPE 7,5/10") else ctx.t("Faster: a touch quicker than race pace", "Szybciej: odrobinę szybciej niż tempo startowe"))
            .copy(pace = fromHalf(ctx, -12.0, -8.0))
        return Session(
            WorkoutType.TEMPO,
            ctx.t("${km} km alternating slower and faster", "${km} km na przemian wolniej i szybciej"),
            ctx.t("No breaks: each kilometre alternates slightly slower and slightly faster than half marathon pace, like surges in a race. The slower kilometres are focused running, not a jog.", "Bez przerw: każdy kilometr na przemian trochę wolniej i trochę szybciej niż tempo półmaratonu, jak zrywy na zawodach. Wolniejsze kilometry to skupiony bieg, nie trucht."),
            warmCool(ctx, listOf(RepeatStep(km / 2, listOf(under, over)))),
        )
    }

    /** 2 × 5 km at goal pace, 3–4 weeks out: tells you whether the goal is realistic. */
    private fun raceReadyTest(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val km = if (beginner(ctx)) 3 else 5
        return Session(
            WorkoutType.INTERVALS,
            ctx.t("Race-readiness test 2×${km} km at half marathon pace", "Test formy startowej 2×${km} km w tempie półmaratonu"),
            ctx.t("The hardest and most telling session. If you land within about 5 s/km of goal pace, hold it on race day; if you're clearly short (and heat or illness isn't to blame), adjust your race pace.", "Najcięższy i najbardziej miarodajny trening. Jeśli mieścisz się w ok. 5 s/km od tempa docelowego, trzymaj je na starcie; jeśli wyraźnie brakuje (a nie winny jest upał lub choroba), skoryguj tempo startowe."),
            warmCool(ctx, listOf(RepeatStep(2, listOf(s.dist(SimpleStepKind.RUN, km * 1000.0, PaceZone.HALF, ctx.t("Goal half marathon pace", "Docelowe tempo półmaratonu")), s.rest(240.0, ctx.t("Walk or easy jog, 4–5 min", "Marsz lub wolny trucht, 4–5 min")))))),
        )
    }

    /**
     * Time trial: a hard, even effort over 5 km (3 km for beginners), run in a lighter week. The
     * result shows current fitness; if it differs clearly from the plan's paces, update the recent
     * race (or the pace state) and regenerate.
     */
    private fun timeTrial(ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val km = if (beginner(ctx)) 3 else 5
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

    private fun sharpener(ctx: SessionContext): Session =
        shortIntervals(ctx.copy(variant = 1, progress = 0.0, level = Level.BEGINNER), ctx.t("Pre-race sharpener 5×400 m", "Wyostrzenie przed startem 5×400 m"))

    /**
     * Two quality sessions a week at most (the long run is separate). Half marathon blocks rotate the
     * key sessions and hold the race-ready test 3 weeks out; other distances use the general
     * catalogue: hills early in a block, then threshold intervals and tempo, and short reps for 5K.
     */
    private fun qualitySessions(phase: Phase, ctx: SessionContext): List<Session> {
        val half = ctx.race == RaceDistance.HALF
        return when (phase) {
            Phase.RECOVERY -> emptyList()
            Phase.BASE -> listOf(hills(ctx), steadyState(ctx, true))
            Phase.BUILD -> when {
                half -> if (ctx.variant % 2 == 0) listOf(halfPaceReps(ctx), steadyState(ctx)) else listOf(overUnders(ctx), thresholdIntervals(ctx))
                ctx.race == RaceDistance.FIVE_K -> listOf(shortIntervals(ctx), tempo(ctx))
                else -> listOf(thresholdIntervals(ctx), if (ctx.variant % 2 == 0) tempo(ctx) else steadyState(ctx))
            }
            Phase.PEAK -> when {
                half -> when {
                    ctx.weeksToRace == 3 -> listOf(raceReadyTest(ctx), steadyState(ctx))
                    ctx.variant % 2 == 0 -> listOf(halfPaceReps(ctx), overUnders(ctx))
                    else -> listOf(overUnders(ctx), halfPaceReps(ctx))
                }
                ctx.race == RaceDistance.FIVE_K || ctx.race == RaceDistance.TEN_K -> listOf(shortIntervals(ctx), thresholdIntervals(ctx))
                else -> listOf(tempo(ctx), thresholdIntervals(ctx))
            }
            Phase.TAPER -> listOf(sharpener(ctx))
        }
    }

    /**
     * Long runs in four variants: unstructured; progression (easy → steady → race effort, in
     * thirds); blocks of easy and steady; race pace practice. The base phase keeps them
     * unstructured; build and peak rotate the structured ones.
     */
    private fun longRun(km: Double, phase: Phase, ctx: SessionContext): Session {
        val s = Stepper(ctx.paces)
        val metres = roundTo(km * 1000, 500.0)
        val label = "${fmt(roundTo(km, 0.5))}km"
        val plain = Session(
            WorkoutType.LONG,
            ctx.t("$label long run", "$label długi bieg"),
            ctx.t("Easy, so you can talk. Time on your feet matters, not pace.", "Spokojnie, tak by można rozmawiać. Liczy się czas na nogach, nie tempo."),
            listOf(s.dist(SimpleStepKind.RUN, metres, PaceZone.EASY, if (beginner(ctx)) "RPE 3–4/10" else ctx.t("Easy, conversational", "Spokojnie, można rozmawiać"))),
        )
        if (phase != Phase.BUILD && phase != Phase.PEAK) return plain
        val zone = ctx.race.zone
        return when (ctx.variant % 4) {
            1 -> {
                // Progression in thirds. The half's version finishes near HM pace.
                val third = roundTo(metres / 3, 100.0)
                val finishPace = if (ctx.race == RaceDistance.HALF) {
                    fromHalf(ctx, 0.0, 10.0)
                } else {
                    ctx.paces.getValue(if (zone == PaceZone.FIVE_K || zone == PaceZone.TEN_K) PaceZone.HALF else zone)
                }
                Session(
                    WorkoutType.PROGRESSION,
                    ctx.t("$label progression run", "$label bieg progresywny"),
                    ctx.t("Start easy, gradually speed up through the middle and finish at race effort. No sudden jumps in pace and don't turn the end into a time trial: an easy start is what makes the finish possible.", "Zacznij spokojnie, stopniowo przyspieszaj w środku, skończ na wysiłku startowym. Bez nagłych skoków tempa i bez zamieniania końca w czasówkę: to spokojny początek umożliwia finisz."),
                    listOf(
                        s.dist(SimpleStepKind.RUN, third, PaceZone.EASY, if (beginner(ctx)) "RPE 3–4/10" else ctx.t("Easy", "Spokojnie")),
                        s.dist(SimpleStepKind.RUN, third, PaceZone.MARATHON, if (beginner(ctx)) "RPE 5–6/10" else ctx.t("Building, comfortably hard", "Narastająco, wygodnie mocno"))
                            .copy(pace = fromHalf(ctx, 15.0, 30.0)),
                        s.dist(
                            SimpleStepKind.RUN,
                            metres - 2 * third,
                            if (ctx.race == RaceDistance.HALF) PaceZone.HALF else PaceZone.MARATHON,
                            if (beginner(ctx)) "RPE 7–8/10, never all-out" else ctx.t("Close to race effort", "Blisko wysiłku startowego"),
                        ).copy(pace = finishPace),
                    ),
                )
            }
            2 -> {
                val blocks = max(2, min(4, floor(km / 5).toInt()))
                val steadyM = 1500.0
                val easyM = roundTo((metres - blocks * steadyM) / (blocks + 1), 100.0)
                Session(
                    WorkoutType.LONG,
                    ctx.t("$label long run with steady segments", "$label długi bieg z równymi odcinkami"),
                    ctx.t("Alternating easy running and steady segments (zone 3), finishing easy.", "Na przemian spokojny bieg i równe odcinki (strefa 3), na końcu spokojnie."),
                    listOf(
                        s.dist(SimpleStepKind.RUN, easyM, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
                        RepeatStep(
                            blocks,
                            listOf(
                                s.dist(SimpleStepKind.RUN, steadyM, PaceZone.MARATHON, ctx.t("Steady", "Równo")).copy(pace = fromHalf(ctx, 15.0, 20.0)),
                                s.dist(SimpleStepKind.RUN, easyM, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
                            ),
                        ),
                    ),
                )
            }
            3 -> {
                val sets = if (ctx.race == RaceDistance.MARATHON) 3 else 2
                val paceM = if (ctx.race == RaceDistance.MARATHON) 3000.0 else 2000.0
                val easyM = roundTo((metres - sets * paceM) / (sets + 1), 100.0)
                Session(
                    WorkoutType.LONG,
                    ctx.t("$label long run with race-pace segments", "$label długi bieg z tempem startowym"),
                    ctx.t("Segments at goal pace (${ctx.race.label(ctx.lang)}) separated by easy running, finishing easy.", "Odcinki w docelowym tempie (${ctx.race.label(ctx.lang)}) przedzielone spokojnym biegiem, na końcu spokojnie."),
                    listOf(
                        s.dist(SimpleStepKind.RUN, easyM, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
                        RepeatStep(sets, listOf(s.dist(SimpleStepKind.RUN, paceM, zone, ctx.t("Goal race pace", "Docelowe tempo startowe")), s.dist(SimpleStepKind.RUN, easyM, PaceZone.EASY, ctx.t("Easy", "Spokojnie")))),
                    ),
                )
            }
            // Variants below only for the half and marathon, where the long run is a key session.
            0 -> when {
                ctx.variant % 8 == 4 && (ctx.race == RaceDistance.HALF || ctx.race == RaceDistance.MARATHON) -> {
                    // Fast finish: easy for most of the run, the last stretch at half marathon pace.
                    val finishM = if (ctx.race == RaceDistance.MARATHON) 4000.0 else 3000.0
                    Session(
                        WorkoutType.LONG,
                        ctx.t("$label long run with a fast finish", "$label długi bieg z szybkim finiszem"),
                        ctx.t("Easy for most of the run, then the last ${fmt(finishM / 1000)} km at half marathon effort on tired legs. Keep the start relaxed.", "Przez większość biegu spokojnie, potem ostatnie ${fmt(finishM / 1000)} km w wysiłku półmaratonu na zmęczonych nogach. Start trzymaj swobodnie."),
                        listOf(
                            s.dist(SimpleStepKind.RUN, metres - finishM, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
                            s.dist(SimpleStepKind.RUN, finishM, PaceZone.HALF, ctx.t("Fast finish, controlled", "Szybki finisz, pod kontrolą")),
                        ),
                    )
                }
                ctx.variant % 8 == 0 && phase == Phase.BUILD && (ctx.race == RaceDistance.HALF || ctx.race == RaceDistance.MARATHON) -> {
                    // Hotspots: short steady surges dropped into an easy run.
                    val n = max(3, min(6, floor(km / 3).toInt()))
                    Session(
                        WorkoutType.LONG,
                        ctx.t("$label long run with surges", "$label długi bieg z przyspieszeniami"),
                        ctx.t("Easy running with a 1-minute surge at half marathon effort every 9 minutes. The surges teach your legs to change gear; between them go back to fully easy.", "Spokojny bieg z 1-minutowym przyspieszeniem w wysiłku półmaratonu co 9 minut. Przyspieszenia uczą nóg zmiany biegu; pomiędzy nimi wracaj do w pełni spokojnego tempa."),
                        listOf(
                            s.time(SimpleStepKind.RUN, 900.0, PaceZone.EASY, ctx.t("Easy", "Spokojnie")),
                            RepeatStep(n, listOf(s.time(SimpleStepKind.RUN, 60.0, PaceZone.HALF, ctx.t("Surge, steady", "Przyspieszenie, równo")), s.time(SimpleStepKind.RUN, 540.0, PaceZone.EASY, ctx.t("Easy", "Spokojnie")))),
                        ),
                    )
                }
                else -> plain
            }
            else -> plain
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
            val recovery = if (prev != null) min(RECOVERY_WEEKS.getValue(prev.distance).size, to - from) else 0
            blocks += Block(target, from, to, blockPhases(to - from + 1, target, recovery, prev != null))
        }
        return blocks
    }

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
     * instead of starting again from a low base.
     */
    private fun weeklyVolumes(p: Profile, blocks: List<Block>): List<WeekVolume> {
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
                        val deload = loading % 4 == 3
                        val intoRamp = loading - (loadingWeeks - ramp)
                        val ceiling = if (intoRamp <= 0 || ramp <= 2) base
                        else base + (peak - base) * min(1.0, intoRamp.toDouble() / (ramp - 2))
                        if (!deload && loading > 0) level = max(level, min(level * 1.1, ceiling))
                        out += WeekVolume(if (deload) level * 0.8 else level, deload)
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
            for (d in candidates) {
                if (d in chosen) continue
                // Rest from every hard day first; on a tie, prefer distance from other quality sessions
                // over distance from the long run, since back-to-back sessions are the harder combination.
                val fromQuality = (chosen.map { gap(d, it) } + 7).min()
                val score = min(gap(d, longDay), fromQuality) * 10 + fromQuality
                if (score > bestScore) {
                    best = d
                    bestScore = score
                }
            }
            if (best == null) break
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
        val repM = if (race.distance == RaceDistance.HALF || race.distance == RaceDistance.MARATHON) 2000.0 else 1000.0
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
        val qualityDays: List<Weekday>,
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
    )

    private fun km(s: Session, paces: Paces) = measureSteps(s.steps, paces).metres / 1000

    /**
     * Fills the remaining run days with easy runs so the week roughly reaches its target. An easy run
     * stays well short of the long run (and at most 14 km): with few run days the week then falls
     * short of its target rather than turning easy days into extra long runs.
     */
    private fun fillEasy(
        sessions: LinkedHashMap<Weekday, Session>,
        w: WeekContext,
        days: List<Weekday>,
        finisher: Finisher? = null,
        capKm: Double = min(14.0, w.longKm * 0.6),
    ) {
        val used = sessions.values.sumOf { km(it, w.ctx.paces) }
        // Run days are days the runner *can* run. When the week's volume is already spent, extra days
        // stay as rest; a week keeps at least four runs, or every available day if there are fewer.
        // Rest goes first to the day after a hard session.
        val budgetDays = floor(max(0.0, w.targetKm - used) / w.minEasyKm).toInt()
        val keep = min(days.size, max(budgetDays, 4 - sessions.size))
        val hardDays = sessions.filterValues { it.type != WorkoutType.EASY }.keys
        fun afterHard(d: Weekday) = (d + 6) % 7 in hardDays
        val kept = days.sortedBy { if (afterHard(it)) 1 else 0 }.jsTake(keep).sortedBy { days.indexOf(it) }
        val each = min(max(w.minEasyKm, capKm), max(w.minEasyKm, (w.targetKm - used) / max(1, kept.size)))
        kept.forEachIndexed { i, d -> sessions[d] = easyRun(each, w.ctx, if (i == 0) finisher else null) }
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
        sessions[w.longRunDay] = longRun(w.longKm, w.phase, w.ctx)
        val quality = (if (w.timeTrial) listOf(timeTrial(w.ctx)) else qualitySessions(w.phase, w.ctx))
            .take(min(if (w.deload) 1 else Int.MAX_VALUE, w.qualityDays.size))
        quality.forEachIndexed { i, q -> sessions[w.qualityDays[i]] = q }
        fillEasy(sessions, w, w.runDays.filter { it !in sessions }, if (w.phase == Phase.BASE) Finisher.HILL_SPRINTS else Finisher.STRIDES)
        return sessions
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
        val volumes = weeklyVolumes(profile, blocks)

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
        val minEasyKm = if (profile.level == Level.BEGINNER) 3.0 else 5.0
        val raceByWeek = races.associateBy { Dates.mondayOf(it.date) }

        val weeks = mutableListOf<PlanWeek>()
        val workouts = mutableListOf<Workout>()
        var prevLong = max(profile.longestRecentRunKm, 5.0)
        var lastTrialWeek = -100

        blocks.forEachIndexed { k, block ->
            val longCap = LONG_RUN_CAP_KM.getValue(block.target.distance) *
                (if (profile.level == Level.BEGINNER && block.target.distance == RaceDistance.MARATHON) 0.94 else 1.0)
            val blockPeakKm = volumes.subList(block.from, block.to + 1).maxOf { it.km }
            if (k > 0) prevLong = min(prevLong * 0.85, longCap)
            block.phases.forEachIndexed { i, phase ->
                val w = block.from + i
                val start = Dates.addDays(firstMonday, w * 7)
                // Time off: drop blocked days and lay the week out on the days that are left. The long
                // run keeps its day when free, otherwise moves to the latest free day.
                val allRunDays = runDaysFor(w)
                val qualityCount = if (profile.level == Level.BEGINNER || allRunDays.size < 4) 1 else 2
                val resumeFrom = opts.resumeFrom
                val resumeWeek = resumeFrom != null && resumeFrom > start && Dates.mondayOf(resumeFrom) == start
                // Days free of time off set the week's volume; a resumed week then only uses the days still ahead.
                val freeDays = allRunDays.filter { !isTimeOff(profile, Dates.addDays(start, it)) }
                val runDays = if (resumeWeek) freeDays.filter { Dates.addDays(start, it) >= resumeFrom!! } else freeDays
                val blockedDays = allRunDays.size - freeDays.size
                val longRunDay = if (profile.longRunDay in runDays) profile.longRunDay else runDays.lastOrNull() ?: profile.longRunDay
                val qualityDays = pickQualityDays(runDays, longRunDay, min(qualityCount, max(0, runDays.size - 2)))
                // Coming back from a week or more off: only easy running, and less of it.
                val returning = runDays.any { isReturnDay(profile, Dates.addDays(start, it)) }
                val (plannedKm, plannedDeload) = volumes[w]
                val deload = plannedDeload || returning
                // Fewer run days than usual (alternate weeks) means a little less volume; time off removes its share.
                val dayFactor = (freeDays.size.toDouble() / allRunDays.size) * min(1.0, (allRunDays.size + 1).toDouble() / (usualDays + 1))
                val targetKm = roundTo(plannedKm * dayFactor * (if (returning && !plannedDeload) 0.8 else 1.0), 1.0)
                val fitness = fitnessAt(w)
                weeks += PlanWeek(w, start, phase, deload, targetKm, block.target.id, fitness?.first, fitness?.second)
                val weekPaces = pacesFor(w, goalOf(block.target))

                val phaseStart = block.phases.indexOf(phase)
                val phaseLen = block.phases.count { it == phase }
                val ctx = SessionContext(
                    paces = weekPaces,
                    race = block.target.distance,
                    level = profile.level,
                    progress = if (phaseLen > 1) (i - phaseStart).toDouble() / (phaseLen - 1) else 1.0,
                    variant = w,
                    weeksToRace = block.to - w,
                    lang = opts.lang,
                )

                // Long run: grows by up to 1.5 km a loading week toward the race cap, never above half the week.
                val longKm: Double
                if (phase == Phase.RECOVERY) {
                    longKm = max(minEasyKm, prevLong * 0.6)
                } else if (phase == Phase.TAPER) {
                    longKm = max(minEasyKm, prevLong * targetKm / blockPeakKm)
                } else if (deload || blockedDays > 0) {
                    longKm = prevLong * (if (deload) 0.8 else 1.0)
                } else {
                    longKm = min(longCap, max(prevLong, min(prevLong + 1.5, targetKm * 0.5)))
                    prevLong = longKm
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
                val timeTrial = opts.timeTrials && plannedDeload && !returning && !resumeWeek && race == null && phase == Phase.BUILD &&
                    qualityDays.isNotEmpty() && ctx.weeksToRace >= 4 && w - lastTrialWeek >= 7
                if (timeTrial) lastTrialWeek = w
                val wc = WeekContext(runDays, longRunDay, qualityDays, minEasyKm, ctx, sessionKm, phase, deload, if (returning) longKm * 0.7 else longKm, returning, timeTrial)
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
        return Plan(opts.now().toString(), profile, paces, weeks, sorted, supportSessions = support)
    }

    /** Recomputes distance and duration after a workout's steps were edited. */
    fun remeasure(workout: Workout, paces: Paces): Workout {
        val m = measureSteps(workout.steps, paces)
        return workout.copy(plannedKm = jsRound(m.metres / 100) / 10, estDurationSec = jsRound(m.seconds))
    }
}
