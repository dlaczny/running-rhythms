package com.dlaczny.runningrhythms.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class NotesAndPdfToolsTest {
    private val original = testPlan()
    private val access = FakeAccess(original)
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "new1" })

    private fun call(name: String, vararg a: Pair<String, String>) = runBlocking { tools.call(name, args(*a)) }

    @Test
    fun `a note is saved, shown, logged and cleared`() {
        val w = original.future().first()
        call("set_workout_note", "id" to w.id, "note" to "  Wear the carbon shoes ", "reason" to "AI advice")
        assertEquals("Wear the carbon shoes", access.plan!!.workouts.first { it.id == w.id }.note)
        assertEquals("Wear the carbon shoes", call("get_workout", "id" to w.id).jsonObject["workout"]!!.jsonObject["note"]!!.jsonPrimitive.content)
        assertTrue(runBlocking { access.changes(5) }.single().summary.contains("AI advice"))
        call("set_workout_note", "id" to w.id, "note" to "", "reason" to "clear")
        assertNull(access.plan!!.workouts.first { it.id == w.id }.note)
    }

    @Test
    fun `the AI cannot change a note on a past workout but can read it`() {
        val past = original.workouts.first { it.date < TODAY }
        assertThrows<ToolException> { call("set_workout_note", "id" to past.id, "note" to "Felt good", "reason" to "annotation") }
        assertNull(access.plan!!.workouts.first { it.id == past.id }.note)
        call("get_workout", "id" to past.id)
    }

    @Test
    fun `bad notes are refused`() {
        val w = original.future().first()
        assertThrows<ToolException> { call("set_workout_note", "id" to w.id, "note" to "x".repeat(1001), "reason" to "r") }
        assertThrows<ToolException> { call("set_workout_note", "id" to w.id, "note" to "", "reason" to "r") }
    }

    @Test
    fun `pdf export returns base64 from the device and fails without one`() {
        assertThrows<ToolException> { call("export_plan_pdf") }
        val pdf = "%PDF-1.4 test".toByteArray()
        val withPdf = object : PlanAccess by access { override suspend fun planPdf(from: String?, to: String?) = pdf }
        val t = PlanTools(withPdf, FutureGuard { TODAY }, ProposalBox())
        val r = runBlocking { t.call("export_plan_pdf", args("from" to "2026-12-21")) }.jsonObject
        assertEquals(pdf.size, r["bytes"]!!.jsonPrimitive.content.toInt())
        assertEquals(String(pdf), String(java.util.Base64.getDecoder().decode(r["base64"]!!.jsonPrimitive.content)))
        assertThrows<ToolException> { runBlocking { t.call("export_plan_pdf", args("from" to "2026-12-30", "to" to "2026-12-22")) } }
    }
}
