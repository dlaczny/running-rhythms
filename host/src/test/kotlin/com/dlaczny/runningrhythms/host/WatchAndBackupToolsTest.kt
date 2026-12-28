package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.GarminLink
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.PaceMath
import com.dlaczny.runningrhythms.domain.PaceStates
import com.dlaczny.runningrhythms.domain.SimpleStep
import com.dlaczny.runningrhythms.domain.SimpleStepKind
import com.dlaczny.runningrhythms.domain.Watch
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.domain.WorkoutType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.jsonArray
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

class WatchAndBackupToolsTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox(), newId = { "n1" })
    private fun call(name: String, vararg a: Pair<String, String>) = runBlocking { tools.call(name, args(*a)) }
    private fun replace(w: Workout) { access.plan = access.plan!!.let { p -> p.copy(workouts = p.workouts.map { if (it.id == w.id) w else it }) } }

    @Test
    fun `the status shows what is current and what is outdated`() {
        val (a, b) = access.plan!!.future()
        replace(a.copy(garmin = GarminLink(1, a.date, "t", Watch.contentKey(a))))
        replace(b.copy(title = "Changed", garmin = GarminLink(2, b.date, "t", Watch.contentKey(b))))
        val states = call("get_watch_status").jsonObject["workouts"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["state"]!!.jsonPrimitive.content }
        assertEquals("current", states[a.id])
        assertEquals("outdated", states[b.id])
        assertTrue("not_sent" in states.values)
    }

    @Test
    fun `sending needs a Garmin sign-in and defaults to a week`() {
        assertThrows<ToolException> { call("send_to_watch") }
        access.garmin = true
        call("send_to_watch")
        assertEquals(emptyList<String>() to Dates.addDays(TODAY, 6), access.sent.single())
        val w = access.plan!!.future().first()
        runBlocking { tools.call("send_to_watch", buildJsonObject { put("ids", buildJsonArray { add(w.id) }) }) }
        assertEquals(listOf(w.id) to null, access.sent.last())
        val past = access.plan!!.workouts.first { it.date < TODAY }
        assertThrows<ToolException> { runBlocking { tools.call("send_to_watch", buildJsonObject { put("ids", buildJsonArray { add(past.id) }) }) } }
        assertThrows<ToolException> { call("send_to_watch", "days" to "40") }
        assertThrows<ToolException> { call("remove_from_watch", "id" to w.id) }
    }

    @Test
    fun `automatic sending is off until turned on`() {
        assertFalse(access.watch.autoSend)
        runBlocking { tools.call("set_watch_settings", buildJsonObject { put("auto_send", true); put("days", 10) }) }
        assertTrue(access.watch.autoSend)
        assertEquals(10, access.watch.days)
        assertThrows<ToolException> { call("set_watch_settings") }
    }

    @Test
    fun `a backup can be read, and restored with a reason, as text or as JSON`() {
        val text = call("export_backup").jsonObject["backup"]!!.jsonPrimitive.content
        assertThrows<ToolException> { call("import_backup", "backup" to text) }
        call("import_backup", "backup" to text, "reason" to "New phone")
        assertEquals(text, access.imported)
        access.imported = null
        runBlocking { tools.call("import_backup", buildJsonObject { put("backup", buildJsonObject { put("formatVersion", 1) }); put("reason", "x") }) }
        assertEquals(text, access.imported)
    }

    @Test
    fun `a better race result is offered and accepted as source race`() {
        val base = access.plan!!.profile.let { Generator.generatePlan(it.copy(paceState = PaceStates.fromRecentRace(it.recentRace))) }
        val vdot = base.weeks.first().speedVdot!!
        val steps = listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 5000.0))
        val sec = PaceMath.predictRaceTime(vdot + 2, 5000.0)
        val trial = Workout("tt", "2026-12-20", WorkoutType.TIME_TRIAL, "5K time trial", "", steps, 5.0, sec, completedActivityId = 9)
        access.plan = base.copy(workouts = (base.workouts + trial).sortedBy { it.date })
        access.runs = listOf(Activity(9, "Run", "2026-12-20 09:00:00", "running", 5010.0, sec))
        assertNotNull(call("get_pace_insights").jsonObject["raceOffer"])
        call("accept_pace_offer", "source" to "race", "reason" to "Great run")
        assertTrue(access.plan!!.profile.paceState!!.speed.vdot > base.profile.paceState!!.speed.vdot + 1.5)
        assertNull(runBlocking { tools.call("get_pace_insights", args()) }.jsonObject["raceOffer"]?.takeIf { it !is kotlinx.serialization.json.JsonNull })
        assertThrows<ToolException> { call("decline_pace_offer", "source" to "race") }
    }
}
