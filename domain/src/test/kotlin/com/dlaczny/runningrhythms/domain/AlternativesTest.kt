package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AlternativesTest {
    private val race = Race("r", "Half", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(race), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 35.0,
        longestRecentRunKm = 16.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val plan = Generator.generatePlan(profile)

    private fun opts(w: Workout) = Alternatives.options(w, plan.paces, profile.longRunDay)
    private fun first(type: WorkoutType) = plan.workouts.first { it.type == type && it.raceId == null }
    private fun all(type: WorkoutType) = plan.workouts.filter { it.type == type && it.raceId == null }

    @Test
    fun `an easy run gets shorter easy runs only`() {
        val w = all(WorkoutType.EASY).first { it.estDurationSec > 45 * 60 }
        val o = opts(w)
        assertTrue(o.replaceAllowed)
        assertTrue(o.alternatives.size in 1..3)
        assertTrue(o.alternatives.all { it.kind == AlternativeKind.SHORTER && it.workout.type == WorkoutType.EASY })
        assertTrue(o.alternatives.all { it.workout.estDurationSec < w.estDurationSec - 240 })
        assertTrue(o.alternatives.all { it.workout.estDurationSec >= 14 * 60 })
    }

    @Test
    fun `a long easy run offers about thirty minutes`() {
        val w = first(WorkoutType.EASY).copy(
            steps = listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 9000.0, zone = PaceZone.EASY, pace = plan.paces.getValue(PaceZone.EASY))),
        ).let { Generator.remeasure(it, plan.paces) }
        val thirty = opts(w).alternatives.firstOrNull { kotlin.math.abs(it.workout.estDurationSec - 1800) < 240 }
        assertNotNull(thirty, "no alternative near 30 min for a ${w.estDurationSec / 60} min run")
    }

    @Test
    fun `an alternative keeps identity and day and is measured from its steps`() {
        for (w in plan.workouts.filter { it.raceId == null }) {
            for (a in opts(w).alternatives) {
                assertEquals(w.id, a.workout.id)
                assertEquals(w.date, a.workout.date)
                assertEquals(w.garmin, a.workout.garmin)
                assertEquals(Generator.remeasure(a.workout, plan.paces), a.workout, "${w.title} -> ${a.workout.title}")
                assertTrue(a.workout.steps.isNotEmpty())
                assertTrue(a.workout.plannedKm > 0)
            }
        }
    }

    @Test
    fun `ids are unique and stable for a workout`() {
        for (w in plan.workouts) {
            val ids = opts(w).alternatives.map { it.id }
            assertEquals(ids.distinct(), ids)
            assertEquals(ids, opts(w).alternatives.map { it.id })
        }
    }

    @Test
    fun `tempo has a shorter version and cruise intervals with the same threshold zone`() {
        val w = all(WorkoutType.TEMPO).maxBy { it.estDurationSec }
        val zone = w.steps.flatMap { if (it is RepeatStep) it.steps else listOf(it as SimpleStep) }.first { it.kind == SimpleStepKind.RUN }.zone
        val o = opts(w)
        val shorter = o.alternatives.first { it.kind == AlternativeKind.SHORTER }
        val similar = o.alternatives.first { it.kind == AlternativeKind.SIMILAR }
        assertTrue(shorter.workout.estDurationSec < w.estDurationSec)
        assertTrue(similar.workout.title.contains("Cruise intervals"))
        val rep = similar.workout.steps.filterIsInstance<RepeatStep>().single()
        assertTrue(rep.times >= 2)
        assertEquals(zone, (rep.steps.first() as SimpleStep).zone)
    }

    @Test
    fun `hills can be done on the flat`() {
        val w = all(WorkoutType.HILLS).first()
        val flat = opts(w).alternatives.first { it.kind == AlternativeKind.SIMILAR }
        assertEquals(WorkoutType.INTERVALS, flat.workout.type)
        assertTrue(flat.workout.steps.filterIsInstance<RepeatStep>().single().steps.none { it.note.orEmpty().contains("Uphill") })
        assertTrue(opts(w).alternatives.size <= 3)
    }

    @Test
    fun `intervals can be run as fartlek with similar time at effort`() {
        val w = all(WorkoutType.INTERVALS).first()
        val f = opts(w).alternatives.first { it.kind == AlternativeKind.SIMILAR }
        assertEquals(WorkoutType.FARTLEK, f.workout.type)
    }

    @Test
    fun `shorter quality keeps the intensity`() {
        val w = all(WorkoutType.INTERVALS).first { (it.steps.filterIsInstance<RepeatStep>().firstOrNull()?.times ?: 0) >= 3 }
        val s = opts(w).alternatives.first { it.kind == AlternativeKind.SHORTER }
        val before = w.steps.filterIsInstance<RepeatStep>().single()
        val after = s.workout.steps.filterIsInstance<RepeatStep>().single()
        assertTrue(after.times < before.times)
        assertEquals(before.steps, after.steps, "each rep is unchanged")
    }

    @Test
    fun `a long run has no substitutes, only shorter versions`() {
        val w = first(WorkoutType.LONG).let { l -> all(WorkoutType.LONG).maxBy { it.plannedKm }.takeIf { it.plannedKm > 0 } ?: l }
        val o = opts(w)
        assertFalse(o.replaceAllowed)
        assertTrue(o.alternatives.isNotEmpty())
        assertTrue(o.alternatives.all { it.kind == AlternativeKind.SHORTER && it.workout.plannedKm < w.plannedKm && it.workout.plannedKm >= 5.0 })
        assertTrue(o.alternatives.zipWithNext().all { (a, b) -> a.workout.plannedKm > b.workout.plannedKm })
        assertNotNull(o.note)
    }

    @Test
    fun `a progression run on the long run day counts as the long run`() {
        val w = all(WorkoutType.PROGRESSION).firstOrNull { Dates.weekday(it.date) == profile.longRunDay } ?: return
        assertFalse(opts(w).replaceAllowed)
        assertTrue(opts(w).alternatives.all { it.kind == AlternativeKind.SHORTER })
    }

    @Test
    fun `a race has no alternatives`() {
        val r = plan.workouts.first { it.raceId != null }
        val o = opts(r)
        assertFalse(o.replaceAllowed)
        assertTrue(o.alternatives.isEmpty())
    }

    @Test
    fun `at most three alternatives for any workout`() {
        assertTrue(plan.workouts.all { opts(it).alternatives.size <= 3 })
    }

    @Test
    fun `find returns the alternative by id`() {
        val w = all(WorkoutType.TEMPO).first()
        val a = opts(w).alternatives.first()
        assertEquals(a, Alternatives.find(w, plan.paces, a.id, profile.longRunDay))
        assertEquals(null, Alternatives.find(w, plan.paces, "nope", profile.longRunDay))
    }
}
