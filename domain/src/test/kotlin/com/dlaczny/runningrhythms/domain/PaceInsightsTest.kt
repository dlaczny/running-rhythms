package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.math.abs

class PaceInsightsTest {
    private val june = Race("jun", "Half", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(june), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val base = Generator.generatePlan(profile)
    private val thr = base.paces.getValue(PaceZone.THRESHOLD)
    private val easy = base.paces.getValue(PaceZone.EASY)
    private val today = "2027-02-20"
    private val MAX_HR = 190.0
    private val athlete = Athlete(fetchedAt = "t", heartRate = HeartRate(maxHr = 190))
    private fun eval(p: Plan, a: List<Activity>, st: InsightsState = InsightsState(), ath: Athlete? = athlete) = PaceInsights.evaluate(p, a, st, today, athlete = ath)

    /** Threshold sessions, one every 4 days from 2027-01-05: warm-up, 3 x 1600 m at threshold pace, cool-down. */
    private val workouts: List<Workout> = (0 until 6).map { i ->
        val date = Dates.addDays("2027-01-05", i * 4)
        val steps = listOf<Step>(
            SimpleStep(SimpleStepKind.WARMUP, timeSec = 600.0, zone = PaceZone.EASY, pace = easy),
            RepeatStep(3, listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 1600.0, zone = PaceZone.THRESHOLD, pace = thr), SimpleStep(SimpleStepKind.REST, timeSec = 90.0))),
            SimpleStep(SimpleStepKind.COOLDOWN, timeSec = 600.0, zone = PaceZone.EASY, pace = easy),
        )
        val km = 600 / ((easy.fast + easy.slow) / 2.0) * 2 + 3 * 1.6
        Workout("syn$i", date, WorkoutType.INTERVALS, "Threshold 3x1600", "", steps, km, km * 330.0)
    }
    private val plan0 = base.copy(workouts = (base.workouts + workouts).sortedBy { it.date })

    private fun speedSessions(plan: Plan) = workouts

    /** Laps with every pace step run [shift] seconds per km off the middle of its range, plus [wobble] alternating. */
    private fun lapsFor(w: Workout, shift: Int, wobble: Int = 0, hr: Double? = 0.85): List<Lap> = Compare.flatten(w.steps).let { flat -> var k = 0; flat.map { s -> val i = if (s.pace != null && s.zone != PaceZone.EASY) k++ else 0; s to i } }.map { (s, i) ->
        val pace = (s.pace?.let { (it.fast + it.slow) / 2.0 } ?: (easy.fast + easy.slow) / 2.0) + (if (s.pace != null && s.zone != PaceZone.EASY) shift + (if (i % 2 == 0) wobble else -wobble) else 0)
        val metres = s.distanceM ?: ((s.timeSec ?: 60.0) / pace * 1000)
        Lap(metres, metres / 1000 * pace, avgHr = if (s.pace != null) hr?.let { it * MAX_HR } else null)
    }

    private fun ran(shift: Int, n: Int = 6, wobble: Int = 0, hr: Double? = 0.85): Pair<Plan, List<Activity>> {
        val sessions = speedSessions(plan0).take(n)
        val acts = sessions.mapIndexed { i, w ->
            val laps = lapsFor(w, shift, wobble, hr)
            Activity(100L + i, "Run", "${w.date} 07:00:00", "running", laps.sumOf { it.distanceM }, laps.sumOf { it.durationSec }, laps = laps)
        }
        val linked = plan0.workouts.map { w -> sessions.indexOfFirst { it.id == w.id }.takeIf { it >= 0 }?.let { w.copy(completedActivityId = acts[it].id) } ?: w }
        return plan0.copy(workouts = linked) to acts
    }

    private fun speed(r: PaceInsightsReport) = r.sources.first { it.source == PaceSource.SPEED }

    @Test
    fun `needs a few sessions before saying anything`() {
        val (p, a) = ran(-10, n = 2)
        val s = speed(eval(p, a))
        assertEquals(InsightStatus.MONITORING, s.status)
        assertEquals(1, s.sessionsNeeded)
        assertNull(s.offer)
    }

    @Test
    fun `sessions on target are on point`() {
        val (p, a) = ran(0)
        val r = eval(p, a)
        assertEquals(InsightStatus.ON_POINT, speed(r).status)
        assertNull(speed(r).offer)
    }

    @Test
    fun `running clearly faster offers a faster base time`() {
        val (p, a) = ran(-12)
        val r = eval(p, a)
        val s = speed(r)
        assertEquals(InsightStatus.AHEAD, s.status)
        val o = s.offer!!
        assertTrue(o.shiftSec < 0)
        assertTrue(o.proposedTimeSec < o.currentTimeSec)
        assertTrue(o.vdotDelta > 0)
        assertEquals(InsightStatus.AHEAD, r.combined)
        // Endurance has no race-pace sessions in these runs.
        assertEquals(InsightStatus.MONITORING, r.sources.first { it.source == PaceSource.ENDURANCE }.status)
    }

    @Test
    fun `running clearly slower offers a slower base time`() {
        val (p, a) = ran(+15)
        val o = speed(eval(p, a)).offer!!
        assertTrue(o.shiftSec > 0)
        assertEquals(InsightStatus.REVIEW, speed(eval(p, a)).status)
    }

    @Test
    fun `erratic reps give no recommendation`() {
        val (p, a) = ran(-12, wobble = 25)
        val s = speed(eval(p, a))
        assertEquals(InsightStatus.VARIABLE, s.status)
        assertNull(s.offer)
    }

    @Test
    fun `a decision restarts monitoring for that source`() {
        val (p, a) = ran(-12)
        val r = eval(p, a)
        val offer = r.sources.first { it.source == PaceSource.SPEED }.offer!!
        val st = PaceInsights.afterDecision(p, InsightsState(), offer, "declined", ChangeAuthor.USER, "t", today, "too_hard")
        val after = eval(p, a, st)
        assertEquals(InsightStatus.MONITORING, speed(after).status)
        assertEquals(1, after.history.size)
        assertEquals("declined", after.history[0].outcome)
    }

    @Test
    fun `faster at a high heart rate changes nothing`() {
        val (p, a) = ran(-12, hr = 0.97)
        val s = speed(eval(p, a))
        assertEquals(InsightStatus.HOLD, s.status)
        assertNull(s.offer)
    }

    @Test
    fun `slower at a very low heart rate changes nothing`() {
        val (p, a) = ran(+15, hr = 0.65)
        assertEquals(InsightStatus.HOLD, speed(eval(p, a)).status)
    }

    @Test
    fun `without heart rate or max heart rate nothing is proposed`() {
        val (p, a) = ran(-12, hr = null)
        assertNull(speed(eval(p, a)).offer)
        val (p2, a2) = ran(-12)
        assertNull(speed(eval(p2, a2, ath = null)).offer)
        assertTrue(speed(eval(p2, a2, ath = null)).text.contains("heart rate"))
    }

    @Test
    fun `sessions squeezed into a few days are not a trend`() {
        val (p, a) = ran(-12, n = 6)
        val close = a.mapIndexed { i, act -> act } // same activities, but only those of the first week
        val first = p.workouts.filter { it.completedActivityId != null }.sortedBy { it.date }
        val weekEnd = Dates.addDays(first.first().date, 6)
        val keep = first.filter { it.date <= weekEnd }.map { it.completedActivityId }
        val p2 = p.copy(workouts = p.workouts.map { w -> if (w.completedActivityId != null && w.completedActivityId !in keep) w.copy(completedActivityId = null) else w })
        val s = speed(eval(p2, close))
        assertNull(s.offer)
        assertNotNull(s)
    }

    @Test
    fun `runs right after an illness are not counted`() {
        val (p, a) = ran(-12)
        val dates = p.workouts.filter { it.completedActivityId != null }.map { it.date }
        val sick = p.copy(sickDays = dates)
        assertEquals(InsightStatus.MONITORING, speed(eval(sick, a)).status)
    }

    @Test
    fun `an offer lists the runs it rests on`() {
        val (p, a) = ran(-12)
        val o = speed(eval(p, a)).offer!!
        assertTrue(o.evidence.size >= PaceInsights.MIN_SESSIONS)
        assertTrue(o.evidence.all { it.contains("heart rate") })
        assertTrue(abs(o.shiftSec) <= 0.025 * o.currentTimeSec + 5)
    }

    @Test
    fun `runs without laps are ignored`() {
        val (p, a) = ran(-12)
        val bare = a.map { it.copy(laps = emptyList()) }
        assertEquals(InsightStatus.MONITORING, speed(eval(p, bare)).status)
    }

    @Test
    fun `accepting an offer moves only that source and keeps the history`() {
        val (p, a) = ran(-12)
        val o = PaceInsights.offer(eval(p, a), PaceSource.SPEED)
        val res = Replan.regenerate(p, p.profile, p.profile.races, today, a, paceShift = mapOf(PaceSource.SPEED to o.vdotDelta), shiftBy = ChangeAuthor.INSIGHTS, at = "t")
        val ps = res.plan.profile.paceState!!
        assertTrue(ps.speed.timeSec < p.profile.paceState!!.speed.timeSec)
        assertEquals(p.profile.paceState!!.endurance, ps.endurance)
        assertEquals(ChangeAuthor.INSIGHTS, ps.history.last().by)
        val before = p.weeks.last { it.start <= today }.speedVdot!!
        val after = res.plan.weeks.last { it.start <= today }.speedVdot!!
        assertEquals(before + o.vdotDelta, after, 0.15)
    }

    @Test
    fun `there is nothing to accept without an offer and reasons are checked`() {
        val (p, a) = ran(0)
        assertThrows<PaceStateException> { PaceInsights.offer(eval(p, a), PaceSource.SPEED) }
        assertThrows<PaceStateException> { PaceInsights.validReason("because") }
        assertFalse(PaceInsights.validReason(null).isEmpty())
    }
}
