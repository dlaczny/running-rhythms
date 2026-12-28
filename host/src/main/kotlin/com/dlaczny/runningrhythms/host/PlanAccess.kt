package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Lang
import com.dlaczny.runningrhythms.domain.NotificationSettings

/** One entry of the change log, as the AI and the screen see it. */
data class ChangeInfo(val id: Long, val at: String, val author: String, val summary: String, val undone: Boolean, val diff: List<String> = emptyList())

/**
 * What the host server needs from the phone's storage. The app implements it on top of its
 * repository; tests use an in-memory copy.
 */
interface PlanAccess {
    /** The language generated plan text (guide, comparisons, alternatives, regenerated plans) is written in. */
    val lang: Lang get() = Lang.EN

    suspend fun plan(): Plan?

    suspend fun activities(): List<Activity>

    /** Saves [plan] right away and logs it as an AI change, with the previous plan kept for undo. */
    suspend fun saveByAi(plan: Plan, summary: String)

    /** The latest [limit] log entries, newest first; with [withDiff], what each one changed. */
    suspend fun changes(limit: Int, withDiff: Boolean = false): List<ChangeInfo>

    /** Brings back the plan and races as they were before change [id], undoing it and every later change. */
    suspend fun undo(id: Long)

    /** The race list the plan is built from, past and future. */
    suspend fun races(): List<Race>

    /** Saves the race list and logs it as an AI change. The plan stays as it is until regenerated. */
    suspend fun saveRacesByAi(races: List<Race>, summary: String)

    /** The runner's shoes, the AI's recommendations for them and which runs were done in which shoe. */
    suspend fun shoes(): com.dlaczny.runningrhythms.domain.ShoeData

    /** Saves the shoe data and logs [summary] as an AI change, keeping the shoes as they were so the change can be undone. */
    suspend fun saveShoesByAi(data: com.dlaczny.runningrhythms.domain.ShoeData, summary: String)

    /** Rebuilds the plan from the race list from today on, as an AI change. Returns what happened. */
    suspend fun regenerateByAi(summary: String, keepManual: Boolean = true): String

    /** Rebuilds the plan from today as if the runner currently ran [weeklyKm] a week (instead of continuing the planned volume), as an AI change. */
    suspend fun regenerateFromActualByAi(summary: String, weeklyKm: Double, keepManual: Boolean = true): String

    /** Saves new training settings and rebuilds the plan from today with them, as an AI change. */
    suspend fun updateProfileByAi(profile: Profile, summary: String): String

    /** What Pace Insights remembers: where monitoring restarted and the offers accepted or declined. */
    suspend fun insightsState(): com.dlaczny.runningrhythms.domain.InsightsState = com.dlaczny.runningrhythms.domain.InsightsState()

    /**
     * Applies an accepted pace [offer]: the base time of its source moves, the plan is rebuilt from today with the new paces
     * (as an AI change that can be undone) and monitoring restarts. Returns what happened.
     */
    suspend fun acceptPaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.PaceOffer, summary: String): String =
        throw UnsupportedOperationException("Pace offers are not supported here.")

    /** Records that [offer] was declined for [reason] and restarts monitoring of its source. */
    suspend fun declinePaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.PaceOffer, reason: String): Unit =
        throw UnsupportedOperationException("Pace offers are not supported here.")

    /** Applies what a race or time trial showed about fitness ([offer]) and rebuilds the plan from today, as an AI change. Returns what happened. */
    suspend fun acceptRaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.RaceOffer, summary: String): String =
        throw UnsupportedOperationException("Race offers are not supported here.")

    /** Records that [offer] was declined; it does not come back. */
    suspend fun declineRaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.RaceOffer): Unit =
        throw UnsupportedOperationException("Race offers are not supported here.")

    /** Whether the coming days go to the watch by themselves. */
    suspend fun watchSettings(): com.dlaczny.runningrhythms.domain.WatchSettings = com.dlaczny.runningrhythms.domain.WatchSettings()

    suspend fun saveWatchSettings(settings: com.dlaczny.runningrhythms.domain.WatchSettings) {}

    /** Workouts still to be deleted from the Garmin calendar because they are no longer in the plan. */
    suspend fun watchRemovalsLeft(): Int = 0

    /** Updates the Garmin calendar: everything changed or moved, the workouts [ids], and all workouts up to [until]. Returns how many were sent. */
    suspend fun sendToWatch(ids: List<String>, until: IsoDate?): Int = throw UnsupportedOperationException("Garmin is not available here.")

    /** Takes a workout off the Garmin calendar; the plan keeps it. */
    suspend fun removeFromWatch(id: String): Unit = throw UnsupportedOperationException("Garmin is not available here.")

    /** The whole backup file as JSON text. */
    suspend fun exportBackup(): String = throw UnsupportedOperationException("Backups are not available here.")

    /** Restores the plan ahead, races, shoes and settings from a backup, as an AI change; history stays. Throws [ToolException] when it cannot be read. */
    suspend fun importBackupByAi(text: String, summary: String): Unit = throw UnsupportedOperationException("Backups are not available here.")

    /** What the Garmin account says about the runner: predictions, VO2max, records, heart rate. */
    suspend fun athlete(): Athlete?

    /** Downloads runs and laps from Garmin and links them to planned workouts. Returns what happened. */
    suspend fun syncRuns(): String

    /** Whether the runner finished or skipped the welcome screens (always true when a plan was there before). */
    suspend fun onboardingDone(): Boolean

    suspend fun setOnboardingDone(done: Boolean)

    /** Whether the runner is signed in to Garmin in the app. Only the runner can change that. */
    suspend fun garminConnected(): Boolean

    /** The app's own state: version, whether the runner must sign in to Garmin again, and whether a newer release exists. */
    suspend fun appStatus(): AppStatusInfo = AppStatusInfo()

    /**
     * Builds the first plan from [profile] (its races are the race list) and saves it as an AI
     * change. Only used when there is no plan yet; returns what happened.
     */
    suspend fun createPlanByAi(profile: Profile, summary: String): String

    /** When the phone sends reminders (today's workout, weekly plan check). */
    suspend fun notificationSettings(): NotificationSettings = NotificationSettings()

    /** Saves the reminder settings; the phone reschedules its reminders. */
    suspend fun saveNotificationSettings(settings: NotificationSettings) {}

    /** The best hour for a run of [durationSec] on [date], from weather, daylight and free time. */
    suspend fun bestRunTime(date: IsoDate, durationSec: Double, notBefore: java.time.LocalDateTime? = null): BestTimeInfo = BestTimeInfo()

    /** Towns called [name], to choose where the runner runs. Throws when the search cannot be reached. */
    suspend fun findPlaces(name: String): List<com.dlaczny.runningrhythms.domain.PlaceMatch> = emptyList()

    /** Whether the runner let the app read the phone's calendars. Only the runner can do that. */
    suspend fun calendarAllowed(): Boolean = false

    /** The phone's calendars (names only, no events). */
    suspend fun calendars(): List<CalendarInfo> = emptyList()

    /** The plan (or the days from [from] to [to]) as a PDF; null when this device cannot make one. */
    suspend fun planPdf(from: IsoDate? = null, to: IsoDate? = null): ByteArray? = null
}

/** A calendar on the phone. */
data class CalendarInfo(val id: Long, val name: String, val visible: Boolean)

/** The suggested hour, if any, and what could not be taken into account. */
data class BestTimeInfo(val best: com.dlaczny.runningrhythms.domain.BestTime? = null, val weatherMissing: Boolean = false, val calendarBlocked: Boolean = false)

/**
 * What get_app_status reports. [update] is "up_to_date", "available" or "unknown" (releases cannot be read,
 * for example while the repository is private); [updateNote] says why.
 */
data class AppStatusInfo(
    val version: String = "",
    val garminSignInNeeded: Boolean = false,
    /** When runs were last downloaded from Garmin, as an ISO instant; null when never. */
    val lastSyncAt: String? = null,
    val update: String = "unknown",
    val latestVersion: String? = null,
    val releaseUrl: String? = null,
    val updateNote: String? = null,
)
