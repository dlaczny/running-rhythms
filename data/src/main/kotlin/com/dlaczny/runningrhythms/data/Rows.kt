package com.dlaczny.runningrhythms.data

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Paces
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.PlanWeek
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.SupportSession
import com.dlaczny.runningrhythms.domain.Workout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** JSON settings shared by the database, backups and imports. */
val RrJson = Json {
    explicitNulls = false
    // Older or newer app versions may write fields this one does not know: keep reading.
    ignoreUnknownKeys = true
}

/** For notification settings: every value is written, so a later change of a default never flips the runner's choice. */
internal val NotificationJson = Json(RrJson) { encodeDefaults = true }

/** The plan's fields that are neither weeks nor workouts. */
@Serializable
internal data class PlanHead(val profile: Profile, val paces: Paces, val sickDays: List<IsoDate>? = null, val recovery: List<com.dlaczny.runningrhythms.domain.RecoveryPeriod>? = null, val supportSessions: List<SupportSession>? = null, val rules: Int? = null)

/** Converts between domain objects and database rows. Pure, so it is tested on the JVM. */
object Rows {
    data class PlanRows(val plan: PlanRow, val weeks: List<WeekRow>, val workouts: List<WorkoutRow>)

    fun fromPlan(plan: Plan): PlanRows = PlanRows(
        PlanRow(createdAt = plan.createdAt, json = RrJson.encodeToString(PlanHead.serializer(), PlanHead(plan.profile, plan.paces, plan.sickDays, plan.recovery, plan.supportSessions, plan.rules))),
        plan.weeks.map { week(it) },
        plan.workouts.map { workout(it) },
    )

    fun toPlan(plan: PlanRow, weeks: List<WeekRow>, workouts: List<WorkoutRow>): Plan {
        val head = RrJson.decodeFromString(PlanHead.serializer(), plan.json)
        return Plan(
            createdAt = plan.createdAt,
            profile = head.profile,
            paces = head.paces,
            weeks = weeks.sortedBy { it.weekIndex }.map { RrJson.decodeFromString(PlanWeek.serializer(), it.json) },
            workouts = workouts.map { workout(it) },
            sickDays = head.sickDays,
            recovery = head.recovery,
            supportSessions = head.supportSessions,
            rules = head.rules,
        )
    }

    fun week(w: PlanWeek) = WeekRow(w.index, w.start, RrJson.encodeToString(PlanWeek.serializer(), w))

    fun workout(w: Workout) = WorkoutRow(w.id, w.date, w.completedActivityId, RrJson.encodeToString(Workout.serializer(), w))

    fun workout(row: WorkoutRow): Workout = RrJson.decodeFromString(Workout.serializer(), row.json)

    fun activity(a: Activity) = ActivityRow(a.id, a.date, RrJson.encodeToString(Activity.serializer(), a))

    fun activity(row: ActivityRow): Activity = RrJson.decodeFromString(Activity.serializer(), row.json)
}
