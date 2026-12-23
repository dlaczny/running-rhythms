package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OnboardingToolsTest {
    private val access = FakeAccess(null)
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "id" + (n++) })
    private var n = 0

    private fun call(name: String, a: JsonObject = buildJsonObject {}) = runBlocking { tools.call(name, a) }
    private fun reason() = buildJsonObject { put("reason", "test") }

    @Test
    fun `a fresh app says so instead of failing`() {
        val o = call("get_onboarding").jsonObject
        assertEquals("false", o["hasPlan"]!!.jsonPrimitive.content)
        assertEquals("false", o["onboardingDone"]!!.jsonPrimitive.content)
        assertEquals("false", o["garminConnected"]!!.jsonPrimitive.content)
        // The overview answers the same way with no plan.
        assertEquals("false", call("get_overview").jsonObject["hasPlan"]!!.jsonPrimitive.content)
    }

    @Test
    fun `app status is readable and says when releases are unknown`() {
        val o = call("get_app_status").jsonObject
        assertEquals("false", o["garminSignInNeeded"]!!.jsonPrimitive.content)
        assertEquals("unknown", o["update"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a goal alone builds a plan with defaults and ends onboarding`() {
        val r = call("create_plan", buildJsonObject {
            put("reason", "new runner")
            put("goal", buildJsonObject { put("distance", "10k") })
        }).jsonObject
        assertEquals("true", r["ok"]!!.jsonPrimitive.content)
        assertNotNull(r["note"]) // no result given: estimated
        assertNotNull(access.plan)
        assertTrue(access.onboarding)
        assertEquals(1, access.raceList.size)
        assertEquals("true", call("get_onboarding").jsonObject["hasPlan"]!!.jsonPrimitive.content)
    }

    @Test
    fun `races and a result build a plan`() {
        call("create_plan", buildJsonObject {
            put("reason", "r")
            put("level", "advanced")
            put("current_result_km", 10.0); put("current_result_time", "45:00")
            put("races", buildJsonArray {
                add(buildJsonObject { put("date", "2027-05-09"); put("distance", "half"); put("goal_time", "1:40:00") })
            })
        })
        assertEquals(1, access.plan!!.profile.races.size)
        assertEquals(2700.0, access.plan!!.profile.recentRace.timeSec)
    }

    @Test
    fun `needs races or a goal, not both, and refuses a second plan`() {
        assertThrows<ToolException> { call("create_plan", reason()) }
        assertThrows<ToolException> {
            call("create_plan", buildJsonObject {
                put("reason", "x"); put("goal", buildJsonObject { put("distance", "5k") })
                put("races", buildJsonArray { add(buildJsonObject { put("date", "2027-05-09"); put("distance", "half") }) })
            })
        }
        call("create_plan", buildJsonObject { put("reason", "x"); put("goal", buildJsonObject { put("distance", "5k") }) })
        assertThrows<ToolException> { call("create_plan", buildJsonObject { put("reason", "x"); put("goal", buildJsonObject { put("distance", "5k") }) }) }
    }

    @Test
    fun `bad input is refused`() {
        fun goal(extra: JsonObject.() -> Unit = {}) = buildJsonObject { put("reason", "x"); put("goal", buildJsonObject { put("distance", "5k"); put("weeks", 1) }) }
        assertThrows<ToolException> { call("create_plan", goal()) }
        assertThrows<ToolException> { call("create_plan", buildJsonObject { put("reason", "x"); put("level", "pro"); put("goal", buildJsonObject { put("distance", "5k") }) }) }
        assertNull(access.plan)
    }

    @Test
    fun `skipping the welcome screens is remembered`() {
        call("complete_onboarding", reason())
        assertTrue(access.onboarding)
        assertEquals("true", call("get_onboarding").jsonObject["onboardingDone"]!!.jsonPrimitive.content)
        assertFalse(access.plan != null)
    }

    @Test
    fun `other tools point to create_plan when there is no plan`() {
        val e = assertThrows<ToolException> { call("get_workouts") }
        assertTrue(e.message!!.contains("create_plan"))
    }
}
