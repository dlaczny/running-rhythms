package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RaceForecastTest {
    private val recent = RecentRace(10.0, 2820.0)
    private val june = Race("jun", "Half", "2027-06-20", RaceDistance.HALF, 6300.0, RacePriority.A)
    private val october = Race("oct", "Marathon", "2027-10-17", RaceDistance.MARATHON, 14400.0, RacePriority.A)
    private val profile = Profile(
        name = "", races = listOf(june, october), recentRace = recent, currentWeeklyKm = 30.0, longestRecentRunKm = 15.0,
        runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        paceState = PaceStates.fromRecentRace(recent),
    )
    private val plan = Generator.generatePlan(profile)
    private val today = "2027-01-04"

    @Test
    fun `forecasts only upcoming races, soonest first, with today and race day times`() {
        val past = Race("old", null, "2026-11-01", RaceDistance.TEN_K, null, RacePriority.B)
        val f = RaceForecasts.forPlan(plan, listOf(october, past, june), today)
        assertEquals(listOf("jun", "oct"), f.map { it.raceId })
        for (x in f) {
            assertNotNull(x.nowSec)
            assertNotNull(x.raceDaySec)
            assertTrue(x.raceDaySec!! <= x.nowSec!!, "fitness is expected to improve")
        }
        assertEquals(Dates.daysBetween(today, june.date), f[0].daysToRace)
    }

    @Test
    fun `verdict follows the gap between forecast and goal`() {
        val base = RaceForecasts.forPlan(plan, listOf(june), today).single().raceDaySec!!
        fun verdict(goal: Double?) = RaceForecasts.forPlan(plan, listOf(june.copy(goalTimeSec = goal)), today).single().verdict
        assertEquals("comfortable", verdict(base * 1.05))
        assertEquals("on_target", verdict(base * 1.01))
        assertEquals("within_reach", verdict(base * 0.99))
        assertEquals("stretch", verdict(base * 0.96))
        assertEquals("unrealistic", verdict(base * 0.90))
        assertEquals("no_goal", verdict(null))
    }

    @Test
    fun `gap and text are reported and localised`() {
        val base = RaceForecasts.forPlan(plan, listOf(june), today).single().raceDaySec!!
        val r = june.copy(goalTimeSec = base * 0.90)
        val en = RaceForecasts.forPlan(plan, listOf(r), today).single()
        assertTrue(en.gapToGoalSec!! > 0 && en.gapPercent!! > 5.0)
        assertTrue(en.text.contains("unlikely"))
        assertTrue(RaceForecasts.forPlan(plan, listOf(r), today, Lang.PL).single().text.contains("mało realny"))
    }

    @Test
    fun `a plan without fitness values gives no_data`() {
        val bare = plan.copy(weeks = plan.weeks.map { it.copy(speedVdot = null, enduranceVdot = null) })
        val f = RaceForecasts.forPlan(bare, listOf(june), today).single()
        assertEquals("no_data", f.verdict)
        assertEquals(null, f.raceDaySec)
    }
}
