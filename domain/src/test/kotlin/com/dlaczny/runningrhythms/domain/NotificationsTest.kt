package com.dlaczny.runningrhythms.domain

import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NotificationsTest {
    private val s = NotificationSettings(workoutEnabled = true, workoutTime = "07:00", weeklyEnabled = true, weeklyDay = 0, weeklyTime = "08:30")

    @Test
    fun `parses valid and rejects invalid times`() {
        assertNotNull(Notifications.parseTime("7:05"))
        assertNull(Notifications.parseTime("24:00"))
        assertNull(Notifications.parseTime("07:60"))
        assertNull(Notifications.parseTime("abc"))
    }

    @Test
    fun `daily reminder is today when still ahead, otherwise tomorrow`() {
        assertEquals(LocalDateTime.of(2026, 12, 23, 7, 0), Notifications.nextDaily(true, "07:00", LocalDateTime.of(2026, 12, 23, 6, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 24, 7, 0), Notifications.nextDaily(true, "07:00", LocalDateTime.of(2026, 12, 23, 7, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 24, 7, 0), Notifications.nextDaily(true, "07:00", LocalDateTime.of(2026, 12, 23, 20, 0)))
    }

    @Test
    fun `weekly check lands on the chosen weekday`() {
        // 2026-12-23 is a Wednesday; next Monday is 2026-12-28.
        assertEquals(LocalDateTime.of(2026, 12, 28, 8, 30), Notifications.nextWeekly(s, LocalDateTime.of(2026, 12, 23, 12, 0)))
        // On Monday before the time: today; after: next week.
        assertEquals(LocalDateTime.of(2026, 12, 28, 8, 30), Notifications.nextWeekly(s, LocalDateTime.of(2026, 12, 28, 8, 0)))
        assertEquals(LocalDateTime.of(2027, 1, 4, 8, 30), Notifications.nextWeekly(s, LocalDateTime.of(2026, 12, 28, 9, 0)))
    }

    @Test
    fun `disabled means nothing scheduled and bad values are reported`() {
        assertNull(Notifications.nextDaily(false, "07:00", LocalDateTime.of(2026, 12, 23, 6, 0)))
        assertNull(Notifications.nextWeekly(NotificationSettings(weeklyEnabled = false), LocalDateTime.of(2026, 12, 23, 6, 0)))
        assertNotNull(NotificationSettings(workoutTime = "x").problem())
        assertNotNull(NotificationSettings(weeklyDay = 7).problem())
        assertNull(s.problem())
    }

    private val today = "2026-12-23"
    private val yesterday = "2026-12-22"
    private val race = Race("r1", null, "2026-12-30", RaceDistance.TEN_K, 3000.0, RacePriority.A)
    private val base = Generator.generatePlan(
        Profile(
            name = "", races = listOf(race.copy(date = "2027-04-18")), recentRace = RecentRace(10.0, 3000.0), currentWeeklyKm = 30.0, longestRecentRunKm = 12.0,
            runDays = listOf(1, 3, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-21",
        ),
    )
    private fun workout(date: IsoDate, id: String = date) = base.workouts.first { it.raceId == null }.copy(id = id, date = date)
    private fun plan(vararg w: Workout) = base.copy(workouts = w.toList())

    @Test
    fun `a workout is reminded about only while it is open`() {
        val w = workout(today)
        assertEquals(w, Notifications.workoutToRemind(plan(w), today, true))
        assertNull(Notifications.workoutToRemind(plan(w), yesterday, true))
        assertNull(Notifications.workoutToRemind(plan(w.copy(skipped = "skipped")), today, true))
        assertNull(Notifications.workoutToRemind(plan(w.copy(completedActivityId = 1)), today, true))
    }

    @Test
    fun `race day is left to the race notification unless that one is off`() {
        val w = workout(today).copy(raceId = "r1")
        assertNull(Notifications.workoutToRemind(plan(w), today, true))
        assertEquals(w, Notifications.workoutToRemind(plan(w), today, false))
    }

    @Test
    fun `no workout reminders while ill or away`() {
        val p = plan(workout(today), workout(yesterday))
        val quiet = listOf(
            p.copy(sickDays = listOf(today)),
            p.copy(recovery = listOf(RecoveryPeriod("i", yesterday, 2, 5))),
            p.copy(profile = p.profile.copy(timeOff = listOf(TimeOff("t", yesterday, today)))),
        )
        for (q in quiet) {
            assertNull(Notifications.workoutToRemind(q, today, true))
            assertNull(Notifications.missedYesterday(q, today))
        }
    }

    @Test
    fun `only yesterday's open workout counts as missed`() {
        val w = workout(yesterday)
        assertEquals(w, Notifications.missedYesterday(plan(w), today))
        assertNull(Notifications.missedYesterday(plan(w.copy(completedActivityId = 1)), today))
        assertNull(Notifications.missedYesterday(plan(w.copy(skipped = "skipped")), today))
        assertNull(Notifications.missedYesterday(plan(workout("2026-12-21"), workout(today)), today))
    }

    @Test
    fun `races are announced seven days ahead, the day before and on the day`() {
        fun days(d: IsoDate) = Notifications.raceNotices(listOf(race), d).map { it.daysLeft }
        assertEquals(listOf(7), days("2026-12-23"))
        assertEquals(emptyList<Int>(), days("2026-12-24"))
        assertEquals(listOf(1), days("2026-12-29"))
        assertEquals(listOf(0), days("2026-12-30"))
        assertEquals(emptyList<Int>(), days("2026-12-31"))
    }

    @Test
    fun `runs are looked for in the daytime until today's workout has one`() {
        val w = workout(today)
        fun check(p: Plan, hour: Int) = Notifications.shouldCheckForRun(p, LocalDateTime.of(2026, 12, 23, hour, 30))
        assertEquals(listOf(false, true, true, false), listOf(5, 6, 21, 22).map { check(plan(w), it) })
        assertEquals(false, check(plan(w.copy(completedActivityId = 1)), 12))
        assertEquals(false, check(plan(workout(yesterday)), 12))
    }

    @Test
    fun `newly done are recent workouts that just got their run`() {
        val old = workout("2026-12-20"); val a = workout(yesterday); val b = workout(today)
        val before = plan(old, a.copy(completedActivityId = 1), b)
        val after = plan(old.copy(completedActivityId = 3), a.copy(completedActivityId = 1), b.copy(completedActivityId = 2))
        assertEquals(listOf(today), Notifications.newlyDone(before, after, today).map { it.id })
    }

    @Test
    fun `settings saved by 1_0_0 keep the runner's choices`() {
        // Defaults were left out of the JSON then, so a missing switch means off.
        val old = kotlinx.serialization.json.Json.decodeFromString(LegacyNotificationSettings.serializer(), """{"workoutEnabled":true,"workoutTime":"06:15"}""").upgrade()
        assertEquals(NotificationSettings(workoutTime = "06:15", weeklyEnabled = false), old)
    }
}
