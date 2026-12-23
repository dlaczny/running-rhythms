package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** A typical season: a training half in April, a half to race in June, a marathon in October. */
class SeasonTest {
    private val april = Race("apr", "Półmaraton kwiecień", "2027-04-18", RaceDistance.HALF, priority = RacePriority.B)
    private val june = Race("jun", "Półmaraton czerwiec", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val october = Race("oct", "Maraton", "2027-10-17", RaceDistance.MARATHON, 14400.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(april, june, october), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0,
        longestRecentRunKm = 15.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(RecentRace(10.0, 2820.0)),
    )
    private val plan = Generator.generatePlan(profile)
    private fun weekOf(d: IsoDate) = plan.workouts.filter { Dates.mondayOf(it.date) == Dates.mondayOf(d) }

    @Test
    fun `replanning keeps hand-made swaps unless told to overwrite them`() {
        val today = "2027-02-03"
        val swap = plan.workouts.first { it.date > today && it.type == WorkoutType.EASY }
        val mine = swap.copy(title = "Moja zamiana", manual = true)
        val old = plan.copy(workouts = plan.workouts.map { if (it.id == swap.id) mine else it })
        assertEquals(listOf(mine), Replan.manualChanges(old, today))
        val kept = Replan.regenerate(old, profile, listOf(june, october), today, emptyList())
        assertEquals(mine, kept.plan.workouts.single { it.date == swap.date })
        assertEquals(1, kept.keptManual.size)
        val over = Replan.regenerate(old, profile, listOf(june, october), today, emptyList(), keepManual = false)
        assertTrue(over.plan.workouts.none { it.manual })
    }

    @Test
    fun `the training half replaces the long run with easy days before it`() {
        val week = weekOf(april.date)
        assertTrue(week.none { it.type == WorkoutType.LONG }, "no separate long run in the tune-up week")
        val race = week.single { it.type == WorkoutType.RACE }
        assertTrue(race.title.startsWith("Tune-up race"))
        assertTrue(race.plannedKm > 21.5, "warm-up and cool-down around the race")
        // The two days before the race are easy; the one quality session is four or more days out.
        val before = week.filter { it.date < april.date }
        val hard = before.filter { it.type != WorkoutType.EASY }
        assertTrue(hard.all { Dates.daysBetween(it.date, april.date) >= 4 }, "no hard session in the three days before: $hard")
        assertTrue(before.filter { Dates.daysBetween(it.date, april.date) <= 3 }.all { it.type == WorkoutType.EASY })
    }

    @Test
    fun `both target races get a taper and the marathon block follows a recovery week`() {
        val juneWeek = plan.weeks.first { it.start == Dates.mondayOf(june.date) }
        assertEquals(Phase.TAPER, juneWeek.phase)
        val after = plan.weeks.first { it.start == Dates.addDays(juneWeek.start, 7) }
        assertEquals(Phase.RECOVERY, after.phase)
        assertEquals(Phase.TAPER, plan.weeks.last().phase)
        assertEquals(october.date, plan.workouts.last().date)
    }

    @Test
    fun `replanning keeps the past and rebuilds from today`() {
        val today = "2027-02-03"
        val done = plan.workouts.first { it.date < today }.copy(completedActivityId = 1L)
        val old = plan.copy(workouts = plan.workouts.map { if (it.id == done.id) done else it })
        val races = listOf(june, october) // the April race was dropped
        val r = Replan.regenerate(old, profile, races, today, emptyList())
        assertTrue(r.plan.workouts.filter { it.date < today }.map { it.id }.containsAll(old.workouts.filter { it.date < today }.map { it.id }))
        assertFalse(r.plan.workouts.any { it.raceId == april.id })
        assertEquals(profile.startDate, r.plan.profile.startDate, "keeps the plan's first week")
        assertTrue(r.outside.isEmpty())
    }

    @Test
    fun `races beyond two years wait outside the plan`() {
        val far = Race("far", null, "2029-04-15", RaceDistance.MARATHON, priority = RacePriority.A)
        val r = Replan.regenerate(plan, profile, listOf(june, october, far), "2027-01-10", emptyList())
        assertEquals(listOf(far), r.outside)
        assertEquals(october.date, r.plan.workouts.last().date)
    }

    @Test
    fun `no upcoming race means nothing to plan`() {
        assertThrows<PlanInputException> { Replan.regenerate(plan, profile, listOf(april), "2027-05-01", emptyList()) }
    }
}
