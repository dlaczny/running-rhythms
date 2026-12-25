package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SupportToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "n${ids++}" })
    private var ids = 0

    private fun call(name: String, a: JsonObject) = runBlocking { tools.call(name, a) }
    private fun settings(vararg p: Pair<String, Any>) = buildJsonObject {
        for ((k, v) in p) when (v) { is Boolean -> put(k, v); is Int -> put(k, v); else -> put(k, v.toString()) }
        put("reason", "test")
    }

    @Test
    fun `off by default and turns on with sessions`() {
        val none = call("get_support_sessions", buildJsonObject { }).jsonObject
        assertEquals("null", none["settings"].toString())
        call("update_support_settings", settings("enabled" to true))
        val on = call("get_support_sessions", buildJsonObject { put("to", "2099-01-01") }).jsonObject
        assertTrue(on["sessions"]!!.jsonArray.isNotEmpty())
        assertTrue(on["sessions"]!!.jsonArray.all { it.jsonObject["date"]!!.jsonPrimitive.content >= TODAY })
    }

    @Test
    fun `edit delete complete and switch off`() {
        call("update_support_settings", settings("enabled" to true))
        val first = call("get_support_sessions", buildJsonObject { put("to", "2099-01-01") }).jsonObject["sessions"]!!.jsonArray.last().jsonObject
        val id = first["id"]!!.jsonPrimitive.content
        val saved = call("save_support_session", buildJsonObject {
            put("id", id); put("title", "Core"); put("reason", "t")
            put("exercises", buildJsonArray { add(buildJsonObject { put("name", "Plank"); put("detail", "3 × 40 s") }) })
        }).jsonObject["session"]!!.jsonObject
        assertEquals("Core", saved["title"]!!.jsonPrimitive.content)
        assertEquals("true", saved["manual"]!!.jsonPrimitive.content)
        assertThrows<ToolException> { call("complete_support_session", buildJsonObject { put("id", id); put("reason", "t") }) }
        call("delete_support_session", buildJsonObject { put("id", id); put("reason", "t") })
        call("update_support_settings", settings("enabled" to false))
        val off = call("get_support_sessions", buildJsonObject { put("to", "2099-01-01") }).jsonObject
        assertEquals("false", off["settings"]!!.jsonObject["enabled"].toString())
        assertEquals(0, off["sessions"]!!.jsonArray.size)
    }

    @Test
    fun `rejects bad settings`() {
        assertThrows<ToolException> { call("update_support_settings", settings("enabled" to true, "minutes" to 5)) }
        assertThrows<ToolException> { call("update_support_settings", settings("strength_per_week" to 9)) }
    }

    @Test
    fun `equipment changes the exercises and is listed`() {
        call("update_support_settings", buildJsonObject { put("equipment", buildJsonArray { add(JsonPrimitive("mini_band")) }); put("minutes", 30); put("reason", "bought a band") })
        val r = call("get_support_sessions", buildJsonObject { put("to", "2099-01-01") }).jsonObject
        assertEquals("[\"mini_band\"]", r["settings"]!!.jsonObject["equipment"].toString())
        val ids = r["sessions"]!!.jsonArray.flatMap { it.jsonObject["exercises"]!!.jsonArray }.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertTrue(ids.any { it in setOf("band_bridge", "band_walk", "band_clamshell") })
        assertTrue(runBlocking { access.changes(1) }.single().summary.contains("bought a band"))
        runBlocking { access.undo(1) }
        assertEquals("null", call("get_support_sessions", buildJsonObject { }).jsonObject["settings"].toString())
        assertThrows<ToolException> { call("update_support_settings", buildJsonObject { put("equipment", buildJsonArray { add(JsonPrimitive("trampoline")) }); put("reason", "t") }) }
    }

    @Test
    fun `one weight changes how an exercise is done and can be undone`() {
        fun howTo() = call("list_exercises", buildJsonObject { put("all", true) }).jsonObject["exercises"]!!.jsonArray.single { it.jsonObject["id"]!!.jsonPrimitive.content == "weighted_lunge" }.jsonObject["howTo"].toString()
        val pair = howTo()
        call("update_support_settings", buildJsonObject { put("equipment", buildJsonArray { add(JsonPrimitive("kettlebell")) }); put("single_weight", true); put("reason", "has one") })
        assertEquals("true", call("get_support_sessions", buildJsonObject { }).jsonObject["settings"]!!.jsonObject["singleWeight"].toString())
        assertTrue(howTo() != pair)
        runBlocking { access.undo(1) }
        assertEquals(pair, howTo())
    }

    @Test
    fun `catalogue exercises go into a session by id`() {
        val mine = call("list_exercises", buildJsonObject { put("kind", "strength") }).jsonObject["exercises"]!!.jsonArray
        assertTrue(mine.all { it.jsonObject["needsAnyOf"]!!.jsonArray.isEmpty() })
        val all = call("list_exercises", buildJsonObject { put("all", true) }).jsonObject["exercises"]!!.jsonArray
        assertTrue(all.size > mine.size)
        val alt = call("list_exercises", buildJsonObject { put("alternatives_to", "squat") }).jsonObject["exercises"]!!.jsonArray
        assertTrue(alt.none { it.jsonObject["id"]!!.jsonPrimitive.content == "squat" })
        val saved = call("save_support_session", buildJsonObject {
            put("date", TODAY); put("kind", "strength"); put("reason", "t")
            put("exercises", buildJsonArray { add(buildJsonObject { put("id", "plank") }); add(buildJsonObject { put("name", "Own move"); put("detail", "2 × 5") }) })
        }).jsonObject["session"]!!.jsonObject["exercises"]!!.jsonArray
        assertEquals("3 × 40 s", saved[0].jsonObject["detail"]!!.jsonPrimitive.content)
        assertTrue("id" !in saved[1].jsonObject)
        assertThrows<ToolException> {
            call("save_support_session", buildJsonObject { put("date", TODAY); put("kind", "strength"); put("reason", "t"); put("exercises", buildJsonArray { add(buildJsonObject { put("id", "nope") }) }) })
        }
    }
}
