package com.dlaczny.runningrhythms.garmin

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.GarminLink
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Watch
import com.dlaczny.runningrhythms.domain.Workout
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** What the app does with Garmin Connect: send workouts to the watch calendar and read finished runs. */
class GarminService(private val client: GarminClient, private val now: () -> Instant = Instant::now) {

    /**
     * Creates the workout in Garmin Connect and puts it on its date. A workout sent before is deleted
     * first (which removes its calendar entry too), so sending again after a move or an edit never
     * leaves a duplicate.
     */
    fun push(w: Workout): GarminLink {
        w.garmin?.let { remove(it.workoutId) }
        val created = client.apiJson("POST", "/workout-service/workout", WorkoutFormat.toGarmin(w)) as? JsonObject
        val id = created?.get("workoutId")?.jsonPrimitive?.longOrNull ?: throw GarminException("Garmin did not return an id for the new workout.")
        try {
            client.apiJson("POST", "/workout-service/schedule/$id", buildJsonObject { put("date", w.date) })
        } catch (e: Exception) {
            // Without a date it would stay in the workout list with nothing pointing at it.
            runCatching { remove(id) }
            throw e
        }
        return GarminLink(id, w.date, now().toString(), Watch.contentKey(w))
    }

    /** Deletes a workout this app created. One already deleted in Garmin Connect counts as removed. */
    fun remove(workoutId: Long) {
        val res = client.api("DELETE", "/workout-service/workout/$workoutId")
        if (!res.ok && res.code != 404) throw GarminException("Garmin did not delete the workout (HTTP ${res.code}).", res.code)
    }

    /** Runs (road, treadmill and trail) started on or after [since]. */
    fun runsSince(since: IsoDate): List<Activity> {
        val out = mutableListOf<Activity>()
        val limit = 100
        var start = 0
        while (start < 5000) {
            val page = client.apiJson(
                "GET", "/activitylist-service/activities/search/activities",
                params = mapOf("start" to "$start", "limit" to "$limit", "startDate" to since, "activityType" to "running"),
            ) as? JsonArray ?: break
            page.mapNotNullTo(out) { (it as? JsonObject)?.let(::normalise) }
            if (page.size < limit) break
            start += limit
        }
        return out
    }

    /** The laps of one activity, in order. For a run that followed a structured workout there is one per step. */
    fun laps(activityId: Long): List<com.dlaczny.runningrhythms.domain.Lap> {
        val splits = client.apiJson("GET", "/activity-service/activity/$activityId/splits") as? JsonObject ?: return emptyList()
        return normaliseLaps(splits)
    }

    companion object {
        /** Garmin's splits answer (lapDTOs) as the app's laps; laps without a distance or a time are dropped. */
        fun normaliseLaps(raw: JsonObject): List<com.dlaczny.runningrhythms.domain.Lap> =
            (raw["lapDTOs"] as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                fun num(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
                val dist = num("distance") ?: return@mapNotNull null
                val dur = num("duration") ?: num("movingDuration") ?: return@mapNotNull null
                if (dur <= 0.0) return@mapNotNull null
                com.dlaczny.runningrhythms.domain.Lap(
                    distanceM = dist,
                    durationSec = dur,
                    avgHr = num("averageHR"),
                    intensity = (o["intensityType"] as? JsonPrimitive)?.contentOrNull,
                    stepIndex = num("wktStepIndex")?.toInt(),
                )
            }

        private val BEST_EFFORT_METRES = listOf(1000, 1609, 5000, 10000, 21098, 42195)

        /** Garmin's activity summary as the app's Activity; null when it lacks an id or a start time. */
        fun normalise(raw: JsonObject): Activity? {
            fun num(k: String) = (raw[k] as? JsonPrimitive)?.doubleOrNull
            val id = (raw["activityId"] as? JsonPrimitive)?.longOrNull ?: return null
            val start = (raw["startTimeLocal"] as? JsonPrimitive)?.contentOrNull?.ifEmpty { null } ?: return null
            val best = BEST_EFFORT_METRES.mapNotNull { m -> num("fastestSplit_$m")?.takeIf { it > 0 }?.let { m.toString() to it } }.toMap()
            return Activity(
                id = id,
                name = (raw["activityName"] as? JsonPrimitive)?.contentOrNull ?: "Run",
                startLocal = start,
                type = ((raw["activityType"] as? JsonObject)?.get("typeKey") as? JsonPrimitive)?.contentOrNull ?: "unknown",
                distanceM = num("distance") ?: 0.0,
                durationSec = num("duration") ?: num("movingDuration") ?: 0.0,
                avgHr = num("averageHR"),
                bestEfforts = best,
            )
        }
    }
}
