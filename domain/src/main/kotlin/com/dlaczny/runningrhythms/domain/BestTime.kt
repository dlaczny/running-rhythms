package com.dlaczny.runningrhythms.domain

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** A town picked by the runner. The coordinates are rounded to about a kilometre: weather needs no more. */
@Serializable
data class Place(val name: String, val lat: Double, val lon: Double)

/** What the app may look at when it suggests an hour for a run, and the hours it may suggest. */
@Serializable
data class BestTimeSettings(
    val enabled: Boolean = true,
    /** Without a place there is no weather and no daylight. */
    val place: Place? = null,
    val weather: Boolean = true,
    /** Prefer running while the sun is up. */
    val daylight: Boolean = true,
    /** Avoid busy times in the phone's calendars. Needs Android's calendar permission. */
    val calendar: Boolean = false,
    /** Calendars to look at; null means every calendar visible on the phone. */
    val calendarIds: List<Long>? = null,
    /** The run has to fit between these hours, every day of the week. */
    val from: String = "06:00",
    val to: String = "22:00",
    /** From this "feels like" temperature (°C) up, cooler hours win over daylight. */
    val heatFromC: Int = 25,
    /** Free time kept before and after the run when the calendar is used, in minutes. */
    val marginMin: Int = 20,
) {
    /** Whether there is anything to base a suggestion on. */
    val active: Boolean get() = enabled && ((place != null && (weather || daylight)) || calendar)

    /** Null when the settings are valid, otherwise what is wrong. */
    fun problem(): String? {
        val a = Notifications.parseTime(from) ?: return "from must be HH:mm (00:00–23:59)"
        val b = Notifications.parseTime(to) ?: return "to must be HH:mm (00:00–23:59)"
        return when {
            Duration.between(a, b).toMinutes() < 60 -> "to must be at least an hour after from"
            heatFromC !in 10..45 -> "heat threshold must be 10 to 45 °C"
            marginMin !in 0..120 -> "margin must be 0 to 120 minutes"
            place != null && (place.lat !in -90.0..90.0 || place.lon !in -180.0..180.0) -> "the place has impossible coordinates"
            else -> null
        }
    }
}

/** The forecast for the hour that starts at [start] (phone's clock). */
data class HourForecast(val start: LocalDateTime, val feelsC: Double, val rainChance: Int, val rainMm: Double, val gustKmh: Double, val code: Int) {
    val storm get() = code >= 95
    val ice get() = code in setOf(56, 57, 66, 67)
    val wet get() = rainMm >= 0.3 || rainChance >= 50
}

data class Busy(val start: LocalDateTime, val end: LocalDateTime)

/** Sunrise and sunset on the phone's clock. */
data class SunTimes(val rise: LocalDateTime, val set: LocalDateTime)

/** The hour suggested for a run, and why. [start] is null when the calendar leaves no room. */
data class BestTime(
    val date: IsoDate,
    val start: LocalDateTime?,
    val end: LocalDateTime? = null,
    val feelsC: Int? = null,
    val wet: Boolean = false,
    val rainChance: Int? = null,
    val storm: Boolean = false,
    val ice: Boolean = false,
    /** True when at least half of the run is after sunset or before sunrise; null when the place is not known. */
    val dark: Boolean? = null,
    /** The day has light, but none of it is free. */
    val noFreeDaylight: Boolean = false,
    /** The hottest hour that could have been chosen, on a hot day. */
    val hottestC: Int? = null,
    val hottestAt: LocalDateTime? = null,
    val sunrise: LocalDateTime? = null,
    val sunset: LocalDateTime? = null,
    /** Lower is better; comparable only within one day. */
    val score: Double = 0.0,
)

/** Picks the hour for a run from the forecast, daylight and free time. */
object BestTimes {
    private const val STEP_MIN = 30L
    /** How much better an hour before the morning reminder must be to be worth telling the evening before. */
    private const val EARLY_MARGIN = 5.0

    /**
     * The best start on [date], not before [notBefore] when given, for a run of [durationSec]. Null when there is
     * nothing to base it on: no forecast, no known daylight and no calendar, or no time left that day.
     */
    fun pick(
        date: IsoDate, durationSec: Double, s: BestTimeSettings,
        forecast: List<HourForecast>, sun: SunTimes?, busy: List<Busy>?, notBefore: LocalDateTime? = null,
    ): BestTime? {
        val day = LocalDate.parse(date)
        val from = Notifications.parseTime(s.from) ?: return null
        val to = Notifications.parseTime(s.to) ?: return null
        val minutes = max(10L, ceil(durationSec / 300).toLong() * 5)
        val hours = forecast.associateBy { it.start }
        val useSun = sun.takeIf { s.daylight }
        if (forecast.none { it.start.toLocalDate() == day } && useSun == null && busy == null) return null

        val starts = generateSequence(day.atTime(from)) { it.plusMinutes(STEP_MIN) }
            .takeWhile { !it.plusMinutes(minutes).isAfter(day.atTime(to)) }
            .filter { notBefore == null || !it.isBefore(notBefore) }.toList()
        if (starts.isEmpty()) return null
        val free = starts.filter { start ->
            busy.orEmpty().none { it.start.isBefore(start.plusMinutes(minutes + s.marginMin)) && it.end.isAfter(start.minusMinutes(s.marginMin.toLong())) }
        }
        if (free.isEmpty()) return BestTime(date, null, sunrise = sun?.rise, sunset = sun?.set)

        val open = starts.flatMap { during(it, minutes, hours) }.distinctBy { it.start }
        val hottest = open.maxByOrNull { it.feelsC }?.takeIf { it.feelsC >= s.heatFromC }
        val best = free.minBy { score(it, minutes, s, hours, useSun, hottest != null) }

        val w = during(best, minutes, hours)
        val light = sun?.let { lightShare(best, minutes, it) }
        return BestTime(
            date = date, start = best, end = best.plusMinutes(minutes),
            feelsC = w.takeIf { it.isNotEmpty() }?.map { it.feelsC }?.average()?.roundToInt(),
            wet = w.any { it.wet }, rainChance = w.maxOfOrNull { it.rainChance }, storm = w.any { it.storm }, ice = w.any { it.ice },
            dark = light?.let { it < 0.5 },
            noFreeDaylight = sun != null && light!! < 0.5 && starts.any { lightShare(it, minutes, sun) == 1.0 } && free.none { lightShare(it, minutes, sun) == 1.0 },
            hottestC = hottest?.feelsC?.roundToInt(), hottestAt = hottest?.start,
            sunrise = sun?.rise, sunset = sun?.set,
            score = score(best, minutes, s, hours, useSun, hottest != null),
        )
    }

    /**
     * Tomorrow's best start when it comes too early for tomorrow's own reminder at [reminderAt] and nothing later is
     * nearly as good, so the runner has to hear about it today. Null otherwise.
     */
    fun earlyStart(
        date: IsoDate, durationSec: Double, s: BestTimeSettings,
        forecast: List<HourForecast>, sun: SunTimes?, busy: List<Busy>?, reminderAt: LocalTime,
    ): BestTime? {
        val ready = LocalDate.parse(date).atTime(reminderAt).plusMinutes(PREPARE_MIN)
        val best = pick(date, durationSec, s, forecast, sun, busy)?.takeIf { it.start?.isBefore(ready) == true } ?: return null
        val later = pick(date, durationSec, s, forecast, sun, busy, notBefore = ready)
        return best.takeIf { later?.start == null || it.score + EARLY_MARGIN < later.score }
    }

    /** Time between the reminder and the earliest start it may suggest. */
    const val PREPARE_MIN = 30L

    private fun during(start: LocalDateTime, minutes: Long, hours: Map<LocalDateTime, HourForecast>): List<HourForecast> {
        val end = start.plusMinutes(minutes)
        return generateSequence(start.withMinute(0)) { it.plusHours(1) }.takeWhile { it.isBefore(end) }.mapNotNull { hours[it] }.toList()
    }

    /** The part of the run, 0 to 1, with the sun up. */
    private fun lightShare(start: LocalDateTime, minutes: Long, sun: SunTimes): Double {
        val a = maxOf(start, sun.rise)
        val b = minOf(start.plusMinutes(minutes), sun.set)
        return (Duration.between(a, b).toMinutes().toDouble() / minutes).coerceIn(0.0, 1.0)
    }

    /** Penalty points of one start: storms rule an hour out unless all are stormy, then rain, heat and darkness weigh in. */
    private fun score(start: LocalDateTime, minutes: Long, s: BestTimeSettings, hours: Map<LocalDateTime, HourForecast>, sun: SunTimes?, hotDay: Boolean): Double {
        val w = during(start, minutes, hours)
        val weather = if (w.isEmpty()) 0.0 else w.map { h ->
            (if (h.storm) 1000.0 else 0.0) +
                (if (h.ice) 60.0 else 0.0) +
                (if (h.rainMm >= 4) 60.0 else 0.0) +
                h.rainChance / 100.0 * (10 + 10 * min(h.rainMm, 4.0)) +
                max(0.0, h.feelsC - s.heatFromC) * 4 +
                max(0.0, -5 - h.feelsC) +
                max(0.0, h.gustKmh - 45) * 0.5 +
                // Between otherwise equal hours, the milder one.
                abs(h.feelsC - 12) * 0.15
        }.average()
        // Dusk after a hot day is welcome, a dark winter evening is not.
        val dark = sun?.let { (1 - lightShare(start, minutes, it)) * (if (hotDay) 5 else 15) } ?: 0.0
        // On a hot day the hours around sunset go before the early morning, unless the morning is clearly better.
        val notEvening = if (hotDay && start.hour < 17) 6.0 else 0.0
        return weather + dark + notEvening
    }

    /** One line for the notification, such as "Best 14:00–15:00: dry, 2°C, light until 15:45." */
    fun text(b: BestTime, lang: Lang): String {
        val pl = lang == Lang.PL
        val start = b.start ?: return if (pl) "Nie widzę wolnego okna na ten bieg." else "There is no free slot for this run."
        val end = b.end ?: start
        val parts = mutableListOf<String>()
        if (b.feelsC != null) {
            parts += when {
                b.storm -> if (pl) "uwaga, możliwa burza" else "careful, a storm is possible"
                b.ice -> if (pl) "uwaga, marznący deszcz" else "careful, freezing rain"
                b.wet -> if (pl) "może padać (${b.rainChance}%)" else "rain possible (${b.rainChance}%)"
                else -> if (pl) "sucho" else "dry"
            }
            val hot = b.hottestC?.takeIf { it - b.feelsC >= 3 }
            parts += when {
                hot != null && pl -> "odczuwalne ${b.feelsC}°C zamiast $hot°C o ${hm(b.hottestAt!!)}"
                hot != null -> "feels like ${b.feelsC}°C instead of $hot°C at ${hm(b.hottestAt!!)}"
                else -> if (pl) "odczuwalne ${b.feelsC}°C" else "feels like ${b.feelsC}°C"
            }
        }
        if (b.dark == true) parts += if (pl) "ciemno, weź czołówkę" else "dark, take a headlamp"
        else if (b.sunset != null && b.dark == false && Duration.between(end, b.sunset).toMinutes() <= 120) parts += if (pl) "jasno do ${hm(b.sunset)}" else "light until ${hm(b.sunset)}"
        val lead = if (!b.noFreeDaylight) "" else if (pl) "Za dnia nie masz wolnego okna. " else "You have no free slot in daylight. "
        val head = (if (pl) "Najlepiej " else "Best ") + "${hm(start)}–${hm(end)}"
        return lead + head + if (parts.isEmpty()) "." else ": " + parts.joinToString(", ") + "."
    }

    private fun hm(t: LocalDateTime) = "%d:%02d".format(t.hour, t.minute)

    /**
     * Sunrise and sunset at [place] on [date], to within a few minutes (the usual NOAA approximation). Null when the
     * sun does not rise or set that day.
     */
    fun sun(place: Place, date: LocalDate, zone: ZoneId): SunTimes? {
        fun rad(d: Double) = Math.toRadians(d)
        // Days since 2000-01-01 12:00 UTC, at solar noon at this longitude.
        val noon = date.toEpochDay() - 10957.0 - place.lon / 360
        val m = (357.5291 + 0.98560028 * noon) % 360
        val c = 1.9148 * Math.sin(rad(m)) + 0.02 * Math.sin(rad(2 * m)) + 0.0003 * Math.sin(rad(3 * m))
        val ecl = (m + c + 180 + 102.9372) % 360
        val transit = noon + 0.0053 * Math.sin(rad(m)) - 0.0069 * Math.sin(rad(2 * ecl))
        val decl = Math.asin(Math.sin(rad(ecl)) * Math.sin(rad(23.4397)))
        val cosH = (Math.sin(rad(-0.833)) - Math.sin(rad(place.lat)) * Math.sin(decl)) / (Math.cos(rad(place.lat)) * Math.cos(decl))
        if (cosH !in -1.0..1.0) return null
        val half = Math.toDegrees(Math.acos(cosH)) / 360
        fun at(d: Double) = java.time.Instant.ofEpochSecond(((d + 10957.5) * 86_400).toLong()).atZone(zone).toLocalDateTime().withSecond(0)
        return SunTimes(at(transit - half), at(transit + half))
    }
}
