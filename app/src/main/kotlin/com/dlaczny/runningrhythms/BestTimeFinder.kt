package com.dlaczny.runningrhythms

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import com.dlaczny.runningrhythms.domain.BestTime
import com.dlaczny.runningrhythms.domain.BestTimeSettings
import com.dlaczny.runningrhythms.domain.BestTimes
import com.dlaczny.runningrhythms.domain.Busy
import com.dlaczny.runningrhythms.domain.HourForecast
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.OpenMeteo
import com.dlaczny.runningrhythms.domain.Place
import com.dlaczny.runningrhythms.domain.PlaceMatch
import com.dlaczny.runningrhythms.domain.SunTimes
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A calendar on the phone the runner can choose to respect. */
data class PhoneCalendar(val id: Long, val name: String, val visible: Boolean)

/** A suggestion and what it could not take into account. */
data class BestTimeResult(val best: BestTime?, val weatherMissing: Boolean, val calendarBlocked: Boolean)

/**
 * Collects the weather, daylight and busy times for a day and lets [BestTimes] pick the hour. From the calendar
 * only the times of events are read, never their titles, and nothing of it is stored or sent anywhere.
 */
class BestTimeFinder(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** The last forecast, for when the phone is offline. In the cache folder, so never in a backup. */
    private val cache = File(context.cacheDir, "forecast.json")

    fun calendarAllowed(): Boolean = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** The best hour on [date], not before [notBefore] when given. */
    suspend fun find(date: IsoDate, durationSec: Double, s: BestTimeSettings, notBefore: LocalDateTime? = null): BestTimeResult {
        val d = data(date, s)
        val best = if (s.active) BestTimes.pick(date, durationSec, s, d.forecast, d.sun, d.busy, notBefore) else null
        return BestTimeResult(best, s.place != null && s.weather && d.forecast.isEmpty(), s.calendar && !calendarAllowed())
    }

    /** Set when [date]'s run is best done before that morning's reminder at [reminderAt]. */
    suspend fun findEarly(date: IsoDate, durationSec: Double, s: BestTimeSettings, reminderAt: LocalTime): BestTime? {
        if (!s.active) return null
        val d = data(date, s)
        return BestTimes.earlyStart(date, durationSec, s, d.forecast, d.sun, d.busy, reminderAt)
    }

    private class DayData(val forecast: List<HourForecast>, val sun: SunTimes?, val busy: List<Busy>?)

    private suspend fun data(date: IsoDate, s: BestTimeSettings): DayData = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.parse(date)
        val place = s.place
        DayData(
            forecast = if (place != null && s.weather) forecast(place, zone).filter { it.start.toLocalDate() == day } else emptyList(),
            sun = place?.let { BestTimes.sun(it, day, zone) },
            busy = if (s.calendar && calendarAllowed()) runCatching { busy(day, zone, s.calendarIds) }.getOrNull() else null,
        )
    }

    /** The forecast, at most an hour old when online and at most [MAX_AGE_MS] old otherwise. An alarm has only seconds, so the wait is short. */
    private suspend fun forecast(place: Place, zone: ZoneId): List<HourForecast> {
        val url = OpenMeteo.forecastUrl(place)
        fun cached(maxAgeMs: Long): List<HourForecast>? = runCatching {
            if (System.currentTimeMillis() - cache.lastModified() !in 0..maxAgeMs) return null
            // First line: the address it came from, so a forecast for another place is not used.
            val (from, body) = cache.readText().split('\n', limit = 2)
            if (from == url) OpenMeteo.parseForecast(body, zone) else null
        }.getOrNull()
        cached(3_600_000)?.let { return it }
        val job = scope.async {
            runCatching {
                val body = get(url)
                OpenMeteo.parseForecast(body, zone).also { runCatching { cache.writeText(url + "\n" + body) } }
            }.getOrNull()
        }
        return withTimeoutOrNull(6_000) { job.await() } ?: cached(MAX_AGE_MS) ?: emptyList()
    }

    /** Towns called [name]. Throws when the search cannot be reached. */
    suspend fun places(name: String): List<PlaceMatch> = withContext(Dispatchers.IO) { OpenMeteo.parseSearch(get(OpenMeteo.searchUrl(name, currentLang()))) }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 5000
            c.readTimeout = 5000
            c.setRequestProperty("User-Agent", "running-rhythms")
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** The phone's calendars; empty without Android's permission. */
    suspend fun calendars(): List<PhoneCalendar> = withContext(Dispatchers.IO) {
        if (!calendarAllowed()) return@withContext emptyList()
        val out = mutableListOf<PhoneCalendar>()
        context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.VISIBLE), null, null, Calendars.CALENDAR_DISPLAY_NAME)?.use { c ->
            while (c.moveToNext()) out += PhoneCalendar(c.getLong(0), c.getString(1).orEmpty(), c.getInt(2) == 1)
        }
        out
    }

    /** Events that take the runner's time on [day]: not all-day, not marked free, not declined or cancelled. */
    private fun busy(day: LocalDate, zone: ZoneId, only: List<Long>?): List<Busy> {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, day.atStartOfDay(zone).toInstant().toEpochMilli())
            ContentUris.appendId(it, day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        }.build()
        val columns = arrayOf(Instances.BEGIN, Instances.END, Instances.CALENDAR_ID, Instances.ALL_DAY, Instances.AVAILABILITY, Instances.SELF_ATTENDEE_STATUS, Instances.STATUS, Instances.VISIBLE)
        val out = mutableListOf<Busy>()
        context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val counts = if (only != null) c.getLong(2) in only else c.getInt(7) == 1
                val takesTime = c.getInt(3) == 0 && c.getInt(4) != Events.AVAILABILITY_FREE &&
                    c.getInt(5) != Attendees.ATTENDEE_STATUS_DECLINED && (c.isNull(6) || c.getInt(6) != Events.STATUS_CANCELED)
                if (counts && takesTime) out += Busy(local(c.getLong(0), zone), local(c.getLong(1), zone))
            }
        }
        return out
    }

    private fun local(ms: Long, zone: ZoneId): LocalDateTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()

    private companion object {
        /** Long enough for the evening's forecast to serve the next morning. */
        const val MAX_AGE_MS = 14 * 3_600_000L
    }
}
