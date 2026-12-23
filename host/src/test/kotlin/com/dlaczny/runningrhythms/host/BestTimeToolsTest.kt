package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.BestTime
import com.dlaczny.runningrhythms.domain.BestTimeSettings
import com.dlaczny.runningrhythms.domain.Place
import com.dlaczny.runningrhythms.domain.PlaceMatch
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BestTimeToolsTest {
    private val base = FakeAccess(testPlan())
    private val krakow = Place("Kraków", 50.06, 19.94)
    private val access = object : PlanAccess by base {
        override suspend fun findPlaces(name: String) = when (name) {
            "Kraków" -> listOf(PlaceMatch(krakow, "Małopolskie", "Polska"))
            "Nowa Wieś" -> listOf(PlaceMatch(Place("Nowa Wieś", 1.0, 2.0), "A", "Polska"), PlaceMatch(Place("Nowa Wieś", 3.0, 4.0), "B", "Polska"))
            "offline" -> error("no network")
            else -> emptyList()
        }
        override suspend fun calendars() = listOf(CalendarInfo(7, "Dom", true))
        override suspend fun bestRunTime(date: String, durationSec: Double, notBefore: LocalDateTime?) =
            BestTimeInfo(BestTime(date, LocalDate.parse(date).atTime(14, 0), LocalDate.parse(date).atTime(15, 0), feelsC = 2, dark = false), calendarBlocked = true)
    }
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox())
    private fun call(name: String, vararg args: Pair<String, JsonElement>) = runBlocking { tools.call(name, JsonObject(args.toMap())) }.jsonObject
    private fun text(s: String) = JsonPrimitive(s)

    @Test
    fun `the AI can read and change every setting`() {
        val shown = call("get_best_time_settings")
        assertEquals("Dom", shown["calendars"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)
        val r = call(
            "set_best_time_settings", "enabled" to JsonPrimitive(false), "place" to text("Kraków"), "weather" to JsonPrimitive(false), "daylight" to JsonPrimitive(false),
            "calendar" to JsonPrimitive(true), "calendar_ids" to JsonArray(listOf(JsonPrimitive(7))), "from" to text("07:00"), "to" to text("20:30"),
            "heat_from_c" to JsonPrimitive(22), "margin_min" to JsonPrimitive(30),
        )
        assertEquals(BestTimeSettings(false, krakow, false, false, true, listOf(7), "07:00", "20:30", 22, 30), base.notif.bestTime)
        assertTrue("allow the calendar" in r["note"]!!.jsonPrimitive.content)
        call("set_best_time_settings", "place" to text(""), "calendar_ids" to JsonArray(emptyList()))
        assertEquals(null, base.notif.bestTime.place)
        assertEquals(null, base.notif.bestTime.calendarIds)
    }

    @Test
    fun `namesake towns have to be chosen and bad values are refused`() {
        val e = assertThrows<ToolException> { call("set_best_time_settings", "place" to text("Nowa Wieś")) }
        assertTrue("1 = Nowa Wieś, B, Polska" in e.message!!)
        call("set_best_time_settings", "place" to text("Nowa Wieś"), "place_index" to JsonPrimitive(1))
        assertEquals(3.0, base.notif.bestTime.place!!.lat)
        for (bad in listOf("place" to text("Xyz"), "place" to text("offline"), "calendar_ids" to JsonArray(listOf(JsonPrimitive(8))), "from" to text("23:00"), "heat_from_c" to JsonPrimitive(90), "enabled" to JsonPrimitive(true)))
            assertThrows<ToolException>("$bad") { call("set_best_time_settings", bad) }
    }

    @Test
    fun `the suggestion needs something to go by and a day the forecast reaches`() {
        assertThrows<ToolException> { call("get_best_run_time", "date" to text(TODAY)) }
        base.notif = base.notif.copy(bestTime = BestTimeSettings(place = krakow))
        val r = call("get_best_run_time", "date" to text(TODAY))
        assertEquals("14:00", r["start"]!!.jsonPrimitive.content)
        assertTrue("14:00–15:00" in r["text"]!!.jsonPrimitive.content)
        assertEquals("true", r["calendarBlocked"]!!.jsonPrimitive.content)
        assertThrows<ToolException> { call("get_best_run_time", "date" to text("2026-12-20")) }
        assertThrows<ToolException> { call("get_best_run_time", "date" to text("2026-12-30")) }
    }
}
