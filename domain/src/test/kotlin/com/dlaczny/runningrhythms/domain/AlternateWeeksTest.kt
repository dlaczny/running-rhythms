package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A question: 4 run days one week, 3 the next. */
class AlternateWeeksTest {
    private val profile = Profile(
        name = "Runner",
        races = listOf(Race("h", null, "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)),
        recentRace = RecentRace(10.0, 3000.0), currentWeeklyKm = 30.0, longestRecentRunKm = 14.0,
        runDays = listOf(1, 3, 4, 6), altRunDays = listOf(1, 3, 6), longRunDay = 6,
        level = Level.INTERMEDIATE, startDate = "2026-12-21",
    )
    private val plan = Generator.generatePlan(profile, GenerateOptions(newId = { java.util.UUID.randomUUID().toString() }))

    private fun runDaysOf(week: Int): Int {
        val monday = Dates.addDays("2026-12-21", 7 * week)
        return plan.workouts.count { Dates.mondayOf(it.date) == monday }
    }

    @Test
    fun `weeks alternate between four and three runs`() {
        assertEquals(4, runDaysOf(0))
        assertEquals(3, runDaysOf(1))
        assertEquals(4, runDaysOf(2))
    }

    @Test
    fun `three-day weeks keep their long run like the four-day weeks`() {
        fun longWeeks(p: Plan) = p.workouts.filter { it.type == WorkoutType.LONG }.map { Dates.mondayOf(it.date) }.toSet()
        val same = Generator.generatePlan(profile.copy(altRunDays = null), GenerateOptions(newId = { java.util.UUID.randomUUID().toString() }))
        assertEquals(longWeeks(same), longWeeks(plan))
        val km = plan.weeks.zipWithNext().filter { (a, b) -> a.phase == b.phase && a.phase == Phase.BUILD }
        assertTrue(km.isNotEmpty())
    }
}
