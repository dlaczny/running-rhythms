package com.dlaczny.runningrhythms.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.Serializable

/**
 * When the phone reminds the runner: today's workout (every day that has one) and the weekly
 * plan check (on [weeklyDay], 0 = Monday … 6 = Sunday). Times are "HH:mm" on the phone's clock.
 * Both are off until the runner (or the AI) turns them on.
 */
@Serializable
data class NotificationSettings(
    val workoutEnabled: Boolean = false,
    val workoutTime: String = "07:00",
    val weeklyEnabled: Boolean = false,
    val weeklyDay: Int = 0,
    val weeklyTime: String = "08:00",
) {
    /** Null when the settings are valid, otherwise what is wrong. */
    fun problem(): String? = when {
        Notifications.parseTime(workoutTime) == null -> "workout time must be HH:mm (00:00–23:59)"
        Notifications.parseTime(weeklyTime) == null -> "weekly time must be HH:mm (00:00–23:59)"
        weeklyDay !in 0..6 -> "weekly day must be 0 (Monday) to 6 (Sunday)"
        else -> null
    }
}

object Notifications {
    /** "07:30" -> 07:30; null for anything that is not a valid time of day. */
    fun parseTime(s: String): LocalTime? {
        val m = Regex("""(\d{1,2}):(\d{2})""").matchEntire(s.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    /** The next moment (strictly after [now]) the daily workout reminder is due; null when it is off. */
    fun nextWorkout(s: NotificationSettings, now: LocalDateTime): LocalDateTime? {
        if (!s.workoutEnabled) return null
        val t = parseTime(s.workoutTime) ?: return null
        val today = LocalDateTime.of(now.toLocalDate(), t)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    /** The next moment the weekly plan check is due; null when it is off. */
    fun nextWeekly(s: NotificationSettings, now: LocalDateTime): LocalDateTime? {
        if (!s.weeklyEnabled || s.weeklyDay !in 0..6) return null
        val t = parseTime(s.weeklyTime) ?: return null
        val date: LocalDate = now.toLocalDate()
        var d = date.plusDays(((s.weeklyDay - (date.dayOfWeek.value - 1) + 7) % 7).toLong())
        var at = LocalDateTime.of(d, t)
        if (!at.isAfter(now)) { d = d.plusDays(7); at = LocalDateTime.of(d, t) }
        return at
    }

    /** The workout the reminder is about: today's first one that is still open (not skipped, no run linked), or null. */
    fun todaysOpenWorkout(plan: Plan, today: IsoDate): Workout? =
        plan.workouts.firstOrNull { it.date == today && it.skipped == null && it.completedActivityId == null }
}
