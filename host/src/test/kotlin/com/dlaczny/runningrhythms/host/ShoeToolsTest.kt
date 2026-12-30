package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ShoeToolsTest {
    private val run = com.dlaczny.runningrhythms.domain.Activity(77L, "Easy", "2026-12-20 08:00:00", "running", 10_000.0, 3000.0)
    private val access = FakeAccess(testPlan(), runs = listOf(run))
    private var n = 0
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "s${++n}" })

    private fun call(name: String, vararg a: Pair<String, String>) = runBlocking {
        tools.call(name, kotlinx.serialization.json.buildJsonObject {
            for ((k, v) in a) put(k, if (v.startsWith("[")) kotlinx.serialization.json.Json.parseToJsonElement(v) else kotlinx.serialization.json.JsonPrimitive(v))
        })
    }

    @Test
    fun `shoes are stored with mileage, notes and a recommendation set by the AI`() {
        call("save_shoe", "name" to "Pegasus 41", "start_km" to "120", "retire_at_km" to "700", "notes" to "daily trainer", "reason" to "new pair")
        call("set_run_shoe", "shoe_id" to "s1", "from" to "2026-12-01", "to" to "2026-12-31", "reason" to "same shoes all month")
        call("set_shoe_recommendation", "shoe_id" to "s1", "run_types" to "[\"easy\",\"long\"]", "reason" to "cushioned for volume")
        val shoe = call("get_shoes").jsonObject["shoes"]!!.jsonArray.single().jsonObject
        assertEquals(130.0, shoe["km"]!!.jsonPrimitive.content.toDouble())
        assertEquals(570.0, shoe["kmLeft"]!!.jsonPrimitive.content.toDouble())
        val rec = shoe["recommendation"]!!.jsonObject
        assertEquals(listOf("easy", "long"), rec["runTypes"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(call("get_shoes").jsonObject["unassignedRuns"]!!.jsonArray.isEmpty())
        assertTrue(runBlocking { access.changes(5) }.first().summary.startsWith("AI: "))
    }

    @Test
    fun `get_shoes says when the plan takes a shoe to its limit`() {
        call("save_shoe", "name" to "Daily", "start_km" to "500", "retire_at_km" to "600", "reason" to "x")
        fun forecast() = call("get_shoes").jsonObject["shoes"]!!.jsonArray.single().jsonObject["forecast"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals("no_planned_runs", forecast()["status"])
        call("set_shoe_recommendation", "shoe_id" to "s1", "run_types" to "[\"all\"]", "reason" to "x")
        val f = forecast()
        assertEquals("date_known", f["status"])
        var sum = 500.0
        val expected = access.plan!!.workouts.filter { it.date >= TODAY }.sortedBy { it.date }.first { sum += it.plannedKm; sum >= 600 }.date
        assertEquals(expected, f["replaceDate"])
        call("save_shoe", "id" to "s1", "retire_at_km" to "0", "reason" to "x")
        assertTrue("forecast" !in call("get_shoes").jsonObject["shoes"]!!.jsonArray.single().jsonObject)
    }

    @Test
    fun `workouts show the shoes recommended for their kind of run`() {
        for (name in listOf("Daily", "Fast", "Old")) call("save_shoe", "name" to name, "reason" to "x")
        call("set_shoe_recommendation", "shoe_id" to "s1", "run_types" to "[\"all\"]", "reason" to "for everything")
        call("set_shoe_recommendation", "shoe_id" to "s2", "run_types" to "[\"long\"]", "reason" to "carbon")
        call("set_shoe_recommendation", "shoe_id" to "s3", "run_types" to "[\"long\"]", "reason" to "worn")
        call("save_shoe", "id" to "s3", "retired" to "true", "reason" to "worn out")
        fun names(o: kotlinx.serialization.json.JsonObject) = o["recommendedShoes"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        val listed = call("get_workouts").jsonArray.map { it.jsonObject }
        val byType = listed.groupBy { it["type"]!!.jsonPrimitive.content }
        assertTrue(byType.keys.containsAll(listOf("easy", "long")))
        byType.forEach { (type, ws) -> ws.forEach { assertEquals(listOf(if (type == "long") "Fast" else "Daily"), names(it)) } }
        assertEquals(listOf("Fast"), names(call("get_workout", "id" to byType["long"]!!.first()["id"]!!.jsonPrimitive.content).jsonObject))
    }

    @Test
    fun `deleting a shoe drops its recommendation and run assignments`() {
        call("save_shoe", "name" to "A", "reason" to "x")
        call("set_run_shoe", "shoe_id" to "s1", "activity_ids" to "[77]", "reason" to "x")
        call("delete_shoe", "id" to "s1", "reason" to "x")
        assertTrue(access.shoeData.shoes.isEmpty() && access.shoeData.runShoes.isEmpty())
    }

    @Test
    fun `refuses unknown shoes, runs and run types`() {
        assertThrows<ToolException> { call("save_shoe", "reason" to "x") }
        call("save_shoe", "name" to "A", "reason" to "x")
        assertThrows<ToolException> { call("set_run_shoe", "shoe_id" to "nope", "activity_ids" to "[77]", "reason" to "x") }
        assertThrows<ToolException> { call("set_run_shoe", "shoe_id" to "s1", "activity_ids" to "[1]", "reason" to "x") }
        assertThrows<ToolException> { call("set_shoe_recommendation", "shoe_id" to "s1", "run_types" to "[\"swim\"]", "reason" to "x") }
    }
}
