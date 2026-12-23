package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WeeklySummaryTest {
    private val marathon = Race("mar", "Maraton", "2027-10-17", RaceDistance.MARATHON, 12600.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(marathon), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val plan = Generator.generatePlan(profile)
    private val week = plan.weeks[2]
    private val inWeek = plan.workouts.filter { it.date >= week.start && it.date <= Dates.addDays(week.start, 6) }.sortedBy { it.date }
    private val endOfWeek = Dates.addDays(week.start, 6)

    private fun run(id: Long, w: Workout, factor: Double = 1.0) =
        Activity(id, "Run", "${w.date} 07:00:00", "running", w.plannedKm * 1000 * factor, w.estDurationSec * factor)

    private fun linked(vararg runs: Pair<Workout, Activity>): Plan {
        val ids = runs.associate { (w, a) -> w.id to a.id }
        return plan.copy(workouts = plan.workouts.map { w -> ids[w.id]?.let { w.copy(completedActivityId = it) } ?: w })
    }

    @Test
    fun `a finished week splits workouts into done, missed and skipped`() {
        val (a, b, c) = inWeek
        val p = linked(a to run(1, a), b to run(2, b, 0.5))
            .let { pl -> pl.copy(workouts = pl.workouts.map { if (it.id == c.id) it.copy(skipped = "sick") else it }) }
        val acts = listOf(run(1, a), run(2, b, 0.5))
        val s = WeeklySummary.build(p, acts, today = Dates.addDays(endOfWeek, 1), anyDayOfWeek = week.start)
        assertEquals(week.start, s.weekStart)
        assertEquals(listOf(a.id, b.id), s.done.map { it.workoutId })
        assertEquals("shorter", s.done[1].distance)
        assertEquals(listOf(c.id), s.skipped.map { it.workoutId })
        assertEquals(inWeek.size - 3, s.missed.size)
        assertTrue(s.upcoming.isEmpty())
        assertEquals(false, s.inProgress)
        assertTrue(s.text.contains("Done: 2"))
        assertTrue(s.text.contains("Deviations from the plan"))
    }

    @Test
    fun `kilometres are measured against what was due by today`() {
        val first = inWeek.first()
        val acts = listOf(run(1, first))
        val p = linked(first to acts[0])
        val s = WeeklySummary.build(p, acts, today = first.date, anyDayOfWeek = Dates.addDays(week.start, 3))
        assertTrue(s.inProgress)
        assertEquals(first.plannedKm, s.plannedSoFarKm, 0.1)
        assertEquals(100, s.volumePercent)
        assertEquals(inWeek.size - 1, s.upcoming.size)
        assertTrue(s.text.contains("on plan"))
    }

    @Test
    fun `a run that matches no workout is listed as extra`() {
        val extra = Activity(9, "Wypad", "${week.start} 18:00:00", "running", 5000.0, 1700.0)
        val s = WeeklySummary.build(plan, listOf(extra), today = endOfWeek, anyDayOfWeek = week.start)
        assertEquals(listOf(9L), s.extraRuns.map { it.activityId })
        assertEquals(5.0, s.actualKm, 0.01)
    }

    @Test
    fun `the marathon estimate is compared with the week before`() {
        val s = WeeklySummary.build(plan, emptyList(), today = week.start, anyDayOfWeek = week.start)
        val m = s.marathon!!
        assertNotNull(m.previousWeekSec)
        assertEquals(m.thisWeekSec - m.previousWeekSec!!, m.changeSec!!, 0.01)
        assertEquals("mar", m.raceId)
        assertNotNull(m.raceDaySec)
        assertTrue(s.text.contains("Marathon forecast"))
    }

    @Test
    fun `the first week has no earlier week to compare with and a plan without fitness has no forecast`() {
        val first = WeeklySummary.build(plan, emptyList(), today = plan.weeks[0].start)
        assertNull(first.marathon?.changeSec)
        val bare = plan.copy(weeks = plan.weeks.map { it.copy(speedVdot = null, enduranceVdot = null) })
        assertNull(WeeklySummary.build(bare, emptyList(), today = week.start).marathon)
    }
}
