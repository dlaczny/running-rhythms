package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WatchTest {
    private val today = "2027-02-01"
    private fun w(id: String, date: String) =
        Workout(id, date, WorkoutType.EASY, "Easy", "", listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 5000.0)), 5.0, 1800.0)
    private fun Workout.sent(id: Long) = copy(garmin = GarminLink(id, date, "t", Watch.contentKey(this)))
    private fun plan(vararg ws: Workout) = Plan(createdAt = "t", profile = Profile(
        name = "", races = emptyList(), recentRace = RecentRace(10.0, 2820.0), currentWeeklyKm = 30.0, longestRecentRunKm = 15.0,
        runDays = listOf(1, 3), longRunDay = 3, level = Level.INTERMEDIATE, startDate = "2027-01-01"), paces = emptyMap(), weeks = emptyList(), workouts = ws.toList())
    private fun todo(p: Plan, auto: Boolean = false, q: WatchQueue = WatchQueue()) = Watch.todo(p, today, WatchSettings(auto), q)

    @Test
    fun `a change on the same day makes the copy on the watch outdated`() {
        val a = w("a", "2027-02-02").sent(1)
        assertEquals(WatchState.CURRENT, Watch.state(a))
        assertEquals(WatchState.CURRENT, Watch.state(a.copy(note = "legs")))
        val shorter = a.copy(steps = listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 3000.0)))
        assertEquals(WatchState.OUTDATED, Watch.state(shorter))
        assertEquals(WatchState.OUTDATED, Watch.state(a.movedTo("2027-02-03")))
        assertEquals(listOf("a"), todo(plan(shorter)).send.map { it.id })
        assertTrue(todo(plan(a)).isEmpty)
    }

    @Test
    fun `workouts never sent go out only when asked for`() {
        val p = plan(w("a", "2027-02-07"), w("b", "2027-02-08"), w("old", "2027-01-30"))
        assertTrue(todo(p).isEmpty)
        assertEquals(listOf("a"), todo(p, auto = true).send.map { it.id })
        assertEquals(listOf("a", "b"), todo(p, q = WatchQueue(sendUntil = "2027-02-08")).send.map { it.id })
    }

    @Test
    fun `skipped workouts leave the calendar, done ones are left alone`() {
        val skipped = w("a", "2027-02-02").sent(1).copy(skipped = "x")
        val done = w("b", "2027-02-01").sent(2).copy(completedActivityId = 5, title = "Changed")
        val t = todo(plan(skipped, done), auto = true)
        assertEquals(listOf("a"), t.takeOff.map { it.id })
        assertTrue(t.send.isEmpty())
    }

    @Test
    fun `workouts that left the plan are deleted, but never one still in it`() {
        val a = w("a", "2027-02-02").sent(1)
        val b = w("b", "2027-02-03").sent(2)
        assertEquals(listOf(2L), Watch.orphans(plan(a, b), plan(a), today))
        assertEquals(listOf(2L), todo(plan(a), q = WatchQueue(remove = listOf(1, 2))).orphans)
        val back = Watch.distrustOldLinks(plan(a, b), plan(a))
        assertEquals(listOf(WatchState.CURRENT, WatchState.OUTDATED), back.workouts.map(Watch::state))
    }
}
