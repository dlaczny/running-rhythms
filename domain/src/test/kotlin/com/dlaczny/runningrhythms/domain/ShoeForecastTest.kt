package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShoeForecastTest {
    private val today = "2027-01-04"

    private fun workout(id: String, date: String, type: WorkoutType, km: Double) = Workout(id, date, type, id, "", emptyList(), km, km * 360)
    private fun run(id: Long, start: String, km: Double) = Activity(id, "Run", start, "running", km * 1000, km * 360)

    private val base = Generator.generatePlan(
        Profile(
            name = "T", races = listOf(Race(id = "r", name = "H", date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)),
            recentRace = RecentRace(5.0, 1440.0), currentWeeklyKm = 25.0, longestRecentRunKm = 12.0,
            runDays = listOf(1, 3, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2027-01-04",
        ),
    )

    private fun plan(vararg w: Workout) = base.copy(workouts = w.toList())

    private val daily = Shoe("d", "Daily", startKm = 480.0, retireAtKm = 500.0, countFrom = "2027-01-01 12:00:00")
    private val fast = Shoe("f", "Fast", startKm = 0.0, retireAtKm = 500.0, countFrom = "2027-01-01 12:00:00")
    private val data = ShoeData(
        listOf(daily, fast),
        listOf(ShoeRecommendation("d", emptyList(), "all"), ShoeRecommendation("f", listOf(WorkoutType.TEMPO), "quick")),
    )

    @Test
    fun `the limit falls on the planned run that reaches it, counting only runs advised for the shoe`() {
        val p = plan(
            workout("late", "2027-01-12", WorkoutType.LONG, 15.0), workout("a", "2027-01-05", WorkoutType.EASY, 8.0),
            workout("t", "2027-01-07", WorkoutType.TEMPO, 10.0), workout("missed", "2027-01-02", WorkoutType.EASY, 30.0),
            workout("s", "2027-01-08", WorkoutType.EASY, 30.0).copy(skipped = "sick"),
        )
        val f = data.forecast(daily, emptyList(), p, today)!!
        assertEquals("2027-01-12", f.replaceDate)
        assertEquals(20.0, f.kmLeft)
        assertEquals(23.0, f.plannedKm)
        assertFalse(f.worn)
        val g = data.forecast(fast, emptyList(), p, today)!!
        assertNull(g.replaceDate)
        assertEquals(10.0, g.plannedKm)
        assertEquals("2027-01-12", g.planEnd)
    }

    @Test
    fun `runs with no shoe recorded are expected by the advice, but only later than the starting mileage`() {
        val runs = listOf(run(1, "2027-01-01 08:00:00", 9.0), run(2, "2027-01-02 08:00:00", 8.0), run(3, "2027-01-03 08:00:00", 6.0), run(4, "2027-01-03 18:00:00", 5.0))
        val p = plan(workout("t", "2027-01-03", WorkoutType.TEMPO, 6.0).copy(completedActivityId = 3))
        val d = data.copy(runShoes = mapOf("4" to "d"))
        val f = d.forecast(daily, runs, p, today)!!
        assertEquals(8.0, f.unrecordedKm)
        assertEquals(493.0, f.km)
        assertEquals(6.0, d.forecast(fast, runs, p, today)!!.unrecordedKm)
        assertEquals(0.0, d.forecast(daily.copy(countFrom = null), runs, p, today)!!.unrecordedKm)
    }

    @Test
    fun `shoes advised for the same runs share them`() {
        val d = data.copy(recommendations = listOf(ShoeRecommendation("d", emptyList(), "x"), ShoeRecommendation("f", emptyList(), "x")))
        assertEquals(5.0, d.forecast(daily, emptyList(), plan(workout("a", "2027-01-05", WorkoutType.EASY, 10.0)), today)!!.plannedKm)
    }

    @Test
    fun `no forecast without a limit or for retired shoes, and a passed limit has no date`() {
        assertNull(data.forecast(daily.copy(retireAtKm = null), emptyList(), null, today))
        assertNull(data.forecast(daily.copy(retired = true), emptyList(), null, today))
        val worn = data.forecast(daily.copy(startKm = 510.0), emptyList(), plan(workout("a", "2027-01-05", WorkoutType.EASY, 8.0)), today)!!
        assertTrue(worn.worn)
        assertNull(worn.replaceDate)
    }

    @Test
    fun `each pair is announced once, and again after its limit changes`() {
        fun due(d: ShoeData, below: Int, seen: Map<String, Double>) = Notifications.shoeNotices(d, emptyList(), null, today, below, seen)
        assertTrue(due(data, 20, emptyMap()).first.isEmpty()) // exactly 20 left is not fewer than 20
        val (first, seen) = due(data, 100, emptyMap())
        assertEquals(listOf("d"), first.map { it.shoe.id })
        assertTrue(due(data, 100, seen).first.isEmpty())
        val more = data.copy(shoes = listOf(daily.copy(retireAtKm = 550.0), fast))
        assertEquals(1, due(more, 100, seen).first.size)
        assertTrue(due(data, 10, seen).second.isEmpty())
    }

    @Test
    fun `the time of the starting mileage is noted for new shoes and a changed mileage only`() {
        val now = "2027-02-01 10:00:00"
        val next = ShoeData(listOf(daily.copy(name = "Renamed"), fast.copy(startKm = 50.0), Shoe("n", "New"))).stamped(data, now)
        assertEquals(listOf(daily.countFrom, now, now), next.shoes.map { it.countFrom })
    }
}
