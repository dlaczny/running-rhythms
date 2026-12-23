package com.dlaczny.runningrhythms.domain

/**
 * Helpers for a first plan made by someone with no races booked and maybe no Garmin: a goal
 * distance some weeks away stands in for a race, and a level stands in for a recent result.
 */
object Onboarding {
    /** How far ahead a goal for [distance] is put by default, in weeks. */
    fun suggestedWeeks(distance: RaceDistance): Int = when (distance) {
        RaceDistance.FIVE_K -> 8
        RaceDistance.TEN_K -> 10
        RaceDistance.HALF -> 14
        RaceDistance.MARATHON -> 18
    }

    /** The fewest and most weeks a goal may be set ahead. */
    val WEEKS_RANGE = 4..52

    /**
     * A target race on the Sunday [weeks] weeks after the week of [today], standing in for a real start.
     * It is a normal race in the list: the runner can rename it, move it or replace it with a real one.
     */
    fun goalRace(distance: RaceDistance, weeks: Int, today: IsoDate, id: String, name: String?, goalTimeSec: Double? = null): Race {
        require(weeks in WEEKS_RANGE) { "weeks must be ${WEEKS_RANGE.first}–${WEEKS_RANGE.last}" }
        val sunday = Dates.addDays(Dates.mondayOf(today), 7 * (weeks - 1) + 6)
        return Race(id, name, sunday, distance, goalTimeSec, RacePriority.A)
    }

    /**
     * A cautious 5K time for a runner who has no recent result and no watch to ask. The plan's
     * paces start here and the runner can correct them later in the settings.
     */
    fun estimatedResult(level: Level): RecentRace = RecentRace(
        5.0,
        when (level) {
            Level.BEGINNER -> 35 * 60.0
            Level.INTERMEDIATE -> 27 * 60.0 + 30
            Level.ADVANCED -> 22 * 60.0
        },
    )
}
