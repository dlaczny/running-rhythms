package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GoalMinimumTest {
    private val fitness = PaceMath.pacesFromVdot(45.0)
    private val marathon = fitness.getValue(PaceZone.MARATHON)

    @Test
    fun `a goal slower than current fitness does not slow the plan down`() {
        val slow = PaceMath.withGoal(fitness, RaceGoal(RaceDistance.MARATHON, 4 * 3600.0))
        assertEquals(marathon, slow.getValue(PaceZone.MARATHON))
    }

    @Test
    fun `a goal faster than current fitness sets the race pace`() {
        val fast = PaceMath.withGoal(fitness, RaceGoal(RaceDistance.MARATHON, 3 * 3600.0))
        assertTrue(fast.getValue(PaceZone.MARATHON).slow < marathon.fast)
    }
}
