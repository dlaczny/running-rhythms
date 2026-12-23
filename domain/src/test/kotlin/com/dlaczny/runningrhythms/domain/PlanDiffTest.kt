package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlanDiffTest {
    private val r = Race(id = "m", name = "Marathon", date = "2027-10-17", distance = RaceDistance.MARATHON, goalTimeSec = 14400.0, priority = RacePriority.A)
    private val before = Snapshot(races = listOf(r))
    private val after = Snapshot(races = listOf(r.copy(goalTimeSec = 14100.0), Race(id = "t", name = null, date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.B)))

    @Test
    fun `lists race and setting changes in English by default`() {
        val lines = PlanDiff.lines(before, after)
        assertTrue(lines.any { it.startsWith("Race changed: Marathon") && "4:00:00" in it && "3:55:00" in it }, lines.toString())
        assertTrue(lines.any { it.startsWith("Race added: Half marathon") && "training race" in it }, lines.toString())
    }

    @Test
    fun `lists race and setting changes in Polish`() {
        val lines = PlanDiff.lines(before.copy(races = listOf(r.copy(name = "Maraton"))), after, lang = Lang.PL)
        assertTrue(lines.any { it.startsWith("Start zmieniony: Maraton") && "4:00:00" in it && "3:55:00" in it }, lines.toString())
        assertTrue(lines.any { it.startsWith("Start dodany:") && "treningowy" in it }, lines.toString())
    }
}
