package com.dlaczny.runningrhythms.garmin

import com.dlaczny.runningrhythms.domain.RepeatStep
import com.dlaczny.runningrhythms.domain.SimpleStep
import com.dlaczny.runningrhythms.domain.SimpleStepKind
import com.dlaczny.runningrhythms.domain.Step
import com.dlaczny.runningrhythms.domain.Workout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A plan workout in Garmin Connect's workout format, as garminconnect-js's workoutFromSpec builds
 * it from an earlier TypeScript implementation. Paces become speed ranges in m/s;
 * steps ending on the lap button keep no distance or time.
 */
object WorkoutFormat {
    private val STEP_TYPE = mapOf(
        SimpleStepKind.WARMUP to (1 to "warmup"),
        SimpleStepKind.COOLDOWN to (2 to "cooldown"),
        SimpleStepKind.RUN to (3 to "interval"),
        SimpleStepKind.RECOVERY to (4 to "recovery"),
        SimpleStepKind.REST to (5 to "rest"),
    )

    private fun num(x: Double): JsonPrimitive = if (x == Math.floor(x) && Math.abs(x) < 1e15) JsonPrimitive(x.toLong()) else JsonPrimitive(x)

    private fun condition(id: Int, key: String) = buildJsonObject {
        put("conditionTypeId", id)
        put("conditionTypeKey", key)
        put("displayOrder", id)
        put("displayable", true)
    }

    private fun targetType(id: Int, key: String) = buildJsonObject {
        put("workoutTargetTypeId", id)
        put("workoutTargetTypeKey", key)
        put("displayOrder", id)
    }

    private val RUNNING = buildJsonObject {
        put("sportTypeId", 1)
        put("sportTypeKey", "running")
        put("displayOrder", 1)
    }

    fun toGarmin(w: Workout): JsonObject {
        var order = 0
        fun steps(list: List<Step>): JsonArray = JsonArray(
            list.map { step ->
                when (step) {
                    is RepeatStep -> {
                        val stepOrder = ++order
                        buildJsonObject {
                            put("type", "RepeatGroupDTO")
                            put("stepOrder", stepOrder)
                            put("stepType", buildJsonObject { put("stepTypeId", 6); put("stepTypeKey", "repeat"); put("displayOrder", 6) })
                            put("smartRepeat", false)
                            put("workoutSteps", steps(step.steps))
                            put("numberOfIterations", step.times)
                            put("endCondition", condition(7, "iterations"))
                        }
                    }
                    is SimpleStep -> simple(step, ++order)
                }
            },
        )
        return buildJsonObject {
            put("workoutName", w.title.take(80))
            put("sportType", RUNNING)
            put("estimatedDurationInSecs", num(w.estDurationSec))
            put(
                "workoutSegments",
                JsonArray(listOf(buildJsonObject {
                    put("segmentOrder", 1)
                    put("sportType", RUNNING)
                    put("workoutSteps", steps(w.steps))
                })),
            )
        }
    }

    private fun simple(s: SimpleStep, stepOrder: Int): JsonObject {
        val (typeId, typeKey) = STEP_TYPE.getValue(s.kind)
        return buildJsonObject {
            put("type", "ExecutableStepDTO")
            put("stepOrder", stepOrder)
            put("stepType", buildJsonObject { put("stepTypeId", typeId); put("stepTypeKey", typeKey); put("displayOrder", typeId) })
            when {
                s.untilLap == true -> put("endCondition", condition(1, "lap.button"))
                s.distanceM != null -> {
                    put("endCondition", condition(3, "distance"))
                    put("endConditionValue", num(s.distanceM!!))
                }
                else -> {
                    put("endCondition", condition(2, "time"))
                    put("endConditionValue", num(s.timeSec ?: 0.0))
                }
            }
            val pace = s.pace
            if (pace != null && s.kind != SimpleStepKind.REST) {
                // Garmin takes a pace target as speed in m/s, the faster end first.
                val a = 1e3 / ((pace.fast / 60.0) * 60)
                val b = 1e3 / ((pace.slow / 60.0) * 60)
                put("targetType", targetType(6, "pace.zone"))
                put("targetValueOne", num(maxOf(a, b)))
                put("targetValueTwo", num(minOf(a, b)))
            } else {
                put("targetType", targetType(1, "no.target"))
            }
            s.note?.let { put("description", it.take(50)) }
        }
    }
}
