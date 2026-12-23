package com.dlaczny.runningrhythms.domain

import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import kotlin.math.round
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A search result: the town and, to tell namesakes apart, its region and country. */
data class PlaceMatch(val place: Place, val region: String?, val country: String?) {
    val label: String get() = listOfNotNull(place.name, region, country).joinToString(", ")
}

/**
 * Addresses and answers of Open-Meteo (https://open-meteo.com), a free weather service with no account or key for
 * non-commercial use; its data is licensed CC BY 4.0. Only the searched name or the rounded coordinates are sent.
 */
object OpenMeteo {
    private val json = Json { ignoreUnknownKeys = true }

    /** Two decimals, about a kilometre. */
    fun rounded(p: Place) = p.copy(lat = round(p.lat * 100) / 100, lon = round(p.lon * 100) / 100)

    fun forecastUrl(p: Place): String = rounded(p).let {
        "https://api.open-meteo.com/v1/forecast?latitude=${it.lat}&longitude=${it.lon}" +
            "&hourly=apparent_temperature,precipitation_probability,precipitation,weather_code,wind_gusts_10m&timeformat=unixtime&timezone=GMT&forecast_days=3"
    }

    fun searchUrl(name: String, lang: Lang): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(name.trim(), "UTF-8")}&count=8&format=json&language=${lang.name.lowercase()}"

    @Serializable private data class Forecast(val hourly: Hourly)

    @Serializable
    private data class Hourly(
        val time: List<Long>,
        val apparent_temperature: List<Double?>,
        val precipitation_probability: List<Double?> = emptyList(),
        val precipitation: List<Double?> = emptyList(),
        val weather_code: List<Double?> = emptyList(),
        val wind_gusts_10m: List<Double?> = emptyList(),
    )

    /**
     * The hours of a forecast answer. Open-Meteo gives temperature for an instant but rain and gusts for the hour
     * before it, so those are taken from the next entry. Throws when the answer is not a forecast.
     */
    fun parseForecast(body: String, zone: ZoneId): List<HourForecast> {
        val h = json.decodeFromString(Forecast.serializer(), body).hourly
        return (0 until h.time.size - 1).mapNotNull { i ->
            val feels = h.apparent_temperature.getOrNull(i) ?: return@mapNotNull null
            HourForecast(
                start = Instant.ofEpochSecond(h.time[i]).atZone(zone).toLocalDateTime(),
                feelsC = maxOf(feels, h.apparent_temperature.getOrNull(i + 1) ?: feels),
                rainChance = h.precipitation_probability.getOrNull(i + 1)?.toInt() ?: 0,
                rainMm = h.precipitation.getOrNull(i + 1) ?: 0.0,
                gustKmh = h.wind_gusts_10m.getOrNull(i + 1) ?: 0.0,
                code = h.weather_code.getOrNull(i + 1)?.toInt() ?: 0,
            )
        }
    }

    @Serializable private data class Search(val results: List<Result> = emptyList())

    @Serializable
    private data class Result(val name: String, val latitude: Double, val longitude: Double, val admin1: String? = null, val country: String? = null)

    fun parseSearch(body: String): List<PlaceMatch> =
        json.decodeFromString(Search.serializer(), body).results.map { PlaceMatch(rounded(Place(it.name, it.latitude, it.longitude)), it.admin1, it.country) }
}
