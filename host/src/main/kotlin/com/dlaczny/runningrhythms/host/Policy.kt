package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Workout

/** How far the AI may go in one part of the app. */
enum class AiAccess { EDIT, PROPOSE, READ_ONLY }

/** One line of the permissions list the screen shows. */
data class AiArea(val label: String, val access: AiAccess)

/** What the AI may do. Fixed: the user decides by turning the server on or off, not by tuning it. */
object AiPolicy {
    val areas = listOf(
        AiArea("Future workouts and weeks", AiAccess.EDIT),
        AiArea("Races, goals, first plan and plan regeneration", AiAccess.EDIT),
        AiArea("Training settings: days, level, current result, time off", AiAccess.EDIT),
        AiArea("Strength & mobility: sessions, exercises, equipment", AiAccess.EDIT),
        AiArea("Sending workouts to the watch", AiAccess.EDIT),
        AiArea("Completed runs and history", AiAccess.READ_ONLY),
        AiArea("Garmin sign-in", AiAccess.READ_ONLY),
    )
}

/**
 * Keeps the AI out of the past. A workout can be changed from today on, and today's only while no
 * run is linked to it. The rule lives here, not just in the tool descriptions.
 */
class FutureGuard(private val today: () -> IsoDate) {
    fun today(): IsoDate = today.invoke()

    /** Why [w] may not be changed, or null when it may. */
    fun whyLocked(w: Workout): String? = when {
        w.date < today() -> "The workout on ${w.date} is in the past; history is read-only."
        w.completedActivityId != null -> "The workout on ${w.date} is already completed (linked run ${w.completedActivityId})."
        else -> null
    }

    /** Why a workout may not be put on [date], or null. */
    fun whyBadTarget(date: IsoDate): String? =
        if (date < today()) "The date $date is in the past; future workouts can be set from ${today()}." else null
}
