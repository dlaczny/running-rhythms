package com.dlaczny.runningrhythms.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.Serializable

/**
 * Which notifications the phone sends, and when. Times are "HH:mm" on the phone's clock,
 * [weeklyDay] is 0 = Monday … 6 = Sunday. Everything but the evening-before reminder is on by default.
 */
@Serializable
data class NotificationSettings(
    /** Today's workout, on days that have one. */
    val workoutEnabled: Boolean = true,
    val workoutTime: String = "07:00",
    /** Tomorrow's workout, the evening before. */
    val tomorrowEnabled: Boolean = false,
    val tomorrowTime: String = "20:00",
    /** A summary when a synced run completes a planned workout. */
    val doneEnabled: Boolean = true,
    /** On a finished workout, a button that copies its title and opens Strava (only when Strava is installed). */
    val stravaTitle: Boolean = true,
    /** Yesterday's workout has no run: move it or skip it. */
    val missedEnabled: Boolean = true,
    val missedTime: String = "09:00",
    /** A race in seven days, tomorrow and today. */
    val raceEnabled: Boolean = true,
    val raceTime: String = "07:00",
    /** The weekly plan check. */
    val weeklyEnabled: Boolean = true,
    val weeklyDay: Int = 0,
    val weeklyTime: String = "08:00",
    /** Garmin wants a new sign-in, so runs no longer arrive. */
    val garminEnabled: Boolean = true,
    /** A pair of shoes has fewer than [shoesKm] kilometres left to its replacement mileage; once per pair. */
    val shoesEnabled: Boolean = true,
    val shoesTime: String = "10:00",
    val shoesKm: Int = 100,
    /** The suggested hour for a run, added to the workout reminders. */
    val bestTime: BestTimeSettings = BestTimeSettings(),
) {
    val anyEnabled: Boolean
        get() = workoutEnabled || tomorrowEnabled || doneEnabled || missedEnabled || raceEnabled || weeklyEnabled || garminEnabled || shoesEnabled

    /** Null when the settings are valid, otherwise what is wrong. */
    fun problem(): String? {
        for ((name, time) in listOf("workout" to workoutTime, "tomorrow" to tomorrowTime, "missed" to missedTime, "race" to raceTime, "weekly" to weeklyTime, "shoes" to shoesTime)) {
            if (Notifications.parseTime(time) == null) return "$name time must be HH:mm (00:00–23:59)"
        }
        if (weeklyDay !in 0..6) return "weekly day must be 0 (Monday) to 6 (Sunday)"
        if (shoesKm !in 1..1000) return "shoes km must be 1 to 1000"
        return bestTime.problem()
    }

    /** The evening check also runs without the evening reminder, for a run best done before the morning one. */
    val eveningCheck: Boolean get() = tomorrowEnabled || (workoutEnabled && bestTime.active)
}

/**
 * The settings as versions up to 1.0.0 stored them: two reminders, both off unless turned on, and
 * default values left out of the JSON. Read once to carry the runner's own choices over.
 */
@Serializable
data class LegacyNotificationSettings(
    val workoutEnabled: Boolean = false,
    val workoutTime: String = "07:00",
    val weeklyEnabled: Boolean = false,
    val weeklyDay: Int = 0,
    val weeklyTime: String = "08:00",
) {
    fun upgrade() = NotificationSettings(
        workoutEnabled = workoutEnabled, workoutTime = workoutTime,
        weeklyEnabled = weeklyEnabled, weeklyDay = weeklyDay, weeklyTime = weeklyTime,
    )
}

/** A race the runner is told about today, [daysLeft] days ahead (7, 1 or 0). */
data class RaceNotice(val race: Race, val daysLeft: Int)

/** A pair of shoes to be replaced soon. */
data class ShoeNotice(val shoe: Shoe, val forecast: ShoeForecast)

object Notifications {
    /** Hours of the day in which the phone looks for a finished run in the background. */
    private val CHECK_HOURS = 6..21
    private val RACE_DAYS = listOf(0, 1, 7)

    /** "07:30" -> 07:30; null for anything that is not a valid time of day. */
    fun parseTime(s: String): LocalTime? {
        val m = Regex("""(\d{1,2}):(\d{2})""").matchEntire(s.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    /** The next moment (strictly after [now]) a daily notification at [time] is due; null when it is off. */
    fun nextDaily(enabled: Boolean, time: String, now: LocalDateTime): LocalDateTime? {
        if (!enabled) return null
        val t = parseTime(time) ?: return null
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

    /** True while the runner is ill or away: no workout reminders on such a day. */
    fun paused(plan: Plan, date: IsoDate): Boolean =
        plan.sickDays.orEmpty().contains(date) ||
            plan.recovery.orEmpty().any { date >= it.from && date <= it.illnessEnd } ||
            plan.profile.timeOff.orEmpty().any { date >= it.from && date <= it.to }

    private fun Workout.open() = skipped == null && completedActivityId == null

    /**
     * The workout to remind about on [date]: the first one still open (not skipped, no run linked), or
     * null. A race day is left to the race notification when that one is on ([racesAnnounced]).
     */
    fun workoutToRemind(plan: Plan, date: IsoDate, racesAnnounced: Boolean): Workout? =
        if (paused(plan, date)) null
        else plan.workouts.firstOrNull { it.date == date && it.open() && !(racesAnnounced && it.raceId != null) }

    /** Yesterday's workout with no run, or null. Only trustworthy right after a successful sync. */
    fun missedYesterday(plan: Plan, today: IsoDate): Workout? {
        val yesterday = Dates.addDays(today, -1)
        if (paused(plan, today) || paused(plan, yesterday)) return null
        return Reschedule.missed(plan, today, lookbackDays = 1).firstOrNull()
    }

    /** Races to announce [today]: seven days ahead, the day before and on the day. Nearest first. */
    fun raceNotices(races: List<Race>, today: IsoDate): List<RaceNotice> =
        races.map { RaceNotice(it, Dates.daysBetween(today, it.date)) }.filter { it.daysLeft in RACE_DAYS }.sortedBy { it.daysLeft }

    /**
     * Shoes with fewer than [belowKm] kilometres left that were not [announced] yet, and what to remember as announced
     * afterwards: the replacement mileage per shoe id. Another limit, or leaving the range, makes a shoe news again.
     */
    fun shoeNotices(data: ShoeData, activities: List<Activity>, plan: Plan?, today: IsoDate, belowKm: Int, announced: Map<String, Double>): Pair<List<ShoeNotice>, Map<String, Double>> {
        val low = data.shoes.mapNotNull { s -> data.forecast(s, activities, plan, today)?.takeIf { it.kmLeft < belowKm }?.let { ShoeNotice(s, it) } }
        return low.filter { announced[it.shoe.id] != it.shoe.retireAtKm } to low.associate { it.shoe.id to it.shoe.retireAtKm!! }
    }

    /** Whether to look for a finished run now: in the daytime, while today's workout has none. */
    fun shouldCheckForRun(plan: Plan, now: LocalDateTime): Boolean {
        val today = now.toLocalDate().toString()
        return now.hour in CHECK_HOURS && plan.workouts.any { it.date == today && it.open() }
    }

    /** Workouts that got their run between [before] and [after], from the last two days only. */
    fun newlyDone(before: Plan, after: Plan, today: IsoDate): List<Workout> {
        val open = before.workouts.filter { it.completedActivityId == null }.map { it.id }.toSet()
        val since = Dates.addDays(today, -1)
        return after.workouts.filter { it.id in open && it.completedActivityId != null && it.date >= since }
    }
}
