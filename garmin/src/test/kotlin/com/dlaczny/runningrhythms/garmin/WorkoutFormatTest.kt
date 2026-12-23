package com.dlaczny.runningrhythms.garmin

import com.dlaczny.runningrhythms.domain.Workout
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail

/**
 * The golden file holds every workout of a marathon plan converted by garminconnect-js, the
 * library the earlier prototype sent workouts with. The Kotlin conversion must match it.
 */
class WorkoutFormatTest {
    @Test
    fun `matches the format garminconnect-js sends`() {
        val cases = GarminJson.parseToJsonElement(javaClass.getResource("/golden/garmin-workouts.json")!!.readText()).jsonArray
        for ((i, c) in cases.withIndex()) {
            val w = GarminJson.decodeFromJsonElement<Workout>(c.jsonObject.getValue("workout"))
            same(c.jsonObject.getValue("garmin"), WorkoutFormat.toGarmin(w), "[$i ${w.title}]")
        }
    }

    private fun same(e: JsonElement, a: JsonElement, path: String) {
        when {
            e is JsonObject && a is JsonObject -> (e.keys + a.keys).forEach { same(e[it] ?: JsonNull, a[it] ?: JsonNull, "$path.$it") }
            e is JsonArray && a is JsonArray -> {
                if (e.size != a.size) fail("$path: ${e.size} items expected, got ${a.size}")
                e.indices.forEach { same(e[it], a[it], "$path[$it]") }
            }
            e is JsonPrimitive && a is JsonPrimitive -> {
                val en = if (e.isString) null else e.doubleOrNull
                val an = if (a.isString) null else a.doubleOrNull
                val ok = if (en != null && an != null) abs(en - an) < 1e-9 else e == a
                if (!ok) fail("$path: expected $e, got $a")
            }
            else -> fail("$path: expected $e, got $a")
        }
    }
}
