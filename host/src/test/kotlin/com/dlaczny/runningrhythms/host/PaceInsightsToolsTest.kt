package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PaceInsightsToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "n1" })
    private fun call(name: String, vararg a: Pair<String, String>) = runBlocking { tools.call(name, args(*a)) }

    @Test
    fun `without runs the insights only monitor`() {
        val r = call("get_pace_insights").jsonObject
        assertEquals("monitoring", r["combined"]!!.jsonPrimitive.content)
        assertEquals(2, r["sources"]!!.jsonArray.size)
    }

    @Test
    fun `there is nothing to accept or decline without an offer`() {
        assertThrows<ToolException> { call("accept_pace_offer", "source" to "speed", "reason" to "x") }
        assertThrows<ToolException> { call("decline_pace_offer", "source" to "speed", "reason" to "too_hard") }
        assertThrows<ToolException> { call("accept_pace_offer", "source" to "pace", "reason" to "x") }
    }

    @Test
    fun `the tools are listed and only accept and decline write`() {
        val byName = tools.tools.associateBy { it.name }
        assertTrue(byName.getValue("get_pace_insights").readOnly)
        assertTrue(!byName.getValue("accept_pace_offer").readOnly)
        assertTrue(!byName.getValue("decline_pace_offer").readOnly)
    }
}
