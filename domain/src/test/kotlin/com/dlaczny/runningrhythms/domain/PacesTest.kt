package com.dlaczny.runningrhythms.domain

import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Same cases as the earlier TypeScript prototype's tests, so the port gives the same answers.
class PacesTest {
    @Test
    fun `VDOT matches published reference values`() {
        // Published tables list VDOT 50 for a 19:57 5K and a 3:10:49 marathon.
        assertTrue(abs(PaceMath.vdotFromRace(5000.0, 19 * 60 + 57.0) - 50) < 0.3)
        val marathon = PaceMath.predictRaceTime(50.0, 42195.0)
        assertTrue(abs(marathon - (3 * 3600 + 10 * 60 + 49)) < 90, "predicted ${Durations.formatDuration(marathon)}")
    }

    @Test
    fun `prediction round-trips through VDOT`() {
        val t = PaceMath.predictRaceTime(45.0, 10000.0)
        assertTrue(abs(PaceMath.vdotFromRace(10000.0, t) - 45) < 0.01)
    }

    @Test
    fun `zones are ordered from slowest to fastest`() {
        val p = PaceMath.pacesFromVdot(50.0)
        val order = listOf(
            p.getValue(PaceZone.EASY).slow, p.getValue(PaceZone.EASY).fast, p.getValue(PaceZone.MARATHON).fast,
            p.getValue(PaceZone.HALF).fast, p.getValue(PaceZone.THRESHOLD).fast, p.getValue(PaceZone.TEN_K).fast,
            p.getValue(PaceZone.FIVE_K).fast, p.getValue(PaceZone.INTERVAL).fast, p.getValue(PaceZone.REP).fast,
        )
        for (i in 1 until order.size) assertTrue(order[i] <= order[i - 1], "zone $i is not faster than zone ${i - 1}")
        p.values.forEach { assertTrue(it.fast <= it.slow) }
    }

    @Test
    fun `goal time overrides only the goal race zone`() {
        val base = PaceMath.planPaces(RecentRace(5.0, 1500.0))
        val goal = PaceMath.planPaces(RecentRace(5.0, 1500.0), RaceGoal(RaceDistance.HALF, 6600.0))
        val half = goal.getValue(PaceZone.HALF)
        assertTrue(abs((half.fast + half.slow) / 2.0 - 6600 / 21.0975) <= 1)
        assertEquals(base[PaceZone.THRESHOLD], goal[PaceZone.THRESHOLD])
    }

    @Test
    fun `duration parsing and formatting`() {
        assertEquals(1440, Durations.parseDuration("24:00"))
        assertEquals(6300, Durations.parseDuration("1:45:00"))
        assertNull(Durations.parseDuration("23:75"))
        assertNull(Durations.parseDuration("abc"))
        assertEquals("1:45:00", Durations.formatDuration(6300.0))
        assertEquals("4:35", Durations.formatPace(275.0))
    }
}
