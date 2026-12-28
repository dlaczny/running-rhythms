package com.dlaczny.runningrhythms.domain

/** What a replan did: the new plan, and the races that are too far out to fit in it yet. */
data class ReplanResult(val plan: Plan, val outside: List<Race>, val keptManual: List<Workout> = emptyList())

/**
 * Rebuilds the plan from a list of races while keeping what already happened. Days before [today]
 * (and any completed workout) stay as they were; from today on the plan is generated anew.
 *
 * The new plan keeps the old plan's first week when it can, so blocks, volume and expected fitness
 * continue where they were. When that would make the plan longer than [Generator.MAX_WEEKS], it
 * starts again this week from the fitness the old plan expected now.
 */
object Replan {

    /** Upcoming workouts changed by hand (swapped, edited or moved) that a replan would otherwise overwrite. */
    fun manualChanges(old: Plan?, today: IsoDate): List<Workout> =
        old?.workouts.orEmpty().filter { (it.manual || it.movedFrom != null) && it.date >= today && it.completedActivityId == null && it.skipped == null && it.raceId == null }

    fun races(old: Plan?, races: List<Race>, today: IsoDate, restart: Boolean = false): Pair<List<Race>, List<Race>> {
        val start = startFor(old, races, today, restart)
        val first = Dates.mondayOf(start)
        val (inside, outside) = races.filter { it.date >= start }
            .partition { Dates.daysBetween(first, Dates.mondayOf(it.date)) / 7 + 1 <= Generator.MAX_WEEKS }
        return inside to outside
    }

    private fun startFor(old: Plan?, races: List<Race>, today: IsoDate, restart: Boolean = false): IsoDate {
        if (restart) return today
        val keep = old?.profile?.startDate ?: return today
        val nextRace = races.filter { it.date >= today }.minByOrNull { it.date } ?: return keep
        // Keep the old start while the nearest upcoming race still fits after it.
        return if (Dates.daysBetween(Dates.mondayOf(keep), Dates.mondayOf(nextRace.date)) / 7 + 1 <= Generator.MAX_WEEKS) keep else today
    }

    fun regenerate(
        old: Plan?,
        profile: Profile,
        races: List<Race>,
        today: IsoDate,
        activities: List<Activity>,
        opts: GenerateOptions = GenerateOptions(),
        /** Language of the generated workout texts. */
        lang: Lang = Lang.EN,
        /** False when [profile] carries a new fitness (a new current result) that must not be replaced. */
        carryFitness: Boolean = true,
        /** True keeps hand-made swaps, edits and moves; false lets the new plan overwrite them. */
        keepManual: Boolean = true,
        /** True starts the plan again today, at the volume in [profile] (see [PlanChecks]), instead of continuing the old plan's weeks. */
        restart: Boolean = false,
        /** Fitness moves (VDOT points per pace source) from accepted Pace Insights offers, applied to the new plan's start fitness. */
        paceShift: Map<PaceSource, Double> = emptyMap(),
        shiftBy: ChangeAuthor = ChangeAuthor.INSIGHTS,
        /** ISO instant recorded in the pace-state history. */
        at: String = java.time.Instant.now().toString(),
        shiftReason: String? = null,
    ): ReplanResult {
        if (races.none { it.date >= today }) throw PlanInputException("No upcoming race to plan for.")
        val start = startFor(old, races, today, restart)
        val (inside, outside) = races(old, races, today, restart)
        val fresh = start == today && old?.profile?.startDate != today
        // A fresh start carries the fitness the old plan expected for this week.
        val state = profile.paceState?.let { ps ->
            val week = old?.weeks?.lastOrNull { it.start <= today }
            if (carryFitness && fresh && week?.speedVdot != null && week.enduranceVdot != null) {
                ps.copy(speed = at(ps.speed, week.speedVdot), endurance = at(ps.endurance, week.enduranceVdot))
            } else ps
        }
        val shifted = try {
            if (state == null) state else paceShift.entries.fold(state) { st, (src, d) -> PaceStates.shiftVdot(st, src, d, shiftBy, at, shiftReason) }
        } catch (e: PaceStateException) {
            throw PlanInputException(e.message ?: "The new paces do not fit the other pace source.")
        }
        val p = profile.copy(races = inside, startDate = start, paceState = shifted)

        val doneToday = old?.workouts?.any { it.date == today && it.completedActivityId != null } == true
        val resume = if (doneToday) Dates.addDays(today, 1) else today
        val monday = Dates.mondayOf(resume)
        val done = activities.filter { it.date >= monday && it.date < resume }.map { DoneRun(it.date, it.distanceM / 1000) }
        val gen = Generator.generatePlan(p, opts.copy(lang = lang, resumeFrom = if (resume > start) resume else null, done = done))

        val kept = old?.workouts.orEmpty().filter { it.date < resume || it.completedActivityId != null }
        val keptDates = kept.filter { it.completedActivityId != null }.map { it.date }.toSet()
        val last = gen.workouts.maxOfOrNull { it.date } ?: resume
        val changes = if (keepManual) manualChanges(old, resume).filter { it.date !in keptDates && it.date <= last } else emptyList()
        val moved = Moves.apply(gen.workouts.filter { it.date >= resume && it.date !in keptDates }, changes, resume, keptDates, p.timeOff.orEmpty())
        // Notes belong to the day: a regenerated workout on a day that had a note keeps it.
        val notes = old?.workouts.orEmpty().filter { !it.note.isNullOrBlank() }.associate { it.date to it.note }
        val added = moved.workouts.map { w -> if (w.note == null && notes[w.date] != null) w.copy(note = notes[w.date]) else w }
        val merged = gen.copy(workouts = (kept + added).sortedBy { it.date }, sickDays = old?.sickDays, recovery = old?.recovery, supportSessions = Strength.merge(old, gen.supportSessions, resume))
        return ReplanResult(Recovery.apply(merged, today, lang).plan, outside, moved.kept)
    }
}

private fun at(b: Benchmark, vdot: Double) = b.copy(timeSec = jsRound(PaceMath.predictRaceTime(vdot, b.distance.metres)))
