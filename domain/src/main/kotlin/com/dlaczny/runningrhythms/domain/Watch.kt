package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** How the copy of a workout on the Garmin calendar relates to the plan. */
enum class WatchState { NOT_SENT, CURRENT, OUTDATED }

/** Whether the app sends the coming days to the watch by itself. */
@Serializable
data class WatchSettings(val autoSend: Boolean = false, val days: Int = DEFAULT_DAYS) {
    companion object {
        const val DEFAULT_DAYS = 7
        const val MAX_DAYS = 14
    }
}

/** Work on the Garmin calendar that is still to be done, for example because there was no connection. */
@Serializable
data class WatchQueue(
    /** Garmin workouts that no longer belong to the plan and have to be deleted. */
    val remove: List<Long> = emptyList(),
    /** Workouts up to this day have to be on the watch, because the plan they replaced was. */
    val sendUntil: IsoDate? = null,
)

/** What has to happen for the Garmin calendar to match the plan. */
data class WatchTodo(
    /** Garmin workouts to delete that no workout in the plan points at. */
    val orphans: List<Long>,
    /** Workouts to take off the calendar: skipped, or moved to a day that has passed. */
    val takeOff: List<Workout>,
    /** Workouts to send: changed or moved since they were sent, or not sent yet and due to be. */
    val send: List<Workout>,
) {
    val isEmpty: Boolean get() = orphans.isEmpty() && takeOff.isEmpty() && send.isEmpty()
}

/** Keeps the Garmin calendar in step with the plan. Decides only; the sending is the app's. */
object Watch {
    private val json = Json { explicitNulls = false }

    /** Identifies what is sent for [w] (title and steps), so a later change of either shows. */
    fun contentKey(w: Workout): String =
        Integer.toHexString((w.title + "\n" + json.encodeToString(ListSerializer(StepSerializer), w.steps)).hashCode())

    fun state(w: Workout): WatchState {
        val link = w.garmin ?: return WatchState.NOT_SENT
        return when {
            link.scheduledDate != w.date -> WatchState.OUTDATED
            // Sent by an older version, which did not notice changes: anything changed by hand or eased is sent again once.
            link.content == null -> if (w.manual || w.eased != null) WatchState.OUTDATED else WatchState.CURRENT
            else -> if (link.content == contentKey(w)) WatchState.CURRENT else WatchState.OUTDATED
        }
    }

    fun todo(plan: Plan, today: IsoDate, settings: WatchSettings, queue: WatchQueue): WatchTodo {
        val auto = if (settings.autoSend) Dates.addDays(today, settings.days - 1) else null
        val until = listOfNotNull(auto, queue.sendUntil).maxOrNull()
        val open = plan.workouts.filter { it.completedActivityId == null }
        val takeOff = open.filter { w ->
            val link = w.garmin
            link != null && link.scheduledDate >= today && (w.date < today || w.skipped != null)
        }
        val send = open.filter { it.date >= today && it.skipped == null }.filter {
            when (state(it)) {
                WatchState.OUTDATED -> true
                WatchState.NOT_SENT -> until != null && it.date <= until
                WatchState.CURRENT -> false
            }
        }.sortedBy { it.date }
        val linked = plan.workouts.mapNotNull { it.garmin?.workoutId }.toSet()
        return WatchTodo(queue.remove.filter { it !in linked }, takeOff, send)
    }

    /** Garmin copies of upcoming workouts that [after] no longer points at. */
    fun orphans(before: Plan?, after: Plan?, today: IsoDate): List<Long> {
        val kept = after?.workouts.orEmpty().mapNotNull { it.garmin?.workoutId }.toSet()
        return before?.workouts.orEmpty().filter { it.completedActivityId == null }.mapNotNull { it.garmin }
            .filter { it.scheduledDate >= today && it.workoutId !in kept }.map { it.workoutId }
    }

    /**
     * [plan] brought back from before (an undo or a backup) over [current]: links [current] does not have may point at
     * workouts already deleted from Garmin, so they count as outdated and are sent again.
     */
    fun distrustOldLinks(plan: Plan, current: Plan?): Plan {
        val live = current?.workouts.orEmpty().mapNotNull { it.garmin?.workoutId }.toSet()
        return plan.copy(workouts = plan.workouts.map { w ->
            val link = w.garmin
            if (link == null || link.workoutId in live) w else w.copy(garmin = link.copy(content = ""))
        })
    }
}
