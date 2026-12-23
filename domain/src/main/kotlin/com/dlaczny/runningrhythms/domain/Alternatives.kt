package com.dlaczny.runningrhythms.domain

import kotlin.math.max
import kotlin.math.min

/** What an alternative changes: the same session in less time, or a different session with a similar stimulus. */
enum class AlternativeKind { SHORTER, SIMILAR }

/**
 * One way to replace a planned workout. [workout] is the workout as it would be after the swap:
 * same id and date, new type, title, steps, distance and time.
 */
data class Alternative(
    /** Stable for a given workout ("shorter-1", "similar-1"): the app and the AI pick by it. */
    val id: String,
    val kind: AlternativeKind,
    /** Short label for the button, e.g. "Shorter: about 30 min". */
    val label: String,
    val workout: Workout,
)

/** What may be done to a workout in place of itself. [replaceAllowed] is false for long runs and races. */
data class AlternativeOptions(val replaceAllowed: Boolean, val alternatives: List<Alternative>, val note: String? = null)

/**
 * Alternatives for a planned workout, for days when the plan does not fit the day: less time, or
 * no hill. Every alternative is built from the workout itself and the plan's paces, so zones and
 * paces stay the runner's own.
 *
 * - easy: shorter easy runs.
 * - tempo, intervals, hills, fartlek, progression: a shorter version that keeps the core of the
 *   session, plus a substitute with a similar stimulus (cruise intervals, flat intervals, fartlek…).
 * - long run: no substitutes, only a shorter run (moving it to another day is a plain move).
 * - race: nothing.
 */
object Alternatives {
    private const val MAX = 3
    private const val MIN_EASY_MIN = 15

    /** True when [w] is the week's long run: a long run, or the progression run that stands in for it. */
    fun isLongRun(w: Workout, longRunDay: Weekday?): Boolean =
        w.type == WorkoutType.LONG ||
            (w.type == WorkoutType.PROGRESSION && longRunDay != null && Dates.weekday(w.date) == longRunDay)

    fun options(w: Workout, paces: Paces, longRunDay: Weekday? = null, lang: Lang = Lang.EN): AlternativeOptions {
        if (w.raceId != null || w.type == WorkoutType.RACE) {
            return AlternativeOptions(false, emptyList(), txt(lang, "A race has no substitutes.", "Start nie ma zamienników."))
        }
        if (isLongRun(w, longRunDay)) {
            return AlternativeOptions(
                false, shortenLong(w, paces, lang),
                txt(lang, "A long run has no substitutes: you can only shorten it or move it to another day.", "Długi bieg nie ma zamienników: możesz go tylko skrócić albo przenieść na inny dzień."),
            )
        }
        val list = Builder(w, paces, lang).alternatives().take(MAX)
        return AlternativeOptions(true, list, if (list.isEmpty()) txt(lang, "This workout is already short and has no sensible substitutes.", "Ten trening jest już krótki i nie ma sensownych zamienników.") else null)
    }

    /** Looks an alternative up by id, or null when this workout has no such one. */
    fun find(w: Workout, paces: Paces, id: String, longRunDay: Weekday? = null, lang: Lang = Lang.EN): Alternative? =
        options(w, paces, longRunDay, lang).alternatives.firstOrNull { it.id == id }

    // ---------- long run ----------

    private fun shortenLong(w: Workout, paces: Paces, lang: Lang): List<Alternative> {
        val out = mutableListOf<Alternative>()
        var last = w.plannedKm
        for ((i, f) in listOf(0.8, 0.6).withIndex()) {
            val steps = w.steps.map { scaleStep(it, f, minM = 500.0, minSec = 60.0, repeatMin = 1) }
            val short = retitleKm(Generator.remeasure(w.copy(steps = steps, description = shortDescription(w, lang)), paces), w)
            if (short.plannedKm < 5.0 || short.plannedKm > last - 1.0) continue
            last = short.plannedKm
            out += Alternative("shorter-${i + 1}", AlternativeKind.SHORTER, txt(lang, "Shorten to ${km(short.plannedKm)} km", "Skróć do ${km(short.plannedKm)} km"), short)
        }
        return out
    }

    private fun shortDescription(w: Workout, lang: Lang) =
        txt(lang, "A shortened version of the planned run: same structure over fewer kilometres. ${w.description}", "Skrócona wersja zaplanowanego biegu: ta sama struktura na mniejszej liczbie kilometrów. ${w.description}")

    private fun retitleKm(short: Workout, original: Workout): Workout {
        val label = "${fmt(roundTo(short.plannedKm, 0.5))} km"
        val title = original.title.replace(Regex("^[0-9.]+ ?km"), label)
        return short.copy(title = title)
    }

    private fun km(x: Double) = fmt(roundTo(x, 0.5))

    // ---------- scaling steps ----------

    /** Scales one step by [f]; repeats keep their shape and lose repetitions, never below [repeatMin]. */
    private fun scaleStep(s: Step, f: Double, minM: Double, minSec: Double, repeatMin: Int): Step = when (s) {
        is RepeatStep -> s.copy(times = max(repeatMin, min(s.times, jsRound(s.times * f).toInt())), steps = s.steps)
        is SimpleStep -> scaleSimple(s, f, minM, minSec)
    }

    private fun scaleSimple(s: SimpleStep, f: Double, minM: Double, minSec: Double): SimpleStep = when {
        s.kind == SimpleStepKind.REST -> s
        s.distanceM != null -> s.copy(distanceM = max(min(s.distanceM, minM), roundTo(s.distanceM * f, 100.0)))
        s.timeSec != null -> s.copy(timeSec = max(min(s.timeSec, minSec), roundTo(s.timeSec * f, 10.0)))
        else -> s
    }

    // ---------- the rest ----------

    private class Builder(val w: Workout, val paces: Paces, val lang: Lang) {
        fun t(en: String, pl: String) = txt(lang, en, pl)

        val minutes = w.estDurationSec / 60
        val flat = w.steps.flatMap { expand(it) }
        val hard = flat.filter { it.kind == SimpleStepKind.RUN && it.zone != null && it.zone != PaceZone.EASY }
        val hardSec = Generator.measureSteps(hard, paces).seconds
        val warm = (w.steps.firstOrNull() as? SimpleStep)?.takeIf { it.kind == SimpleStepKind.WARMUP }
        val cool = (w.steps.lastOrNull() as? SimpleStep)?.takeIf { it.kind == SimpleStepKind.COOLDOWN }

        fun expand(s: Step): List<SimpleStep> = when (s) {
            is SimpleStep -> listOf(s)
            is RepeatStep -> List(s.times) { s.steps }.flatten()
        }

        fun step(kind: SimpleStepKind, zone: PaceZone, sec: Double, note: String) =
            SimpleStep(kind, timeSec = sec, zone = zone, pace = paces.getValue(zone), note = note)

        fun dist(kind: SimpleStepKind, zone: PaceZone, m: Double, note: String) =
            SimpleStep(kind, distanceM = m, zone = zone, pace = paces.getValue(zone), note = note)

        fun wrap(inner: List<Step>): List<Step> =
            listOf(warm ?: dist(SimpleStepKind.WARMUP, PaceZone.EASY, 2000.0, t("Easy effort, conversational", "Spokojny wysiłek, można rozmawiać"))) + inner +
                (cool ?: dist(SimpleStepKind.COOLDOWN, PaceZone.EASY, 1500.0, t("Easy jog to finish", "Wolny trucht na koniec")))

        fun build(type: WorkoutType, title: String, description: String, steps: List<Step>) =
            Generator.remeasure(w.copy(type = type, title = title, description = description, steps = steps, eased = null), paces)

        fun alt(id: String, kind: AlternativeKind, label: String, workout: Workout) = Alternative(id, kind, label, workout)

        fun alternatives(): List<Alternative> = when (w.type) {
            WorkoutType.EASY -> easyShorter()
            WorkoutType.TEMPO -> listOfNotNull(core(0.75, 1), cruise(), core(0.55, 2)).distinctFor()
            WorkoutType.INTERVALS -> listOfNotNull(core(0.75, 1), fartlek(), core(0.55, 2)).distinctFor()
            WorkoutType.HILLS -> listOfNotNull(core(0.75, 1), flatIntervals(), fartlek()).distinctFor()
            WorkoutType.FARTLEK -> listOfNotNull(core(0.75, 1), shortReps(), core(0.55, 2)).distinctFor()
            WorkoutType.PROGRESSION -> listOfNotNull(core(0.75, 1), easyStrides(), core(0.55, 2)).distinctFor()
            else -> listOfNotNull(core(0.75, 1), core(0.55, 2)).distinctFor()
        }

        /** Drops alternatives that are the workout itself, or the same as one before. */
        fun List<Alternative>.distinctFor(): List<Alternative> {
            val seen = mutableListOf<List<Step>>(w.steps)
            return filter { a -> (a.workout.steps !in seen).also { if (it) seen += a.workout.steps } }
        }

        // -- shorter --

        /** Easy run scaled to about [target] minutes; strides and other finishers stay. */
        fun easyTo(target: Int, index: Int): Alternative? {
            val body = w.steps.filter { it is SimpleStep && it.kind == SimpleStepKind.RUN }
            val bodySec = Generator.measureSteps(body, paces).seconds
            if (bodySec <= 0) return null
            val fixedSec = w.estDurationSec - bodySec
            val f = (target * 60.0 - fixedSec) / bodySec
            if (f < 0.2 || f > 0.95) return null
            val steps = w.steps.map { if (it is SimpleStep && it.kind == SimpleStepKind.RUN) scaleSimple(it, f, 2000.0, 600.0) else it }
            val strides = w.steps.any { it is RepeatStep }
            val m = Generator.measureSteps(steps, paces)
            val km = fmt(roundTo(m.metres / 1000, 0.5))
            val hills = w.title.contains("pod górę", true) || w.title.contains("hill sprint", true)
            val title = t("$km km easy run", "$km km spokojny bieg") +
                if (strides) " + " + (if (hills) t("hill sprints", "sprinty pod górę") else t("strides", "przebieżki")) else ""
            val s = build(WorkoutType.EASY, title, t("A shorter easy run for a day with less time: same easy pace, fewer kilometres.", "Krótszy spokojny bieg na dzień z mniejszą ilością czasu: to samo spokojne tempo, mniej kilometrów."), steps)
            if (s.estDurationSec / 60 > minutes - 4) return null
            return alt("shorter-$index", AlternativeKind.SHORTER, t("Shorter: about ${(s.estDurationSec / 60).toInt()} min", "Krótszy: ok. ${(s.estDurationSec / 60).toInt()} min"), s)
        }

        fun easyShorter(): List<Alternative> {
            val targets = listOf(roundTo(minutes * 0.7, 5.0).toInt(), 30, 20).filter { it >= MIN_EASY_MIN && it <= minutes - 5 }.distinct()
            val out = mutableListOf<Alternative>()
            for (t in targets) {
                val a = easyTo(t, out.size + 1) ?: continue
                if (out.none { kotlin.math.abs(it.workout.estDurationSec - a.workout.estDurationSec) < 240 }) out += a
            }
            return out
        }

        /** The same session with fewer reps and a shorter warm-up and cool-down. */
        fun core(f: Double, index: Int): Alternative? {
            val steps = w.steps.map { s ->
                when {
                    s is SimpleStep && (s.kind == SimpleStepKind.WARMUP || s.kind == SimpleStepKind.COOLDOWN) -> scaleSimple(s, f, 1000.0, 300.0)
                    s is SimpleStep && s.kind == SimpleStepKind.RUN -> scaleSimple(s, f, 2000.0, 600.0)
                    s is RepeatStep -> s.copy(times = if (s.times <= 2) s.times else max(2, jsRound(s.times * f).toInt()))
                    else -> s
                }
            }
            val named = coreTitle(steps)
            val built = build(w.type, named ?: w.title, t("Shorter version of “${w.title}”: same intensity and paces, fewer reps and a shorter warm-up and cool-down.", "Krótsza wersja treningu «${w.title}»: ta sama intensywność i tempa, mniej powtórzeń oraz krótsze rozgrzewka i schłodzenie."), steps)
            val s = if (named == null) retitleKm(built, w) else built
            if (s.estDurationSec / 60 > minutes - 5 || s.estDurationSec / 60 < 12) return null
            return alt("shorter-$index", AlternativeKind.SHORTER, t("Shorter: about ${(s.estDurationSec / 60).toInt()} min", "Krótszy: ok. ${(s.estDurationSec / 60).toInt()} min"), s)
        }

        fun coreTitle(steps: List<Step>): String? {
            val rep = steps.filterIsInstance<RepeatStep>().firstOrNull()
            val inner = rep?.steps?.firstOrNull { it.kind == SimpleStepKind.RUN }
            fun size(s: SimpleStep): String? = when {
                s.distanceM != null -> if (s.distanceM >= 1000) "${fmt(s.distanceM / 1000)} km" else "${fmt(s.distanceM)} m"
                s.timeSec != null -> if (s.timeSec >= 120 && s.timeSec % 60 == 0.0) "${(s.timeSec / 60).toInt()} min" else "${fmt(s.timeSec)} s"
                else -> null
            }
            val label = when (w.type) {
                WorkoutType.TEMPO -> "tempo"
                WorkoutType.INTERVALS -> t("intervals", "interwały")
                WorkoutType.HILLS -> t("hills", "podbiegi")
                WorkoutType.FARTLEK -> "fartlek"
                else -> return null
            }
            if (rep != null && inner != null) return size(inner)?.let { "${rep.times}×$it $label" }
            val block = steps.filterIsInstance<SimpleStep>().firstOrNull { it.kind == SimpleStepKind.RUN && it.zone != PaceZone.EASY } ?: return null
            return if (w.type == WorkoutType.TEMPO) size(block)?.let { "$it $label" } else null
        }

        // -- similar stimulus --

        val coreStep: SimpleStep? = hard.firstOrNull()

        /** Threshold work in a few reps with a short jog, in place of one tempo block. */
        fun cruise(): Alternative? {
            val core = coreStep ?: return null
            if (hardSec < 600) return null
            val reps = when { hardSec >= 2100 -> 4; hardSec >= 1080 -> 3; else -> 2 }
            val repMin = max(3, jsRound(hardSec / 60 / reps).toInt())
            val steps = wrap(
                listOf(
                    RepeatStep(
                        reps,
                        listOf(
                            core.copy(distanceM = null, timeSec = repMin * 60.0, untilLap = null, note = t("Comfortably hard", "Wygodnie mocno")),
                            step(SimpleStepKind.RECOVERY, PaceZone.EASY, 60.0, t("Short jog", "Krótki trucht")),
                        ),
                    ),
                ),
            )
            val s = build(
                WorkoutType.TEMPO, t("Cruise intervals $reps×$repMin min", "Tempo w odcinkach $reps×$repMin min"),
                t("Substitute for “${w.title}”: the same threshold work split into $reps reps of $repMin min with a one-minute jog. Easier to sustain when your legs or the route aren't ideal.", "Zamiennik treningu «${w.title}»: ta sama praca progowa podzielona na $reps odcinki po $repMin min z minutowym truchtem. Łatwiej utrzymać, gdy nogi albo trasa nie są idealne."),
                steps,
            )
            return alt("similar-1", AlternativeKind.SIMILAR, t("Similar: cruise intervals $reps×$repMin min", "Podobny: tempo w odcinkach $reps×$repMin min"), s)
        }

        /** Unstructured hard-and-easy running with about the same time at effort. */
        fun fartlek(): Alternative? {
            if (hardSec < 240) return null
            val k = (jsRound(hardSec / 240).toInt()).coerceIn(2, 8)
            val steps = wrap(
                listOf(
                    RepeatStep(
                        k,
                        listOf(
                            step(SimpleStepKind.RUN, PaceZone.THRESHOLD, 180.0, t("Hard, by feel", "Mocno, na czucie")),
                            step(SimpleStepKind.RECOVERY, PaceZone.EASY, 120.0, t("Easy jog", "Spokojny trucht")),
                            step(SimpleStepKind.RUN, PaceZone.INTERVAL, 60.0, t("Fast, relaxed", "Szybko, swobodnie")),
                            step(SimpleStepKind.RECOVERY, PaceZone.EASY, 60.0, t("Easy jog", "Spokojny trucht")),
                        ),
                    ),
                ),
            )
            val s = build(
                WorkoutType.FARTLEK, "Fartlek $k×(3+1 min)",
                t("Substitute for “${w.title}”: roughly the same time at effort, as a mix of 3 min hard and 1 min fast, by feel. No hill or track needed.", "Zamiennik treningu «${w.title}»: mniej więcej tyle samo czasu na wysiłku, w formie mieszanki 3 min mocno i 1 min szybko, na czucie. Nie potrzeba podbiegu ani bieżni."),
                steps,
            )
            return alt("similar-${if (w.type == WorkoutType.HILLS) 2 else 1}", AlternativeKind.SIMILAR, t("Similar: fartlek $k×(3+1 min)", "Podobny: fartlek $k×(3+1 min)"), s)
        }

        /** Hill reps as short fast reps on the flat. */
        fun flatIntervals(): Alternative? {
            if (hard.size < 2) return null
            val n = hard.size.coerceIn(4, 12)
            val steps = wrap(
                listOf(
                    RepeatStep(
                        n,
                        listOf(
                            step(SimpleStepKind.RUN, PaceZone.INTERVAL, 60.0, t("Hard and even, same effort as uphill", "Mocno i równo, taki sam wysiłek jak pod górę")),
                            step(SimpleStepKind.RECOVERY, PaceZone.EASY, 90.0, t("Easy jog", "Spokojny trucht")),
                        ),
                    ),
                ),
            )
            val s = build(
                WorkoutType.INTERVALS, t("$n×60 s flat intervals", "$n×60 s interwały na płaskim"),
                t("Substitute for “${w.title}” when there's no hill: the same number of hard reps, run on the flat at the same effort.", "Zamiennik treningu «${w.title}», gdy nie ma podbiegu: tyle samo mocnych odcinków, biegniętych po płaskim z tym samym wysiłkiem."),
                steps,
            )
            return alt("similar-1", AlternativeKind.SIMILAR, t("Similar: $n×60 s on the flat", "Podobny: $n×60 s na płaskim"), s)
        }

        /** Fartlek as even short intervals. */
        fun shortReps(): Alternative? {
            if (hardSec < 360) return null
            val n = jsRound(hardSec / 120).toInt().coerceIn(3, 10)
            val steps = wrap(
                listOf(
                    RepeatStep(
                        n,
                        listOf(
                            step(SimpleStepKind.RUN, PaceZone.INTERVAL, 120.0, t("Hard, even", "Mocno, równo")),
                            step(SimpleStepKind.RECOVERY, PaceZone.EASY, 120.0, t("Easy jog", "Spokojny trucht")),
                        ),
                    ),
                ),
            )
            val s = build(
                WorkoutType.INTERVALS, t("$n×2 min intervals", "$n×2 min interwały"),
                t("Substitute for “${w.title}”: the same time at effort as even 2-min reps with 2 min of jogging.", "Zamiennik treningu «${w.title}»: ten sam czas na wysiłku jako równe odcinki po 2 min z 2 min truchtu."),
                steps,
            )
            return alt("similar-1", AlternativeKind.SIMILAR, t("Similar: $n×2 min", "Podobny: $n×2 min"), s)
        }

        /** A progression run as an easy run with strides: the aerobic work without the hard finish. */
        fun easyStrides(): Alternative? {
            val metres = roundTo(w.plannedKm * 1000, 500.0)
            if (metres < 3000) return null
            val steps = listOf<Step>(
                dist(SimpleStepKind.RUN, PaceZone.EASY, metres, t("Easy, conversational", "Spokojnie, można rozmawiać")),
                RepeatStep(
                    4,
                    listOf(
                        step(SimpleStepKind.RUN, PaceZone.REP, 20.0, t("Stride: smooth and fast", "Przebieżka: płynnie i szybko")),
                        SimpleStep(SimpleStepKind.REST, timeSec = 40.0, note = t("Walk back", "Marsz z powrotem")),
                    ),
                ),
            )
            val s = build(
                WorkoutType.EASY, t("${fmt(roundTo(metres / 1000, 0.5))} km easy run + strides", "${fmt(roundTo(metres / 1000, 0.5))} km spokojny bieg + przebieżki"),
                t("Substitute for “${w.title}”: the same distance at an easy pace with four relaxed strides, when you don't want a hard finish.", "Zamiennik treningu «${w.title}»: ten sam dystans w spokojnym tempie z czterema swobodnymi przebieżkami, gdy nie chcesz mocnego finiszu."),
                steps,
            )
            return alt("similar-1", AlternativeKind.SIMILAR, t("Similar: easy + strides", "Podobny: spokojny + przebieżki"), s)
        }
    }
}
