package com.dlaczny.runningrhythms.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BestTimeTest {
    private val warsaw = Place("Warszawa", 52.23, 21.01)
    private val zone = ZoneId.of("Europe/Warsaw")
    private val s = BestTimeSettings(place = warsaw)
    private val winter = "2027-01-12"
    private val summer = "2027-07-20"
    private val hour = 3600.0

    private fun at(date: String, h: Int, m: Int = 0) = LocalDate.parse(date).atTime(h, m)
    private fun sun(date: String) = BestTimes.sun(warsaw, LocalDate.parse(date), zone)

    private fun day(date: String, feels: (Int) -> Double, change: (Int, HourForecast) -> HourForecast = { _, h -> h }) =
        (0..23).map { change(it, HourForecast(at(date, it), feels(it), 0, 0.0, 10.0, 1)) }

    /** 18°C at dawn, 33°C in the afternoon, cooling slowly in the evening. */
    private val heat = { h: Int -> when { h < 7 -> 18.0; h < 16 -> 18.0 + (h - 6) * 1.5; h < 19 -> 32.0; else -> 32.0 - (h - 18) * 4.0 } }

    @Test
    fun `sunrise and sunset are right to within a few minutes`() {
        fun near(expected: LocalTime, actual: LocalDateTime) = assertTrue(abs(expected.toSecondOfDay() - actual.toLocalTime().toSecondOfDay()) <= 240, "$expected vs $actual")
        val w = BestTimes.sun(warsaw, LocalDate.of(2026, 12, 21), zone)!!
        near(LocalTime.of(7, 43), w.rise); near(LocalTime.of(15, 25), w.set)
        val j = BestTimes.sun(warsaw, LocalDate.of(2026, 6, 21), zone)!!
        near(LocalTime.of(4, 14), j.rise); near(LocalTime.of(21, 1), j.set)
        assertEquals(LocalDate.of(2026, 6, 21), j.rise.toLocalDate())
        val sydney = BestTimes.sun(Place("Sydney", -33.87, 151.21), LocalDate.of(2026, 12, 21), ZoneId.of("Australia/Sydney"))!!
        near(LocalTime.of(5, 41), sydney.rise); near(LocalTime.of(20, 5), sydney.set)
        assertNull(BestTimes.sun(Place("Tromsø", 69.65, 18.96), LocalDate.of(2026, 12, 21), zone))
    }

    @Test
    fun `winter runs go to the daylight`() {
        val b = BestTimes.pick(winter, hour, s, day(winter, { if (it in 10..14) 2.0 else -2.0 }), sun(winter), null)!!
        assertEquals(false, b.dark)
        assertTrue(!b.start!!.isBefore(b.sunrise) && !b.end!!.isAfter(b.sunset))
        val text = BestTimes.text(b, Lang.PL)
        assertTrue(text.startsWith("Najlepiej ") && "sucho" in text && "odczuwalne 2°C" in text, text)
    }

    @Test
    fun `daylight works without a forecast`() {
        val b = BestTimes.pick(winter, hour, s, emptyList(), sun(winter), null)!!
        assertEquals(false, b.dark)
        assertNull(b.feelsC)
    }

    @Test
    fun `a busy day in winter falls back to the evening and says why`() {
        val b = BestTimes.pick(winter, hour, s, day(winter, { 1.0 }), sun(winter), listOf(Busy(at(winter, 7), at(winter, 17))), notBefore = at(winter, 7, 30))!!
        assertTrue(b.start!! >= at(winter, 17, 20))
        assertEquals(true, b.dark)
        assertTrue(b.noFreeDaylight)
        val text = BestTimes.text(b, Lang.PL)
        assertTrue(text.startsWith("Za dnia nie masz wolnego okna.") && "czołówkę" in text, text)
    }

    @Test
    fun `with daylight switched off darkness does not count`() {
        val warmEvening = day(winter, { if (it >= 18) 8.0 else 0.0 })
        assertTrue(BestTimes.pick(winter, hour, s.copy(daylight = false), warmEvening, sun(winter), null)!!.start!!.hour >= 18)
        assertTrue(BestTimes.pick(winter, hour, s, warmEvening, sun(winter), null)!!.start!!.hour < 15)
    }

    @Test
    fun `on a hot day the evening wins and the text compares it with the worst hour`() {
        val b = BestTimes.pick(summer, hour, s, day(summer, heat), sun(summer), null)!!
        assertTrue(b.start!!.hour >= 19, "$b")
        assertEquals(32, b.hottestC)
        assertTrue("zamiast 32°C" in BestTimes.text(b, Lang.PL))
        assertTrue("instead of 32°C" in BestTimes.text(b, Lang.EN))
    }

    @Test
    fun `a stormy hot evening moves the run to the early morning and is told the evening before`() {
        val f = day(summer, heat) { h, x -> if (h >= 17) x.copy(code = 95, rainMm = 6.0, rainChance = 90) else x }
        val early = BestTimes.earlyStart(summer, hour, s.copy(heatFromC = 18), f, sun(summer), null, LocalTime.of(9, 0))
        assertNotNull(early)
        assertTrue(early!!.start!!.hour < 9)
        assertNull(BestTimes.earlyStart(summer, hour, s, day(summer, heat), sun(summer), null, LocalTime.of(7, 0)))
    }

    @Test
    fun `rain and storms are avoided, and a storm all day is announced`() {
        val f = day(winter, { 5.0 }) { h, x -> if (h in 8..12) x.copy(rainMm = 2.0, rainChance = 90, code = 61) else x }
        val b = BestTimes.pick(winter, hour, s, f, sun(winter), null)!!
        assertFalse(b.wet)
        assertTrue(b.start!! >= at(winter, 13))
        val storm = BestTimes.pick(winter, hour, s, day(winter, { 5.0 }) { _, x -> x.copy(code = 95) }, sun(winter), null)!!
        assertTrue(storm.storm)
        assertTrue("burza" in BestTimes.text(storm, Lang.PL))
    }

    @Test
    fun `the calendar keeps its margin and a full day gives no hour`() {
        val busy = listOf(Busy(at(winter, 6), at(winter, 11)), Busy(at(winter, 13), at(winter, 22)))
        val b = BestTimes.pick(winter, hour, s, emptyList(), sun(winter), busy)!!
        assertEquals(at(winter, 11, 30), b.start)
        val full = BestTimes.pick(winter, hour, s, emptyList(), sun(winter), listOf(Busy(at(winter, 0), at(winter, 23))))!!
        assertNull(full.start)
        assertEquals("Nie widzę wolnego okna na ten bieg.", BestTimes.text(full, Lang.PL))
    }

    @Test
    fun `hours stay inside the allowed range and nothing is suggested without data or time`() {
        val b = BestTimes.pick(summer, 2 * hour, s.copy(from = "06:00", to = "20:00"), day(summer, heat), sun(summer), null)!!
        assertTrue(b.end!! <= at(summer, 20))
        assertNull(BestTimes.pick(winter, hour, s, emptyList(), null, null))
        assertNull(BestTimes.pick(winter, hour, s, emptyList(), sun(winter), null, notBefore = at(winter, 21, 30)))
    }

    @Test
    fun `settings are checked and stay silent until there is a place or a calendar`() {
        assertFalse(BestTimeSettings().active)
        assertTrue(s.active)
        assertTrue(BestTimeSettings(calendar = true).active)
        assertNull(s.problem())
        assertNotNull(s.copy(from = "20:00", to = "20:30").problem())
        assertNotNull(NotificationSettings(bestTime = s.copy(heatFromC = 99)).problem())
        assertFalse(NotificationSettings().eveningCheck)
        assertTrue(NotificationSettings(bestTime = s).eveningCheck)
    }

    @Test
    fun `an Open-Meteo forecast is read, with rain taken from the following entry`() {
        val body = """{"latitude":52.25,"hourly_units":{},"hourly":{"time":[1799748000,1799751600,1799755200],"apparent_temperature":[1.5,2.0,null],
            "precipitation_probability":[0,80,10],"precipitation":[0.0,1.2,0.0],"weather_code":[1,61,3],"wind_gusts_10m":[20.0,30.5,10.0]}}"""
        val f = OpenMeteo.parseForecast(body, zone)
        assertEquals(2, f.size)
        assertEquals(java.time.Instant.ofEpochSecond(1799748000).atZone(zone).toLocalDateTime(), f[0].start)
        assertEquals(2.0, f[0].feelsC)
        assertEquals(80, f[0].rainChance)
        assertEquals(1.2, f[0].rainMm)
        assertEquals(61, f[0].code)
    }

    @Test
    fun `places are searched by name and rounded to about a kilometre`() {
        val body = """{"results":[{"id":1,"name":"Łódź","latitude":51.77058,"longitude":19.47395,"country":"Polska","admin1":"Łódzkie"}],"generationtime_ms":0.5}"""
        val p = OpenMeteo.parseSearch(body).single()
        assertEquals(Place("Łódź", 51.77, 19.47), p.place)
        assertEquals("Łódź, Łódzkie, Polska", p.label)
        assertTrue(OpenMeteo.parseSearch("""{"generationtime_ms":0.5}""").isEmpty())
        assertTrue("name=%C5%81%C3%B3d%C5%BA" in OpenMeteo.searchUrl("Łódź ", Lang.PL))
        assertTrue("latitude=51.77&" in OpenMeteo.forecastUrl(Place("x", 51.77058, 19.47395)))
    }
}
