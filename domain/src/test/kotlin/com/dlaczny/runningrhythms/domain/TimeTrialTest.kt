package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TimeTrialTest {
    private val october = Race("oct", "Marathon", "2027-10-17", RaceDistance.MARATHON, 14400.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(october), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )

    @Test
    fun `time trials sit in lighter weeks, spaced out, and can be switched off`() {
        val plan = Generator.generatePlan(profile)
        val trials = plan.workouts.filter { it.type == WorkoutType.TIME_TRIAL }
        assertTrue(trials.isNotEmpty(), "a long block gets a time trial")
        val deloadStarts = plan.weeks.filter { it.deload }.map { it.start }.toSet()
        assertTrue(trials.all { Dates.mondayOf(it.date) in deloadStarts })
        trials.zipWithNext().forEach { (a, b) -> assertTrue(Dates.daysBetween(a.date, b.date) >= 49) }
        assertEquals(5000.0, (trials.first().steps[1] as SimpleStep).distanceM)
        assertTrue(trials.all { it.plannedKm > 7.0 })
        val off = Generator.generatePlan(profile, GenerateOptions(timeTrials = false))
        assertTrue(off.workouts.none { it.type == WorkoutType.TIME_TRIAL })
    }

    @Test
    fun `marathon plans get the new long run variants`() {
        val titles = Generator.generatePlan(profile).workouts.filter { it.type == WorkoutType.LONG }.map { it.title }
        assertTrue(titles.any { "fast finish" in it }, "$titles")
        assertTrue(titles.any { "surges" in it }, "$titles")
    }
}
