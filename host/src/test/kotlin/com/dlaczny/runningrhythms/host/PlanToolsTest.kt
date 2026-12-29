package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.GarminLink
import com.dlaczny.runningrhythms.domain.WorkoutType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PlanToolsTest {
    private val original = testPlan()
    private val access = FakeAccess(original)
    private val proposals = ProposalBox()
    private val tools = PlanTools(access, FutureGuard { TODAY }, proposals, newId = { "new1" })

    private fun call(name: String, vararg a: Pair<String, String>) = runBlocking { tools.call(name, args(*a)) }

    private val future get() = original.future()
    private val past get() = original.workouts.first { it.date < TODAY }

    @Test
    fun `overview says what is editable from`() {
        val o = call("get_overview").jsonObject
        assertEquals(TODAY, o["editableFrom"]!!.jsonPrimitive.content)
        assertTrue(o["upcomingWorkoutCount"]!!.jsonPrimitive.content.toInt() > 0)
    }

    @Test
    fun `workouts default to today onwards and mark editability`() {
        val list = call("get_workouts").jsonArray
        assertTrue(list.all { it.jsonObject["date"]!!.jsonPrimitive.content >= TODAY })
        assertTrue(list.all { it.jsonObject["editable"]!!.jsonPrimitive.content.toBoolean() || it.jsonObject["race"] != null })
        val withPast = call("get_workouts", "from" to "2026-12-14").jsonArray
        assertTrue(withPast.any { it.jsonObject["editable"]!!.jsonPrimitive.content == "false" })
    }

    @Test
    fun `an uphill workout tells which hill to look for, others do not`() {
        val hills = original.workouts.first { it.type == WorkoutType.HILLS }
        val hill = call("get_workout", "id" to hills.id).jsonObject["hill"]!!.jsonObject
        assertEquals("4", hill["gradeMin"]!!.jsonPrimitive.content)
        assertTrue(hill["idealLengthM"]!!.jsonPrimitive.content.toInt() > hill["minLengthM"]!!.jsonPrimitive.content.toInt())
        val long = original.workouts.first { it.type == WorkoutType.LONG }
        assertFalse("hill" in call("get_workout", "id" to long.id).jsonObject)
    }

    @Test
    fun `moving a future workout saves at once and logs it as AI`() {
        val w = future.first()
        val target = "2026-12-30"
        call("move_workout", "id" to w.id, "date" to target, "reason" to "Day off")
        assertEquals(target, access.plan!!.workouts.first { it.id == w.id }.date)
        val log = runBlocking { access.changes(5) }.single()
        assertEquals("ai", log.author)
        assertTrue(log.summary.contains("Day off"))
    }

    @Test
    fun `the past is read only`() {
        assertThrows<ToolException> { call("move_workout", "id" to past.id, "date" to "2026-12-30", "reason" to "x") }
        assertThrows<ToolException> { call("update_workout", "id" to past.id, "title" to "Nowy", "reason" to "x") }
        assertThrows<ToolException> { call("remove_workout", "id" to past.id, "reason" to "x") }
        assertThrows<ToolException> { call("move_workout", "id" to future.first().id, "date" to "2026-12-20", "reason" to "x") }
        assertThrows<ToolException> { call("add_workout", "date" to "2026-12-01", "type" to "easy", "title" to "t", "reason" to "x") }
        assertEquals(0, access.saves)
    }

    @Test
    fun `a completed workout today is locked, an open one is not`() {
        val todays = future.first { it.date == TODAY || true }.copy(date = TODAY)
        val done = todays.copy(id = "done", completedActivityId = 7)
        access.plan = original.copy(workouts = original.workouts + done + todays.copy(id = "open"))
        assertThrows<ToolException> { call("update_workout", "id" to "done", "title" to "x", "reason" to "x") }
        call("update_workout", "id" to "open", "title" to "x", "reason" to "x")
        assertEquals("x", access.plan!!.workouts.first { it.id == "open" }.title)
    }

    @Test
    fun `races cannot be moved, removed or retyped`() {
        val race = original.workouts.first { it.raceId != null }
        assertThrows<ToolException> { call("move_workout", "id" to race.id, "date" to "2027-04-12", "reason" to "x") }
        assertThrows<ToolException> { call("remove_workout", "id" to race.id, "reason" to "x") }
        assertThrows<ToolException> { call("update_workout", "id" to race.id, "type" to "easy", "reason" to "x") }
    }

    @Test
    fun `a reason is required`() {
        assertThrows<ToolException> { call("remove_workout", "id" to future.first().id) }
        assertThrows<ToolException> { call("remove_workout", "id" to future.first().id, "reason" to "  ") }
    }

    @Test
    fun `new steps are remeasured`() {
        val w = future.first()
        val steps = buildJsonArray {
            add(buildJsonObject { put("kind", "warmup"); put("distanceM", 2000.0) })
            add(buildJsonObject { put("kind", "run"); put("distanceM", 6000.0); put("zone", "threshold") })
            add(buildJsonObject { put("kind", "cooldown"); put("distanceM", 2000.0) })
        }
        runBlocking {
            tools.call("update_workout", buildJsonObject { put("id", w.id); put("reason", "more tempo"); put("steps", steps) })
        }
        val after = access.plan!!.workouts.first { it.id == w.id }
        assertEquals(10.0, after.plannedKm, 0.05)
        assertNotEquals(w.estDurationSec, after.estDurationSec)
    }

    @Test
    fun `bad steps are refused with a reason`() {
        val bad = buildJsonArray { add(buildJsonObject { put("kind", "run"); put("distanceM", 1000.0); put("timeSec", 300.0) }) }
        val e = assertThrows<ToolException> {
            runBlocking { tools.call("update_workout", buildJsonObject { put("id", future.first().id); put("reason", "x"); put("steps", bad) }) }
        }
        assertTrue(e.message!!.contains("exactly one"))
        assertEquals(0, access.saves)
    }

    @Test
    fun `add, swap and remove`() {
        val a = future[0]
        val b = future[1]
        call("swap_workouts", "id_a" to a.id, "id_b" to b.id, "reason" to "x")
        assertEquals(b.date, access.plan!!.workouts.first { it.id == a.id }.date)
        assertEquals(a.date, access.plan!!.workouts.first { it.id == b.id }.date)

        val steps = buildJsonArray { add(buildJsonObject { put("kind", "run"); put("distanceM", 5000.0) }) }
        runBlocking {
            tools.call("add_workout", buildJsonObject {
                put("date", "2026-12-28"); put("type", "easy"); put("title", "Dodatkowy"); put("steps", steps); put("reason", "x")
            })
        }
        assertEquals("Dodatkowy", access.plan!!.workouts.first { it.id == "new1" }.title)

        call("remove_workout", "id" to "new1", "reason" to "x")
        assertTrue(access.plan!!.workouts.none { it.id == "new1" })
        assertEquals(3, runBlocking { access.changes(10) }.size)
    }

    @Test
    fun `a change to a workout on the watch keeps its link and says it is updated there`() {
        val w = future.first().copy(garmin = GarminLink(5, future.first().date, "2026-12-20T10:00:00Z"))
        access.plan = original.copy(workouts = original.workouts.map { if (it.id == w.id) w else it })
        val out = call("move_workout", "id" to w.id, "date" to "2026-12-31", "reason" to "x").jsonObject
        assertTrue(out["note"]!!.jsonPrimitive.content.contains("updated automatically"))
        val after = access.plan!!.workouts.first { it.id == w.id }
        assertEquals(5L, after.garmin!!.workoutId)
        assertEquals(w.date, after.movedFrom)
    }

    @Test
    fun `goal and pace changes are only proposals`() {
        val out = call("propose_change", "title" to "Goal 1:40 for the half marathon", "details" to "The last 10K was faster").jsonObject
        assertEquals(1, proposals.proposals.value.size)
        assertEquals(original, access.plan)
        assertEquals(0, access.saves)
        assertTrue(out["note"]!!.jsonPrimitive.content.contains("Nothing in the plan"))
    }

    @Test
    fun `undoing an older change also undoes every later one`() {
        val a = future[0]
        val b = future[1]
        call("move_workout", "id" to a.id, "date" to "2026-12-30", "reason" to "x")
        call("move_workout", "id" to b.id, "date" to "2026-12-31", "reason" to "x")
        val log = runBlocking { access.changes(10) }
        val r = call("undo_change", "id" to log.last().id.toString()).jsonObject
        assertEquals(1, r["alsoUndone"]!!.jsonArray.size)
        assertEquals(a.date, access.plan!!.workouts.first { it.id == a.id }.date)
        assertEquals(b.date, access.plan!!.workouts.first { it.id == b.id }.date)
        assertThrows<ToolException> { call("undo_change", "id" to log.first().id.toString()) }
    }

    @Test
    fun `runs can be read but there is no tool that edits them`() {
        access.runs = listOf(Activity(1, "Run", "2026-12-19 07:00:00", "running", 10000.0, 3000.0))
        val runs = call("get_activities").jsonArray
        assertEquals(1, runs.size)
        val writers = tools.tools.filter { !it.readOnly }.map { it.name }
        // refresh_runs only re-downloads what Garmin recorded; nothing lets the AI write a run.
        assertFalse(writers.any { "activit" in it || "garmin" in it })
    }

    @Test
    fun `missed workouts are listed with a suggestion and can be skipped or moved`() {
        val missed = original.workouts.filter { it.date < TODAY && it.date >= "2026-12-11" && it.completedActivityId == null }
        if (missed.isEmpty()) return
        val listed = call("get_missed_workouts").jsonObject
        assertEquals(missed.size, listed["count"]!!.jsonPrimitive.content.toInt())
        val w = missed.last()
        call("reschedule_missed_workout", "id" to w.id, "action" to "skip", "reason" to "test")
        assertEquals("skipped", access.plan!!.workouts.first { it.id == w.id }.skipped)
        assertThrows<ToolException> { call("reschedule_missed_workout", "id" to w.id, "action" to "skip", "reason" to "test") }
        val c = call("compare_workout", "id" to future.first().id).jsonObject
        assertEquals("false", c["matched"]!!.jsonPrimitive.content)
    }

    @Test
    fun `race forecast answers whether the goal is realistic`() {
        val all = call("get_race_forecast").jsonArray
        assertTrue(all.isNotEmpty())
        val f = all.first().jsonObject
        assertTrue(f["verdict"]!!.jsonPrimitive.content.isNotEmpty())
        assertTrue(f["text"]!!.jsonPrimitive.content.isNotEmpty())
        val one = call("get_race_forecast", "race_id" to f["raceId"]!!.jsonPrimitive.content).jsonArray
        assertEquals(1, one.size)
        assertThrows<ToolException> { call("get_race_forecast", "race_id" to "nope") }
    }

    @Test
    fun `weekly summary is readable and defaults to the current week`() {
        val s = call("get_weekly_summary").jsonObject
        assertEquals(com.dlaczny.runningrhythms.domain.Dates.mondayOf(TODAY), s["weekStart"]!!.jsonPrimitive.content)
        assertTrue(s["text"]!!.jsonPrimitive.content.contains("Week"))
        val other = call("get_weekly_summary", "date" to "2026-12-16").jsonObject
        assertEquals("2026-12-14", other["weekStart"]!!.jsonPrimitive.content)
        assertThrows<ToolException> { call("get_weekly_summary", "date" to "nonsense") }
    }

    @Test
    fun `no plan gives a clear message`() {
        access.plan = null
        assertThrows<ToolException> { call("get_workouts") }
    }

    private fun alternativesOf(id: String) = call("list_workout_alternatives", "id" to id).jsonObject

    @Test
    fun `alternatives are listed with a preview and swapping replaces the workout in the future plan`() {
        val w = future.first { it.type != com.dlaczny.runningrhythms.domain.WorkoutType.LONG && it.type != com.dlaczny.runningrhythms.domain.WorkoutType.PROGRESSION }
        val list = alternativesOf(w.id)
        assertTrue(list["replaceAllowed"]!!.jsonPrimitive.content.toBoolean())
        val alts = list["alternatives"]!!.jsonArray
        assertTrue(alts.size in 1..3)
        val pick = alts.first().jsonObject
        assertTrue(pick["steps"]!!.jsonArray.isNotEmpty())
        call("apply_workout_alternative", "id" to w.id, "alternative" to pick["id"]!!.jsonPrimitive.content, "reason" to "No time")
        val after = access.plan!!.workouts.first { it.id == w.id }
        assertEquals(w.date, after.date)
        assertEquals(pick["title"]!!.jsonPrimitive.content, after.title)
        assertEquals(original.workouts.size, access.plan!!.workouts.size)
        val log = runBlocking { access.changes(5) }.single()
        assertEquals("ai", log.author)
        assertTrue(log.summary.contains("No time") && log.summary.contains("Replaced"))
        // and it can be undone
        call("undo_change", "id" to log.id.toString())
        assertEquals(w, access.plan!!.workouts.first { it.id == w.id })
    }

    @Test
    fun `a long run only offers shortening, and the past and races cannot be swapped`() {
        val long = future.filter { it.type == com.dlaczny.runningrhythms.domain.WorkoutType.LONG }.maxBy { it.plannedKm }
        val list = alternativesOf(long.id)
        assertFalse(list["replaceAllowed"]!!.jsonPrimitive.content.toBoolean())
        val alts = list["alternatives"]!!.jsonArray
        assertTrue(alts.isNotEmpty() && alts.all { it.jsonObject["kind"]!!.jsonPrimitive.content == "shorter" })
        call("apply_workout_alternative", "id" to long.id, "alternative" to alts.first().jsonObject["id"]!!.jsonPrimitive.content, "reason" to "Short on time")
        assertTrue(access.plan!!.workouts.first { it.id == long.id }.plannedKm < long.plannedKm)

        assertThrows<ToolException> { call("apply_workout_alternative", "id" to future.first().id, "alternative" to "nope", "reason" to "x") }
        assertThrows<ToolException> { call("apply_workout_alternative", "id" to past.id, "alternative" to "shorter-1", "reason" to "x") }
        assertTrue(alternativesOf(past.id)["alternatives"]!!.jsonArray.isEmpty())
        val race = original.workouts.first { it.raceId != null }
        assertThrows<ToolException> { call("apply_workout_alternative", "id" to race.id, "alternative" to "shorter-1", "reason" to "x") }
    }

    @Test
    fun `report illness eases workouts, logs it and can be ended`() {
        val r = call("report_illness", "severity" to "2", "reason" to "Flu").jsonObject
        assertTrue(r["workoutsEased"]!!.jsonPrimitive.content.toInt() > 0)
        assertEquals(1, call("get_recovery").jsonObject["periods"]!!.jsonArray.size)
        assertTrue(access.plan!!.workouts.any { it.eased != null })
        assertThrows<ToolException> { call("report_illness", "severity" to "5", "reason" to "x") }
        val id = call("get_recovery").jsonObject["periods"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
        call("end_illness", "id" to id, "reason" to "Better")
        assertTrue(access.plan!!.workouts.none { it.eased != null })
    }
}
