package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Level
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SettingsToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "id-new" })

    private fun call(name: String, args: Map<String, kotlinx.serialization.json.JsonElement>) = runBlocking { tools.call(name, JsonObject(args)) }
    private fun ints(vararg d: Int) = JsonArray(d.map { JsonPrimitive(it) })

    @Test
    fun `the AI changes run days, level and current result and the plan follows`() {
        val p = access.plan!!.profile
        val days = intArrayOf(1, 3, 5, p.longRunDay).distinct().sorted().toIntArray()
        val r = call("update_settings", mapOf(
            "run_days" to ints(*days), "level" to JsonPrimitive("advanced"),
            "current_result_km" to JsonPrimitive(10.0), "current_result_time" to JsonPrimitive("45:00"),
            "reason" to JsonPrimitive("test"),
        )).jsonObject
        assertEquals("true", r["ok"]!!.jsonPrimitive.content)
        val now = access.plan!!.profile
        assertEquals(days.toList(), now.runDays)
        assertEquals(Level.ADVANCED, now.level)
        assertEquals(2700.0, now.recentRace.timeSec)
        assertNotEquals(p, now)
        assertTrue(runBlocking { access.changes(1) }.first().summary.startsWith("AI: training settings changed"))
    }

    @Test
    fun `the long-run day must stay a run day`() {
        val p = access.plan!!.profile
        val other = (0..6).first { it != p.longRunDay }
        val other2 = (0..6).first { it != p.longRunDay && it != other }
        assertThrows<ToolException> { call("update_settings", mapOf("run_days" to ints(other, other2), "reason" to JsonPrimitive("x"))) }
    }

    @Test
    fun `overview shows the days the plan really uses and workouts carry a status`() {
        val o = call("get_overview", emptyMap()).jsonObject
        assertTrue(o["runDaysNext4Weeks"]!!.jsonObject.isNotEmpty())
        val w = call("get_workouts", emptyMap()).jsonArray.first().jsonObject
        assertEquals("planned", w["status"]!!.jsonPrimitive.content)
    }
}
