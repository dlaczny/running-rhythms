package com.dlaczny.runningrhythms.domain

import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PaceStateTest {
    private val speed = Benchmark(RaceDistance.TEN_K, 48 * 60.0)
    private val endurance = Benchmark(RaceDistance.HALF, 1 * 3600 + 48 * 60 + 19.0)
    private val state = PaceState(speed, endurance)
    private val at = "2026-12-20T20:00:00Z"

    private val profile = Profile(
        name = "Test",
        races = listOf(Race(id = "h1", date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)),
        recentRace = RecentRace(10.0, 48 * 60.0), currentWeeklyKm = 25.0, longestRecentRunKm = 12.0,
        runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-16",
    )

    @Test
    fun `speed zones follow the speed time, easy and long zones the endurance time`() {
        val slowEndurance = state.copy(endurance = Benchmark(RaceDistance.HALF, 2 * 3600.0))
        val a = PaceStates.paces(state)
        val b = PaceStates.paces(slowEndurance)
        for (z in listOf(PaceZone.INTERVAL, PaceZone.REP, PaceZone.THRESHOLD, PaceZone.FIVE_K, PaceZone.TEN_K)) assertEquals(a[z], b[z], "$z")
        for (z in listOf(PaceZone.EASY, PaceZone.HALF, PaceZone.MARATHON)) assertTrue(b.getValue(z).fast > a.getValue(z).fast, "$z")
    }

    @Test
    fun `a starting state from one race predicts the other source`() {
        val s = PaceStates.fromRecentRace(RecentRace(5.0, 1440.0))
        assertEquals(RaceDistance.FIVE_K, s.speed.distance)
        assertEquals(RaceDistance.HALF, s.endurance.distance)
        assertTrue(abs(s.speed.vdot - s.endurance.vdot) < 0.05)
        val m = PaceStates.fromRecentRace(RecentRace(42.195, 4 * 3600.0))
        assertEquals(RaceDistance.TEN_K, m.speed.distance)
        assertEquals(RaceDistance.MARATHON, m.endurance.distance)
    }

    @Test
    fun `times that contradict each other are rejected`() {
        PaceStates.validate(state)
        assertThrows<PaceStateException> { PaceStates.validate(state.copy(endurance = Benchmark(RaceDistance.HALF, 80 * 60.0))) }
        assertThrows<PaceStateException> { PaceStates.validate(state.copy(endurance = Benchmark(RaceDistance.HALF, 3 * 3600.0))) }
        assertThrows<PaceStateException> { PaceStates.validate(state.copy(speed = Benchmark(RaceDistance.HALF, 6000.0))) }
    }

    @Test
    fun `changes are recorded and can be undone`() {
        val faster = PaceStates.update(state, PaceSource.SPEED, Benchmark(RaceDistance.TEN_K, 47 * 60 + 30.0), ChangeAuthor.INSIGHTS, at, "Ahead of targets")
        assertEquals(47 * 60 + 30.0, faster.speed.timeSec)
        assertEquals(1, faster.history.size)
        val undone = PaceStates.undoLast(faster, ChangeAuthor.USER, at)
        assertEquals(state.speed, undone.speed)
        assertEquals(2, undone.history.size)
    }

    @Test
    fun `with a pace state, fitness and paces improve through the plan`() {
        val plan = Generator.generatePlan(profile.copy(paceState = state))
        val first = plan.weeks.first()
        val last = plan.weeks.last()
        assertEquals(speed.vdot, first.speedVdot!!, 1e-9)
        assertTrue(last.speedVdot!! > first.speedVdot!!)
        assertTrue(last.speedVdot!! - first.speedVdot!! <= PaceStates.MAX_GAIN + 1e-9)
        // Fitness never drops from one week to the next.
        plan.weeks.zipWithNext().forEach { (a, b) -> assertTrue(b.speedVdot!! >= a.speedVdot!!) }

        val est = Estimates.forPlan(plan)
        val halfNow = est.first().times.getValue(RaceDistance.HALF)
        val halfEnd = est.last().times.getValue(RaceDistance.HALF)
        assertEquals(endurance.timeSec, halfNow, 1.0)
        assertTrue(halfEnd < halfNow)

        // Easy runs late in the plan are a little faster than early ones.
        fun easyPace(w: Workout) = (w.steps.first() as SimpleStep).pace!!.fast
        val easies = plan.workouts.filter { it.type == WorkoutType.EASY }
        assertTrue(easyPace(easies.last()) < easyPace(easies.first()))
    }

    @Test
    fun `on low volume the marathon estimate follows Tanda, not VDOT`() {
        val plan = Generator.generatePlan(profile.copy(paceState = state))
        val est = Estimates.forPlan(plan)
        val w = est.first()
        val vdotOnly = PaceMath.predictRaceTime(w.enduranceVdot, RaceDistance.MARATHON.metres)
        val tanda = Estimates.tandaMarathon(plan, w.weekIndex)!!
        assertEquals(maxOf(vdotOnly, tanda), w.times.getValue(RaceDistance.MARATHON), 1.0)
        // Less volume gives a slower Tanda time.
        val low = plan.copy(profile = plan.profile.copy(currentWeeklyKm = 10.0))
        assertTrue(Estimates.tandaMarathon(low, 0)!! > Estimates.tandaMarathon(plan.copy(profile = plan.profile.copy(currentWeeklyKm = 60.0)), 0)!!)
    }

    @Test
    fun `without a pace state the plan carries no weekly fitness`() {
        val plan = Generator.generatePlan(profile)
        assertNull(plan.weeks.first().speedVdot)
        assertTrue(Estimates.forPlan(plan).isEmpty())
    }
}
