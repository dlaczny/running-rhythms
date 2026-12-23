package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class NotificationToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox())

    private fun call(name: String, args: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap()) = runBlocking { tools.call(name, JsonObject(args)) }

    @Test
    fun `reminders are off by default and the AI can turn them on`() {
        assertFalse(access.notif.workoutEnabled)
        assertEquals("false", call("get_notification_settings").jsonObject["workoutEnabled"]!!.jsonPrimitive.content)
        call("set_notification_settings", mapOf("workout_enabled" to JsonPrimitive(true), "workout_time" to JsonPrimitive("06:30"), "weekly_enabled" to JsonPrimitive(true), "weekly_day" to JsonPrimitive(6)))
        assertTrue(access.notif.workoutEnabled)
        assertEquals("06:30", access.notif.workoutTime)
        assertTrue(access.notif.weeklyEnabled)
        assertEquals(6, access.notif.weeklyDay)
    }

    @Test
    fun `bad values and no-op changes are refused`() {
        assertThrows<ToolException> { call("set_notification_settings", mapOf("workout_time" to JsonPrimitive("25:00"))) }
        assertThrows<ToolException> { call("set_notification_settings", mapOf("weekly_day" to JsonPrimitive(9))) }
        assertThrows<ToolException> { call("set_notification_settings", mapOf("workout_enabled" to JsonPrimitive(false))) }
    }
}
