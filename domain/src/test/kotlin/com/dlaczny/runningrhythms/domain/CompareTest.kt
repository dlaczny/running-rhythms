package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CompareTest {
    private val june = Race("jun", "Półmaraton", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(june), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val plan = Generator.generatePlan(profile)

    private fun run(id: Long, w: Workout, distFactor: Double = 1.0, laps: List<Lap> = emptyList()) =
        Activity(id, "Run", "${w.date} 07:00:00", "running", w.plannedKm * 1000 * distFactor, w.estDurationSec * distFactor, laps = laps)

    /** Laps as a structured workout records them: every step run at the middle of its target pace. */
    private fun lapsFor(w: Workout, paceShift: Int = 0): List<Lap> = Compare.flatten(w.steps).map { s ->
        val pace = (s.pace?.let { (it.fast + it.slow) / 2.0 } ?: 600.0) + paceShift
        val metres = s.distanceM ?: ((s.timeSec ?: 60.0) / pace * 1000)
        Lap(metres, metres / 1000 * pace)
    }

    @Test
    fun `a run that matches the plan is reported as such`() {
        val w = plan.workouts.first { it.type == WorkoutType.EASY }
        val c = Compare.compare(w, run(1, w))
        assertEquals("ok", c.distance)
        assertEquals("ok", c.pace)
        assertTrue(c.summary.contains("Distance on plan"))
        assertTrue(Compare.compare(w, run(1, w), Lang.PL).summary.contains("Dystans zgodny"))
    }

    @Test
    fun `a short run is flagged`() {
        val w = plan.workouts.first { it.type == WorkoutType.LONG }
        val c = Compare.compare(w, run(1, w, 0.6))
        assertEquals("shorter", c.distance)
        assertTrue(c.summary.contains("Shorter than planned"))
        assertTrue(Compare.compare(w, run(1, w, 0.6), Lang.PL).summary.contains("Krócej niż w planie"))
    }

    @Test
    fun `laps are compared step by step against the target pace`() {
        val w = plan.workouts.first { it.type == WorkoutType.INTERVALS || it.type == WorkoutType.TEMPO }
        val onTarget = Compare.compare(w, run(1, w, laps = lapsFor(w)))
        assertEquals(Compare.flatten(w.steps).size, onTarget.steps.size)
        assertTrue(onTarget.steps.filter { it.verdict != null }.all { it.verdict == "ok" })
        val tooSlow = Compare.compare(w, run(2, w, laps = lapsFor(w, paceShift = 30)))
        assertTrue(tooSlow.steps.any { it.verdict == "slow" && it.offBySec!! > 0 })
        assertTrue(tooSlow.summary.contains("too slow"))
        assertTrue(Compare.compare(w, run(2, w, laps = lapsFor(w, paceShift = 30)), Lang.PL).summary.contains("za wolno"))
    }

    @Test
    fun `laps that do not line up with the steps fall back to the whole run`() {
        val w = plan.workouts.first { it.type == WorkoutType.INTERVALS || it.type == WorkoutType.TEMPO }
        val c = Compare.compare(w, run(1, w, laps = listOf(Lap(1000.0, 300.0), Lap(1000.0, 300.0))))
        assertTrue(c.steps.isEmpty())
        assertNotNull(c.stepsNote)
    }

    @Test
    fun `an extra lap at the end does not stop the comparison`() {
        val w = plan.workouts.first { it.type == WorkoutType.INTERVALS || it.type == WorkoutType.TEMPO }
        val c = Compare.compare(w, run(1, w, laps = lapsFor(w) + Lap(230.0, 90.0)))
        assertEquals(Compare.flatten(w.steps).size, c.steps.size)
        assertTrue(c.steps.filter { it.verdict != null }.all { it.verdict == "ok" })
    }

    @Test
    fun `a step split by a pressed lap button is put together again`() {
        fun step(km: Double) = SimpleStep(SimpleStepKind.RUN, distanceM = km * 1000, pace = PaceRange(295, 305))
        val w = Workout("s", "2027-02-02", WorkoutType.TEMPO, "Tempo", "", listOf(step(2.0), step(3.0), step(1.0)), 6.0, 1800.0)
        fun lap(km: Double, index: Int) = Lap(km * 1000, km * 300, stepIndex = index)
        // Garmin numbers the steps and gives both parts of a split one the same number.
        val c = Compare.compare(w, run(1, w, laps = listOf(lap(2.0, 0), lap(1.4, 1), lap(1.6, 1), lap(1.0, 2))))
        assertEquals(listOf("ok", "ok", "ok"), c.steps.map { it.verdict })
    }

    @Test
    fun `a missed quality session moves to a free day, a missed easy run is skipped`() {
        val today = "2027-02-03"
        val quality = plan.workouts.first { it.date < today && it.date > "2027-01-24" && it.type != WorkoutType.EASY && it.raceId == null }
        val easy = plan.workouts.first { it.date < today && it.date > "2027-01-24" && it.type == WorkoutType.EASY }
        val missed = Reschedule.missed(plan, today).map { it.id }
        assertTrue(quality.id in missed && easy.id in missed)
        assertEquals("skip", Reschedule.suggest(plan, easy, today).action)
        val s = Reschedule.suggest(plan, quality, today)
        if (s.action == "move") {
            assertTrue(s.newDate!! >= today)
            assertTrue(plan.workouts.none { it.date == s.newDate })
        }
    }

    @Test
    fun `a workout that was done or skipped is not missed`() {
        val today = "2027-02-03"
        val first = plan.workouts.first { it.date < today && it.date > "2027-01-24" }
        val done = plan.copy(workouts = plan.workouts.map { if (it.id == first.id) it.copy(completedActivityId = 5L) else it })
        assertTrue(Reschedule.missed(done, today).none { it.id == first.id })
        val skipped = plan.copy(workouts = plan.workouts.map { if (it.id == first.id) it.copy(skipped = "skipped") else it })
        assertTrue(Reschedule.missed(skipped, today).none { it.id == first.id })
    }
}
