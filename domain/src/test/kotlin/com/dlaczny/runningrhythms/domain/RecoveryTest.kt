package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecoveryTest {
    private val today = "2027-01-11"
    private val race = Race("h", "Half", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(race), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
    )
    private val plan = Generator.generatePlan(profile)

    private fun period(sev: Int, days: Int = Recovery.defaultSickDays(sev)) = RecoveryPeriod("r1", today, sev, days)
    private fun inWindow(p: Plan, per: RecoveryPeriod) = p.workouts.filter { it.date >= per.from && it.date <= per.end }

    @Test
    fun `severity 2 makes easy runs without pace targets, then rebuilds with pace`() {
        val per = period(2)
        val r = Recovery.start(plan, per, today)
        assertTrue(r.changed > 0)
        for (w in inWindow(r.plan, per)) {
            assertTrue(w.type == WorkoutType.EASY || w.type == WorkoutType.LONG)
            val run = w.steps.filterIsInstance<SimpleStep>().single()
            if (w.date <= per.illnessEnd) assertNull(run.pace) else assertTrue(run.pace != null)
        }
        val before = plan.workouts.filter { it.date >= per.from && it.date <= per.illnessEnd }.sumOf { it.plannedKm }
        val after = r.plan.workouts.filter { it.date >= per.from && it.date <= per.illnessEnd }.sumOf { it.plannedKm }
        assertTrue(after < before)
    }

    @Test
    fun `severity 3 caps runs at 5 km`() {
        val per = period(3)
        val r = Recovery.start(plan, per, today)
        assertTrue(r.plan.workouts.filter { it.date in per.from..per.illnessEnd }.all { it.plannedKm <= 5.1 })
    }

    @Test
    fun `severity 1 only removes hard sessions during the illness`() {
        val per = period(1)
        val r = Recovery.start(plan, per, today)
        val ill = r.plan.workouts.filter { it.date in per.from..per.illnessEnd }
        assertTrue(ill.all { it.type == WorkoutType.EASY || it.type == WorkoutType.LONG })
        assertEquals(plan.workouts.filter { it.date > per.illnessEnd }, r.plan.workouts.filter { it.date > per.illnessEnd })
    }

    @Test
    fun `applying twice changes nothing and ending restores the plan`() {
        val per = period(2)
        val once = Recovery.start(plan, per, today).plan
        assertEquals(once.workouts, Recovery.apply(once, today, Lang.EN).plan.workouts)
        val back = Recovery.end(once, "r1", today)
        assertEquals(plan.workouts.map { it.copy(eased = null) }, back.workouts.map { it.copy(eased = null) })
        assertNull(back.recovery)
    }

    @Test
    fun `races and the past stay untouched`() {
        val per = RecoveryPeriod("r2", "2027-06-09", 3, 7)
        val r = Recovery.start(plan, per, "2027-06-09")
        assertTrue(r.racesInside.any { it.raceId == "h" })
        assertEquals(plan.workouts.first { it.raceId == "h" }, r.plan.workouts.first { it.raceId == "h" })
    }

    @Test
    fun `a replan keeps the recovery period`() {
        val per = period(2)
        val eased = Recovery.start(plan, per, today).plan
        val re = Replan.regenerate(eased, eased.profile, listOf(race), today, emptyList()).plan
        assertEquals(1, re.recovery?.size)
        assertTrue(re.workouts.filter { it.date in per.from..per.illnessEnd }.all { it.eased != null || it.raceId != null })
    }
}
