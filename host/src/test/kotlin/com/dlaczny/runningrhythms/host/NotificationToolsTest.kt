package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.NotificationSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class NotificationToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox())

    private fun call(name: String, args: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap()) = runBlocking { tools.call(name, JsonObject(args)) }

    @Test
    fun `all but the evening reminder are on by default and the AI can change each one`() {
        val shown = call("get_notification_settings").jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(17, shown.size)
        assertEquals(setOf("tomorrowEnabled"), shown.filterValues { it == "false" }.keys)
        call(
            "set_notification_settings",
            listOf("workout", "done", "missed", "race", "weekly", "garmin", "shoes").associate { "${it}_enabled" to JsonPrimitive(false) } +
                mapOf("strava_title" to JsonPrimitive(false), "tomorrow_enabled" to JsonPrimitive(true), "weekly_day" to JsonPrimitive(6), "shoes_km" to JsonPrimitive(150)) +
                listOf("workout", "tomorrow", "missed", "race", "weekly", "shoes").associate { "${it}_time" to JsonPrimitive("06:30") },
        )
        assertEquals(
            NotificationSettings(
                workoutEnabled = false, workoutTime = "06:30", tomorrowEnabled = true, tomorrowTime = "06:30", doneEnabled = false, stravaTitle = false,
                missedEnabled = false, missedTime = "06:30", raceEnabled = false, raceTime = "06:30",
                weeklyEnabled = false, weeklyDay = 6, weeklyTime = "06:30", garminEnabled = false, shoesEnabled = false, shoesTime = "06:30", shoesKm = 150,
            ),
            access.notif,
        )
    }

    @Test
    fun `bad values and no-op changes are refused`() {
        assertThrows<ToolException> { call("set_notification_settings", mapOf("workout_time" to JsonPrimitive("25:00"))) }
        assertThrows<ToolException> { call("set_notification_settings", mapOf("weekly_day" to JsonPrimitive(9))) }
        assertThrows<ToolException> { call("set_notification_settings", mapOf("shoes_km" to JsonPrimitive(0))) }
        assertThrows<ToolException> { call("set_notification_settings", mapOf("workout_enabled" to JsonPrimitive(true))) }
    }
}
