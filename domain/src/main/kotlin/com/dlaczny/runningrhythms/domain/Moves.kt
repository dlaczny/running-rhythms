package com.dlaczny.runningrhythms.domain

/** Puts the runner's changes back into a newly generated plan. */
internal object Moves {
    /** The new [workouts], and the changes that were [kept] in them. */
    data class Result(val workouts: List<Workout>, val kept: List<Workout>)

    /**
     * [changes] into [fresh], the generated workouts from [resume] on. A swapped or edited workout stays as it is on
     * its day. One that was only moved is made anew (so it has the new paces) and moved the same way. A move is
     * dropped when the new plan has nothing to move, or when its day is now taken by a race or time off.
     */
    fun apply(fresh: List<Workout>, changes: List<Workout>, resume: IsoDate, done: Set<IsoDate>, timeOff: List<TimeOff>): Result {
        // A missed workout moved ahead has no counterpart in the new plan either.
        val (asIs, moved) = changes.partition { it.manual || it.movedFrom!! < resume }
        val held = asIs.map { it.date }.toSet()
        fun blocked(d: IsoDate) = d in held || d in done || timeOff.any { d >= it.from && d <= it.to } || fresh.any { it.date == d && it.raceId != null }

        val replay = moved.mapNotNull { m ->
            fresh.firstOrNull { it.date == m.movedFrom && it.raceId == null }?.takeIf { !blocked(m.date) }?.let { it to m.date }
        }
        val sources = replay.map { it.first.id }.toSet()
        val targets = replay.map { it.second }.toSet()
        // What a kept workout replaces: the new one on its day, and the one it was made from on its old day.
        val replaced = held + asIs.mapNotNull { it.movedFrom }
        val rest = fresh.filter { it.id !in sources && (it.raceId != null || it.date !in replaced) }.map { w ->
            // A new workout on a day something moves to goes the other way, if that day is free now.
            val from = replay.firstOrNull { it.second == w.date }?.first?.date
            if (from != null && from !in targets && from !in held) w.movedTo(from) else w
        }
        val again = replay.map { (w, day) -> w.movedTo(day) }
        return Result(asIs + again + rest, asIs + again)
    }
}
