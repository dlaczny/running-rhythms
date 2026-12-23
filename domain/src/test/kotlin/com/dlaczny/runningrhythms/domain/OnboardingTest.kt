package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OnboardingTest {
    @Test fun goalRaceIsASundayAheadOfToday() {
        val r = Onboarding.goalRace(RaceDistance.TEN_K, 10, "2026-12-23", "g", "Goal")
        assertEquals(6, Dates.weekday(r.date))
        assertEquals(RacePriority.A, r.priority)
        assertEquals(10, (Dates.daysBetween("2026-12-21", r.date) + 1) / 7)
    }

    @Test fun goalRaceRejectsAbsurdWeeks() {
        assertThrows<IllegalArgumentException> { Onboarding.goalRace(RaceDistance.HALF, 1, "2026-12-23", "g", null) }
    }

    @Test fun levelsGiveSlowerToFasterResults() {
        val t = Level.entries.map { Onboarding.estimatedResult(it).timeSec }
        assertTrue(t[0] > t[1] && t[1] > t[2])
    }

    @Test fun planBuildsFromNothingButAGoalAndALevel() {
        val goal = Onboarding.goalRace(RaceDistance.TEN_K, Onboarding.suggestedWeeks(RaceDistance.TEN_K), "2026-12-21", "g", null)
        val profile = Profile(
            name = "", races = listOf(goal), recentRace = Onboarding.estimatedResult(Level.BEGINNER), currentWeeklyKm = 10.0,
            longestRecentRunKm = 5.0, runDays = listOf(1, 3, 6), longRunDay = 6, level = Level.BEGINNER, startDate = "2026-12-21",
        )
        val plan = Generator.generatePlan(profile.copy(paceState = PaceStates.fromRecentRace(profile.recentRace)))
        assertTrue(plan.workouts.isNotEmpty())
    }
}
