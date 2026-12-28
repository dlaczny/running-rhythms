package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The plan model.

@Serializable
enum class Level {
    @SerialName("beginner") BEGINNER,
    @SerialName("intermediate") INTERMEDIATE,
    @SerialName("advanced") ADVANCED,
}

/** A: a main goal with its own block and taper. B: a tune-up inside a block. */
@Serializable
enum class RacePriority { A, B }

@Serializable
data class Race(
    val id: String,
    val name: String? = null,
    val date: IsoDate,
    val distance: RaceDistance,
    /** Optional target finish time; when set, race-pace work in this race's block uses it. */
    val goalTimeSec: Double? = null,
    val priority: RacePriority,
)

/** A period with no training, both ends inclusive. */
@Serializable
data class TimeOff(val id: String, val from: IsoDate, val to: IsoDate, val label: String? = null)

/** A recent race or time trial, used to derive training paces. */
@Serializable
data class RecentRace(val distanceKm: Double, val timeSec: Double)

@Serializable
data class Profile(
    val name: String,
    val races: List<Race>,
    val recentRace: RecentRace,
    val currentWeeklyKm: Double,
    val longestRecentRunKm: Double,
    val runDays: List<Weekday>,
    /** Run days for every second week (weeks 2, 4, 6…). Must include the long-run day. */
    val altRunDays: List<Weekday>? = null,
    val longRunDay: Weekday,
    val level: Level,
    val startDate: IsoDate,
    val timeOff: List<TimeOff>? = null,
    /**
     * Separate speed and endurance pace sources. When set, paces come from it and improve week by
     * week through the plan; when absent (older plans), every pace comes from [recentRace].
     */
    val paceState: PaceState? = null,
    /** Strength & mobility settings; null = no such sessions. */
    val support: SupportSettings? = null,
)

@Serializable
enum class SimpleStepKind {
    @SerialName("warmup") WARMUP,
    @SerialName("cooldown") COOLDOWN,
    @SerialName("run") RUN,
    @SerialName("recovery") RECOVERY,
    @SerialName("rest") REST,
}

@Serializable(with = StepSerializer::class)
sealed interface Step

/**
 * One step. Exactly one of [distanceM] / [timeSec] sizes it. It also ends the step, unless
 * [untilLap] is set: then the runner ends it with the lap button and the size is an estimate.
 */
@Serializable
data class SimpleStep(
    val kind: SimpleStepKind,
    val distanceM: Double? = null,
    val timeSec: Double? = null,
    val untilLap: Boolean? = null,
    val zone: PaceZone? = null,
    val pace: PaceRange? = null,
    val note: String? = null,
) : Step

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RepeatStep(val times: Int, val steps: List<SimpleStep>) : Step {
    @EncodeDefault
    @Suppress("unused")
    val kind: String = "repeat"
}

object StepSerializer : JsonContentPolymorphicSerializer<Step>(Step::class) {
    override fun selectDeserializer(element: JsonElement): KSerializer<out Step> =
        if (element.jsonObject["kind"]?.jsonPrimitive?.content == "repeat") RepeatStep.serializer() else SimpleStep.serializer()
}

@Serializable
enum class WorkoutType {
    @SerialName("easy") EASY,
    @SerialName("long") LONG,
    @SerialName("tempo") TEMPO,
    @SerialName("intervals") INTERVALS,
    @SerialName("hills") HILLS,
    @SerialName("progression") PROGRESSION,
    @SerialName("fartlek") FARTLEK,
    @SerialName("time_trial") TIME_TRIAL,
    @SerialName("race") RACE,
    @SerialName("custom") CUSTOM,
}

@Serializable
data class GarminLink(
    val workoutId: Long,
    val scheduledDate: IsoDate,
    val pushedAt: String,
    /** What was sent ([Watch.contentKey]); null for workouts sent before it was recorded, "" when the copy on Garmin may be gone. */
    val content: String? = null,
)

/** What an eased workout replaced, so it can be restored. */
@Serializable
data class EasedOriginal(
    val type: WorkoutType,
    val title: String,
    val description: String,
    val steps: List<Step>,
    val plannedKm: Double,
    val estDurationSec: Double,
)

@Serializable
data class Eased(val original: EasedOriginal)

@Serializable
data class Workout(
    val id: String,
    val date: IsoDate,
    val type: WorkoutType,
    val title: String,
    val description: String,
    val steps: List<Step>,
    val plannedKm: Double,
    val estDurationSec: Double,
    /** Set when a synced Garmin activity was matched to this workout. */
    val completedActivityId: Long? = null,
    /** Further runs of the same day that belong to this workout, when it was run in parts. */
    val moreActivityIds: List<Long>? = null,
    val garmin: GarminLink? = null,
    /** Set on a race-day workout: the race it is. */
    val raceId: String? = null,
    /** "sick" when the runner was ill that day: skipped, not missed. */
    val skipped: String? = null,
    val eased: Eased? = null,
    /** True after the runner or the AI swapped or edited this workout by hand; a replan keeps it unless told otherwise. */
    val manual: Boolean = false,
    /** The runner's (or the AI's) own note on this day: how it felt, what to watch. Kept through replans and swaps. */
    val note: String? = null,
    /** The day the plan had this workout on, when it was moved to another; a replan moves the new workout the same way. */
    val movedFrom: IsoDate? = null,
) {
    /** This workout on [day], remembering where the plan had it. Moving it back forgets the move. */
    fun movedTo(day: IsoDate): Workout = copy(date = day, movedFrom = (movedFrom ?: date).takeIf { it != day })

    /** Every run that belongs to this workout. */
    val activityIds: List<Long> get() = listOfNotNull(completedActivityId) + moreActivityIds.orEmpty()

    /** The run of this workout from [byId]; one done in parts comes back as a single run. */
    fun run(byId: Map<Long, Activity>): Activity? {
        val main = byId[completedActivityId ?: return null] ?: return null
        val more = moreActivityIds.orEmpty().mapNotNull { byId[it] }
        return if (more.isEmpty()) main else Matching.join(main, more)
    }
}

@Serializable
enum class Phase {
    @SerialName("recovery") RECOVERY,
    @SerialName("base") BASE,
    @SerialName("build") BUILD,
    @SerialName("peak") PEAK,
    @SerialName("taper") TAPER,
}

@Serializable
data class PlanWeek(
    val index: Int,
    val start: IsoDate,
    val phase: Phase,
    val deload: Boolean,
    val targetKm: Double,
    /** The main race this week's block builds toward. */
    val raceId: String,
    /** Expected fitness this week, per pace source. Absent in plans without a pace state. */
    val speedVdot: Double? = null,
    val enduranceVdot: Double? = null,
)

@Serializable
data class Plan(
    val createdAt: String,
    val profile: Profile,
    /** Training paces from the recent race alone; each block's race pace may follow its goal time. */
    val paces: Paces,
    val weeks: List<PlanWeek>,
    val workouts: List<Workout>,
    val sickDays: List<IsoDate>? = null,
    /** Recorded illness/return periods; a replan applies them again. */
    val recovery: List<RecoveryPeriod>? = null,
    /** Strength and mobility sessions (not workouts: no distance, not in mileage or the plan check). */
    val supportSessions: List<SupportSession>? = null,
    /** Version of the training rules the plan was made with ([Generator.RULES]); null in plans from before it was recorded. */
    val rules: Int? = null,
) {
    /** True when the app has newer training rules than this plan; regenerating brings them in. */
    val hasOldRules: Boolean get() = (rules ?: 1) < Generator.RULES
}

/** A completed run, normalised from Garmin's activity summary. */
@Serializable
data class Activity(
    val id: Long,
    val name: String,
    /** Local start time as Garmin reports it, "YYYY-MM-DD HH:MM:SS". */
    val startLocal: String,
    val type: String,
    val distanceM: Double,
    val durationSec: Double,
    val avgHr: Double? = null,
    /** Fastest efforts inside the run, in seconds, keyed by metres ("5000"). */
    val bestEfforts: Map<String, Double> = emptyMap(),
    /** Garmin laps in order (for a structured workout, one per step); empty until fetched. */
    val laps: List<Lap> = emptyList(),
) {
    val date: IsoDate get() = startLocal.take(10)
}

/** One lap of a run as Garmin recorded it. */
@Serializable
data class Lap(
    val distanceM: Double,
    val durationSec: Double,
    val avgHr: Double? = null,
    /** Garmin intensity type of the lap (WARMUP, ACTIVE, RECOVERY, COOLDOWN, REST...), when it has one. */
    val intensity: String? = null,
    /** Index of the workout step Garmin ran this lap for, when the run followed a structured workout. */
    val stepIndex: Int? = null,
)
