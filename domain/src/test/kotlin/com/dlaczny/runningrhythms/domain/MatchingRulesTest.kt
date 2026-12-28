package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MatchingRulesTest {
    private fun w(id: String, date: String, km: Double) =
        Workout(id, date, WorkoutType.EASY, "Easy", "", listOf(SimpleStep(SimpleStepKind.RUN, distanceM = km * 1000)), km, km * 360)
    private fun run(id: Long, start: String, km: Double) = Activity(id, "Run", start, "running", km * 1000, km * 360, avgHr = 140.0)

    @Test
    fun `a run split in two counts as one workout`() {
        val runs = listOf(run(1, "2027-02-02 07:00:00", 6.0), run(2, "2027-02-02 07:40:00", 4.0))
        val done = Matching.matchActivities(listOf(w("a", "2027-02-02", 10.0)), runs).single()
        assertEquals(1L, done.completedActivityId)
        assertEquals(listOf(2L), done.moreActivityIds)
        val whole = done.run(runs.associateBy { it.id })!!
        assertEquals(10_000.0, whole.distanceM)
        assertEquals(140.0, whole.avgHr!!, 0.001)
        // Matching again changes nothing.
        assertEquals(done, Matching.matchActivities(listOf(done), runs).single())
    }

    @Test
    fun `a second run on top of a complete workout stays separate`() {
        val done = Matching.matchActivities(listOf(w("a", "2027-02-02", 10.0)), listOf(run(1, "2027-02-02 07:00:00", 10.0), run(2, "2027-02-02 18:00:00", 4.0))).single()
        assertNull(done.moreActivityIds)
    }

    @Test
    fun `a workout run a day later counts when that day was free and the run is alike`() {
        val a = w("a", "2027-02-02", 10.0)
        fun id(ws: List<Workout>, km: Double) = Matching.matchActivities(ws, listOf(run(1, "2027-02-03 07:00:00", km))).first().completedActivityId
        assertEquals(1L, id(listOf(a), 10.4))
        assertNull(id(listOf(a), 6.0))
        assertNull(id(listOf(a, w("b", "2027-02-03", 6.0)), 10.0))
        assertNull(id(listOf(a.copy(raceId = "r")), 10.0))
        assertNull(id(listOf(a.copy(skipped = "x")), 10.0))
    }
}
