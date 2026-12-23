package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlanCheckTest {
    private val marathon = Race("mar", "Maraton", "2027-10-17", RaceDistance.MARATHON, 12600.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(marathon), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val plan = Generator.generatePlan(profile)

    /** Runs every workout of the first [weeks] weeks at [factor] of its planned distance, and links it. */
    private fun ran(weeks: Int, factor: Double): Pair<Plan, List<Activity>> {
        val limit = plan.weeks[weeks].start
        val acts = plan.workouts.filter { it.date < limit }.mapIndexed { i, w ->
            Activity(i + 1L, "Run", "${w.date} 07:00:00", "running", w.plannedKm * 1000 * factor, w.estDurationSec * factor)
        }
        val linked = plan.workouts.map { w -> acts.firstOrNull { it.date == w.date }?.let { w.copy(completedActivityId = it.id) } ?: w }
        return plan.copy(workouts = linked) to acts
    }

    @Test
    fun `needs two finished weeks before judging`() {
        val (p, acts) = ran(1, 1.0)
        val c = PlanChecks.check(p, acts, plan.weeks[1].start)
        assertEquals("not_enough_data", c.status)
        assertFalse(c.suggestReplan)
        assertNull(c.suggestedWeeklyKm)
    }

    @Test
    fun `full weeks are on track`() {
        val (p, acts) = ran(3, 1.0)
        val c = PlanChecks.check(p, acts, plan.weeks[3].start)
        assertEquals("on_track", c.status)
        assertFalse(c.suggestReplan)
        assertEquals(3, c.weeks.size)
        assertTrue(c.text.startsWith("On track"))
    }

    @Test
    fun `running much less than planned suggests a replan from real mileage`() {
        val (p, acts) = ran(3, 0.6)
        val c = PlanChecks.check(p, acts, plan.weeks[3].start)
        assertEquals("behind", c.status)
        assertTrue(c.suggestReplan)
        assertNotNull(c.suggestedWeeklyKm)
        val km = c.suggestedWeeklyKm!!
        assertEquals(c.weeks.sumOf { it.actualKm } / 3, km, 0.3)
    }

    @Test
    fun `running much more than planned is flagged ahead`() {
        val (p, acts) = ran(3, 1.3)
        assertEquals("ahead", PlanChecks.check(p, acts, plan.weeks[3].start).status)
    }

    @Test
    fun `a replan from real mileage restarts the plan and the check starts fresh`() {
        val (p, acts) = ran(3, 0.6)
        val today = plan.weeks[3].start
        val c = PlanChecks.check(p, acts, today)
        val re = Replan.regenerate(p, p.profile.copy(currentWeeklyKm = c.suggestedWeeklyKm!!), p.profile.races, today, acts, restart = true)
        assertEquals(today, re.plan.profile.startDate)
        assertTrue(re.plan.weeks.first { it.start >= today }.targetKm < plan.weeks[3].targetKm)
        assertEquals("not_enough_data", PlanChecks.check(re.plan, acts, today).status)
    }
}
