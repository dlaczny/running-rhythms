package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HillsTest {
    private val recent = RecentRace(10.0, 3000.0)
    private val profile = Profile(
        name = "", races = listOf(Race("r", "Half", "2027-06-20", RaceDistance.HALF, 6600.0, RacePriority.A)), recentRace = recent,
        currentWeeklyKm = 35.0, longestRecentRunKm = 16.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE,
        startDate = "2026-12-21", paceState = PaceStates.fromRecentRace(recent),
    )
    private val plan = Generator.generatePlan(profile)
    private val paces = plan.paces

    private fun hills(vararg steps: SimpleStep) =
        Workout("w", "2027-01-05", WorkoutType.HILLS, "", "", listOf(RepeatStep(5, steps.toList())), 0.0, 0.0)

    private fun rep(sec: Double) = SimpleStep(SimpleStepKind.RUN, timeSec = sec, zone = PaceZone.THRESHOLD)

    @Test
    fun `one minute reps for a 50 minute 10K runner`() {
        assertEquals(HillAdvice(4, 8, 180, 220, 9, 18, repSec = 60), Hills.advice(hills(rep(60.0)), paces))
    }

    @Test
    fun `the longest rep decides, and faster runners need more hill`() {
        assertEquals(Hills.advice(hills(rep(60.0)), paces), Hills.advice(hills(rep(30.0), rep(60.0)), paces))
        val lengths = listOf(10.0, 30.0, 60.0, 90.0, 150.0).map { Hills.advice(hills(rep(it)), paces)!!.minLengthM }
        assertEquals(lengths.sorted().distinct(), lengths)
        val fast = PaceStates.paces(PaceStates.fromRecentRace(RecentRace(10.0, 2280.0)))
        assertTrue(Hills.advice(hills(rep(60.0)), fast)!!.minLengthM > Hills.advice(hills(rep(60.0)), paces)!!.minLengthM)
    }

    @Test
    fun `reps sized by distance keep their distance`() {
        val a = Hills.advice(hills(SimpleStep(SimpleStepKind.RUN, distanceM = 200.0, zone = PaceZone.INTERVAL)), paces)!!
        assertEquals(200, a.minLengthM)
        assertEquals(200, a.repM)
        assertNull(a.repSec)
    }

    @Test
    fun `every uphill workout of a plan has a hill in both languages, nothing else does`() {
        for (lang in listOf(Lang.EN, Lang.PL)) {
            val p = Generator.generatePlan(profile, GenerateOptions(lang = lang))
            val sprints = if (lang == Lang.PL) "sprinty pod górę" else "hill sprints"
            assertTrue(p.workouts.any { it.type == WorkoutType.HILLS } && p.workouts.any { sprints in it.title })
            for (w in p.workouts) {
                val a = Hills.advice(w, p)
                if (w.type != WorkoutType.HILLS && sprints !in w.title) { assertNull(a, w.title); continue }
                assertNotNull(a, w.title)
                assertEquals(if (w.type == WorkoutType.HILLS) 4 to 8 else 7 to 10, a!!.gradeMin to a.gradeMax, w.title)
                assertTrue(a.minLengthM < a.idealLengthM, w.title)
            }
        }
    }

    @Test
    fun `a shorter hill workout keeps the hill, the flat substitutes have none`() {
        for (lang in listOf(Lang.EN, Lang.PL)) {
            val p = Generator.generatePlan(profile, GenerateOptions(lang = lang))
            for (w in p.workouts.filter { it.type == WorkoutType.HILLS }) {
                for (a in Alternatives.options(w, p.paces, profile.longRunDay, lang).alternatives) {
                    val hill = Hills.advice(a.workout, p)
                    if (a.kind == AlternativeKind.SHORTER) assertEquals(Hills.advice(w, p), hill) else assertNull(hill, a.workout.title)
                }
            }
        }
    }

    @Test
    fun `paces of the workout's own week are used`() {
        val w = plan.workouts.last { it.type == WorkoutType.HILLS }
        val week = plan.weeks.first { it.start == Dates.mondayOf(w.date) }
        assertEquals(Hills.advice(w, PaceStates.paces(week.speedVdot!!, week.enduranceVdot!!)), Hills.advice(w, plan))
    }
}
