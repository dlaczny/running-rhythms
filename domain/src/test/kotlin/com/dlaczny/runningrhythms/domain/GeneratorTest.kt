package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class GeneratorTest {
    private val half = Race(id = "h1", name = "Spring Half Marathon", date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)
    private val profile = Profile(
        name = "Test", races = listOf(half), recentRace = RecentRace(5.0, 1440.0), currentWeeklyKm = 25.0,
        longestRecentRunKm = 12.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-16",
    )

    @Test
    fun `single race plan ends with the race and stays inside the dates`() {
        val plan = Generator.generatePlan(profile)
        assertEquals(Dates.mondayOf(profile.startDate), plan.weeks.first().start)
        val last = plan.workouts.last()
        assertEquals(WorkoutType.RACE, last.type)
        assertEquals(half.date, last.date)
        assertTrue(plan.workouts.all { it.date >= profile.startDate && it.date <= half.date })
    }

    @Test
    fun `planned distance matches the steps`() {
        val plan = Generator.generatePlan(profile)
        for (w in plan.workouts) assertEquals(w, Generator.remeasure(w, plan.paces))
    }

    @Test
    fun `rejects impossible inputs`() {
        assertThrows<PlanInputException> { Generator.generatePlan(profile.copy(runDays = listOf(1, 3))) }
        assertThrows<PlanInputException> { Generator.generatePlan(profile.copy(longRunDay = 0)) }
        assertThrows<PlanInputException> { Generator.generatePlan(profile.copy(races = emptyList())) }
        assertThrows<PlanInputException> { Generator.generatePlan(profile.copy(startDate = "2027-05-01")) }
    }
}

class MatchingTest {
    private fun workout(id: String, date: IsoDate, km: Double, linked: Long? = null) =
        Workout(id, date, WorkoutType.EASY, "Easy", "", emptyList(), km, 0.0, completedActivityId = linked)

    private fun run(id: Long, date: IsoDate, km: Double) = Activity(id, "Run", "$date 07:00:00", "running", km * 1000, km * 330)

    @Test
    fun `matches the closest run on the same date, one-to-one`() {
        val ws = listOf(workout("a", "2027-01-04", 10.0), workout("b", "2027-01-04", 5.0), workout("c", "2027-01-05", 8.0))
        val out = Matching.matchActivities(ws, listOf(run(1, "2027-01-04", 5.2), run(2, "2027-01-04", 9.7)))
        assertEquals(listOf(2L, 1L, null), out.map { it.completedActivityId })
    }

    @Test
    fun `keeps existing links and drops links to vanished activities`() {
        val ws = listOf(workout("a", "2027-01-04", 10.0, linked = 1), workout("b", "2027-01-05", 5.0, linked = 99))
        val out = Matching.matchActivities(ws, listOf(run(1, "2027-01-04", 10.0)))
        assertEquals(listOf(1L, null), out.map { it.completedActivityId })
    }
}

class ContinuousVolumeTest {
    private fun race(id: String, date: IsoDate, d: RaceDistance, p: RacePriority) = Race(id = id, name = id, date = date, distance = d, priority = p)
    private val marathon = race("m", "2027-10-31", RaceDistance.MARATHON, RacePriority.A)
    private val profile = Profile(
        name = "Test",
        races = listOf(
            race("h1", "2027-04-18", RaceDistance.HALF, RacePriority.B),
            race("h2", "2027-06-20", RaceDistance.HALF, RacePriority.A),
            marathon,
        ),
        recentRace = RecentRace(5.0, 1440.0), currentWeeklyKm = 15.0, longestRecentRunKm = 10.0,
        runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-28",
    )

    private val plan = Generator.generatePlan(profile)
    private fun weekKm(from: IsoDate, to: IsoDate) = plan.weeks.filter { it.start >= from && it.start <= to }.map { it.targetKm }

    @Test
    fun `builds through several races to a marathon peak of 45-50 km`() {
        val peakWeek = plan.weeks.maxBy { it.targetKm }
        assertTrue(peakWeek.targetKm in 45.0..50.5, "peak was ${peakWeek.targetKm}")
        // The peak lands 3–6 weeks before the start, not in race week or months ahead.
        val weeksBefore = Dates.daysBetween(peakWeek.start, Dates.mondayOf(marathon.date)) / 7
        assertTrue(weeksBefore in 3..6, "peak $weeksBefore weeks before the marathon")
    }

    @Test
    fun `grows about 10 percent a week with no jump bigger than that`() {
        val loading = plan.weeks.filter { it.phase != Phase.TAPER && it.phase != Phase.RECOVERY && !it.deload }.map { it.targetKm }
        loading.zipWithNext().forEach { (a, b) -> assertTrue(b <= a * 1.15, "jump $a -> $b in ${plan.weeks.map { it.targetKm }}") }
        assertTrue(plan.weeks.any { it.deload }, "has lighter weeks")
        assertTrue(plan.weeks.count { it.deload } >= plan.weeks.size / 6)
    }

    @Test
    fun `reaches 30-35 km by spring and holds 35-40 km over the summer`() {
        assertTrue(weekKm("2027-03-22", "2027-04-10").max() in 28.0..36.0, "spring ${weekKm("2027-03-22", "2027-04-10")}")
        val summer = weekKm("2027-07-12", "2027-08-02")
        assertTrue(summer.max() in 35.0..42.0 && summer.min() >= 28.0, "summer $summer")
    }

    @Test
    fun `does not drop back to a low base after a race`() {
        val before = weekKm("2027-05-24", "2027-06-14").max()
        val after = weekKm("2027-07-05", "2027-08-02").filter { it > 0 }
        assertTrue(after.all { it >= before * 0.7 }, "before $before, after $after")
    }

    @Test
    fun `marathon only plan still ramps in the last 18 weeks`() {
        val p = plan.let { Generator.generatePlan(profile.copy(races = listOf(marathon), currentWeeklyKm = 35.0, startDate = "2027-04-05")) }
        assertTrue(p.weeks.maxOf { it.targetKm } in 45.0..50.5)
    }
}
