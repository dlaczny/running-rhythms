package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RaceToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "r-new" })

    private fun call(name: String, vararg a: Pair<String, String>) = runBlocking { tools.call(name, args(*a)) }

    @Test
    fun `adding a training race marks the plan outdated until regenerated`() {
        assertEquals("false", call("get_races").jsonObject["planOutdated"]!!.jsonPrimitive.content)
        val r = call("save_race", "date" to "2027-03-14", "distance" to "10k", "kind" to "training", "reason" to "sprawdzian formy").jsonObject
        assertEquals("true", r["planOutdated"]!!.jsonPrimitive.content)
        assertEquals("training", r["race"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
        assertTrue(runBlocking { access.changes(5) }.first().summary.startsWith("AI: added race"))

        call("regenerate_plan", "reason" to "nowy start")
        assertEquals(1, access.regenerated)
        assertEquals("false", call("get_races").jsonObject["planOutdated"]!!.jsonPrimitive.content)
        assertTrue(access.plan!!.workouts.any { it.raceId == "r-new" && it.date == "2027-03-14" })
    }

    @Test
    fun `goal time and kind can be changed on an existing race`() {
        call("save_race", "id" to "h1", "goal_time" to "1:44:30", "reason" to "cel")
        val race = call("get_races").jsonObject["races"]!!.jsonArray.single().jsonObject
        assertEquals(6270.0, race["goalTimeSec"]!!.jsonPrimitive.content.toDouble())
        call("save_race", "id" to "h1", "kind" to "training", "reason" to "easier")
        assertFalse(call("get_races").jsonObject["races"]!!.jsonArray.single().jsonObject.containsKey("goalTimeSec"))
    }

    @Test
    fun `refuses a second race in the same week and past dates`() {
        assertThrows<ToolException> { call("save_race", "date" to "2027-04-17", "distance" to "5k", "reason" to "x") }
        assertThrows<ToolException> { call("save_race", "date" to "2026-12-01", "distance" to "5k", "reason" to "x") }
        assertThrows<ToolException> { call("save_race", "date" to "2027-05-02", "distance" to "15k", "reason" to "x") }
    }

    @Test
    fun `the guide is readable by the AI`() {
        assertTrue(call("get_app_guide").jsonArray.size > 5)
        assertEquals("paces", call("get_app_guide", "section" to "paces").jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
        assertThrows<ToolException> { call("get_app_guide", "section" to "nope") }
    }

    @Test
    fun `deleting a race is logged`() {
        call("save_race", "date" to "2027-02-21", "distance" to "5k", "kind" to "training", "reason" to "x")
        call("delete_race", "id" to "r-new", "reason" to "rezygnacja")
        assertTrue(access.raceList.none { it.id == "r-new" })
        assertTrue(runBlocking { access.changes(1) }.first().summary.startsWith("AI: removed race"))
    }
}
