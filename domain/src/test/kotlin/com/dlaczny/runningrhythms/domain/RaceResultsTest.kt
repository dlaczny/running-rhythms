package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RaceResultsTest {
    private val june = Race("jun", "Half", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(june), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val base = Generator.generatePlan(profile)
    private val today = "2027-02-20"
    private val week = base.weeks.last { it.start <= "2027-02-18" }

    private fun offer(metres: Double, gain: Double, state: InsightsState = InsightsState(), extra: Activity.() -> Activity = { this }): RaceOffer? {
        val vdot = if (metres > 10_001) week.enduranceVdot!! else week.speedVdot!!
        val sec = PaceMath.predictRaceTime(vdot + gain, metres)
        val steps = listOf(SimpleStep(SimpleStepKind.RUN, distanceM = metres))
        val w = Workout("t", "2027-02-18", WorkoutType.TIME_TRIAL, "Time trial", "", steps, metres / 1000, sec, completedActivityId = 1)
        val a = Activity(1, "Run", "2027-02-18 09:00:00", "running", metres + 20, sec).extra()
        return RaceResults.offer(base.copy(workouts = base.workouts + w), listOf(a), state, today)
    }

    @Test
    fun `a better 10K offers a faster base time and the plan takes it`() {
        val o = offer(10_000.0, 1.5)!!
        assertEquals(PaceSource.SPEED, o.changes.last().source)
        assertEquals(1.5, o.changes.last().vdotDelta, 0.1)
        assertTrue(o.changes.all { it.proposedTimeSec < it.currentTimeSec })
        assertTrue(o.examples.all { it.newPace < it.nowPace })
        val re = Replan.regenerate(base, profile, listOf(june), today, emptyList(), paceShift = o.shifts, shiftBy = ChangeAuthor.INSIGHTS, at = "t").plan
        assertTrue(re.profile.paceState!!.speed.vdot > base.profile.paceState!!.speed.vdot + 1.3)
    }

    @Test
    fun `a big jump of one kind of fitness brings the other along so the plan stays valid`() {
        for (metres in listOf(5_000.0, 21_097.5)) {
            val o = offer(metres, 8.0)!!
            assertEquals(2, o.changes.size)
            Replan.regenerate(base, profile, listOf(june), today, emptyList(), paceShift = o.shifts, shiftBy = ChangeAuthor.INSIGHTS, at = "t")
        }
    }

    @Test
    fun `a slower, expected or impossible result offers nothing`() {
        assertNull(offer(10_000.0, -3.0))
        assertNull(offer(10_000.0, 0.2))
        assertNull(offer(10_000.0, 20.0))
    }

    @Test
    fun `a decision ends the offer`() {
        val o = offer(10_000.0, 1.5)!!
        val declined = RaceResults.afterDecision(base, InsightsState(), o, false, ChangeAuthor.USER, "t", today)
        assertNull(offer(10_000.0, 1.5, declined))
        assertTrue(declined.resetFrom.isEmpty())
        val accepted = RaceResults.afterDecision(base, InsightsState(), o, true, ChangeAuthor.USER, "t", today)
        assertNotNull(accepted.resetFrom[PaceSource.SPEED])
    }

    @Test
    fun `a race recorded with its warm-up uses the best effort, or says nothing without one`() {
        assertNull(offer(10_000.0, 1.5) { copy(distanceM = 13_000.0, durationSec = durationSec + 1200) })
        assertNotNull(offer(10_000.0, 1.5) { copy(distanceM = 13_000.0, durationSec = durationSec + 1200, bestEfforts = mapOf("10000" to durationSec)) })
    }
}
