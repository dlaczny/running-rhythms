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
        assertEquals(LocalDateTime.of(2026, 12, 23, 7, 0), Notifications.nextWorkout(s, LocalDateTime.of(2026, 12, 23, 6, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 24, 7, 0), Notifications.nextWorkout(s, LocalDateTime.of(2026, 12, 23, 7, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 24, 7, 0), Notifications.nextWorkout(s, LocalDateTime.of(2026, 12, 23, 20, 0)))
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
        assertNull(Notifications.nextWorkout(NotificationSettings(), LocalDateTime.of(2026, 12, 23, 6, 0)))
        assertNull(Notifications.nextWeekly(NotificationSettings(), LocalDateTime.of(2026, 12, 23, 6, 0)))
        assertNotNull(NotificationSettings(workoutTime = "x").problem())
        assertNotNull(NotificationSettings(weeklyDay = 7).problem())
        assertNull(s.problem())
    }
}
