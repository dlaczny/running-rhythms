package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlanDocumentTest {
    private val plan = run {
        val profile = Profile(
            name = "Test", races = listOf(Race("r1", null, "2027-04-18", RaceDistance.HALF, 6000.0, RacePriority.A)),
            recentRace = RecentRace(10.0, 3000.0), currentWeeklyKm = 25.0, longestRecentRunKm = 10.0,
            runDays = listOf(1, 3, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2027-01-04",
        )
        Generator.generatePlan(profile)
    }

    @Test fun `document lists weeks and keeps notes`() {
        val w = plan.workouts.first()
        val noted = plan.copy(workouts = plan.workouts.map { if (it.id == w.id) it.copy(note = "  felt heavy legs ") else it })
        val doc = PlanDocument.build(noted, Lang.EN, today = "2027-01-01")
        assertTrue(doc.weeks.isNotEmpty())
        assertEquals("felt heavy legs", doc.weeks.first().workouts.first().note)
        assertTrue(doc.title.startsWith("Training plan"))
        assertTrue(doc.races.single().contains("half marathon"))
    }

    @Test fun `range limits the weeks and Polish text is used`() {
        val doc = PlanDocument.build(plan, Lang.PL, from = "2027-01-11", to = "2027-01-24", today = "2027-01-01")
        assertEquals(2, doc.weeks.size)
        assertTrue(doc.weeks.all { w -> w.workouts.all { it.date in "2027-01-11".."2027-01-24" } })
        assertTrue(doc.weeks.first().title.startsWith("Tydzień"))
    }

    @Test fun `replan keeps notes on the day`() {
        val today = "2027-01-04"
        val target = plan.workouts.first { it.date > today && it.type == WorkoutType.EASY }
        val noted = plan.copy(workouts = plan.workouts.map { if (it.id == target.id) it.copy(note = "knee") else it })
        val res = Replan.regenerate(noted, noted.profile, noted.profile.races, today, emptyList())
        assertEquals("knee", res.plan.workouts.firstOrNull { it.date == target.date }?.note)
    }
}
