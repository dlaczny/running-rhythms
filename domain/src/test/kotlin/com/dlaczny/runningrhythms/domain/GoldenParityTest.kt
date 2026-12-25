package com.dlaczny.runningrhythms.domain

import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.fail

/**
 * The fitness estimate against the reference implementation it was ported from. The plan generator
 * left its reference behind when its training rules changed; PlanStandardsTest guards it now.
 */
class GoldenParityTest {
    private val json = Json { explicitNulls = false; ignoreUnknownKeys = false }

    private fun golden(name: String): JsonObject =
        json.parseToJsonElement(javaClass.getResource("/golden/$name")!!.readText()).jsonObject

    @TestFactory
    fun `fitness estimate matches the reference implementation`(): List<DynamicTest> {
        val g = golden("fitness.json")
        val today = g.getValue("today").jsonPrimitive.content
        val activities = json.decodeFromJsonElement<List<Activity>>(g.getValue("activities"))
        return listOf(
            DynamicTest.dynamicTest("with runs") {
                assertSameJson(g.getValue("estimate"), json.encodeToJsonElement(Fitness.estimate(activities, today)), "estimate")
            },
            DynamicTest.dynamicTest("no runs") {
                assertSameJson(g.getValue("empty"), json.encodeToJsonElement(Fitness.estimate(emptyList(), today)), "empty")
            },
        )
    }

    private fun assertSameJson(expected: JsonElement, actual: JsonElement, path: String) {
        when {
            expected is JsonObject && actual is JsonObject -> {
                // Titles, descriptions and step notes are Polish here and English in the golden files; numbers and structure must still match.
                val keys = (expected.keys + actual.keys) - setOf("title", "description", "note")
                for (k in keys) {
                    val ev = expected[k] ?: JsonNull
                    val av = actual[k] ?: JsonNull
                    assertSameJson(ev, av, "$path.$k")
                }
            }
            expected is JsonArray && actual is JsonArray -> {
                if (expected.size != actual.size) fail("$path: expected ${expected.size} items, got ${actual.size}\nexpected: ${brief(expected)}\nactual:   ${brief(actual)}")
                expected.indices.forEach { assertSameJson(expected[it], actual[it], "$path[$it]") }
            }
            expected is JsonPrimitive && actual is JsonPrimitive -> {
                val en = if (expected.isString) null else expected.doubleOrNull
                val an = if (actual.isString) null else actual.doubleOrNull
                val same = if (en != null && an != null) abs(en - an) < 1e-9 else expected == actual
                if (!same) fail("$path: expected $expected, got $actual")
            }
            else -> fail("$path: expected $expected, got $actual")
        }
    }

    private fun brief(a: JsonArray) = a.take(12).joinToString { el ->
        (el as? JsonObject)?.let { o -> listOf("date", "title", "start").mapNotNull { o[it]?.jsonPrimitive?.content }.joinToString(" ") } ?: el.toString()
    }
}
