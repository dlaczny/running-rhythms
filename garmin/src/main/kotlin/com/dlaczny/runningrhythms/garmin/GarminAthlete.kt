package com.dlaczny.runningrhythms.garmin

import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.HeartRate
import com.dlaczny.runningrhythms.domain.PersonalRecord
import com.dlaczny.runningrhythms.domain.RaceDistance
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Reads what the Garmin account knows about the runner besides the runs: race predictions, VO2max,
 * personal records and heart rate zones. Paths follow the Garmin Connect web app, as documented by
 * the python-garminconnect project. Each part is fetched on its own; a part Garmin refuses or does
 * not have is left empty, but an expired sign-in or a rate limit stops the whole read.
 */
class GarminAthlete(private val client: GarminClient, private val now: () -> Instant = Instant::now) {

    fun fetch(): Athlete {
        val name = part { (client.apiJson("GET", "/userprofile-service/socialProfile") as? JsonObject)?.str("displayName") }
        val predictions = name?.let { n -> part { parsePredictions(client.apiJson("GET", "/metrics-service/metrics/racepredictions/latest/$n")) } } ?: emptyMap()
        val vo2 = part { parseVo2max(client.apiJson("GET", "/metrics-service/metrics/maxmet/latest/${LocalDate.now()}")) }
        val prs = name?.let { n -> part { parseRecords(client.apiJson("GET", "/personalrecord-service/personalrecord/prs/$n")) } }
        val hr = part { parseHeartRate(client.apiJson("GET", "/biometric-service/heartRateZones")) }
        return Athlete(
            predictions = predictions,
            vo2max = vo2,
            records = prs?.first ?: emptyList(),
            longestRunM = prs?.second,
            heartRate = hr,
            fetchedAt = now().toString(),
        )
    }

    private fun <T> part(block: () -> T?): T? = try {
        block()
    } catch (e: GarminSignInRequired) {
        throw e
    } catch (e: GarminRateLimited) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
        private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: num(k)?.toInt()

        /** The first object of a response that is either an object or a list of objects. */
        private fun first(e: JsonElement): JsonObject? = e as? JsonObject ?: (e as? JsonArray)?.lastOrNull() as? JsonObject

        fun parsePredictions(e: JsonElement): Map<RaceDistance, Double> {
            val o = first(e) ?: return emptyMap()
            return listOf(
                RaceDistance.FIVE_K to "time5K", RaceDistance.TEN_K to "time10K",
                RaceDistance.HALF to "timeHalfMarathon", RaceDistance.MARATHON to "timeMarathon",
            ).mapNotNull { (d, k) -> o.num(k)?.takeIf { it > 0 }?.let { d to it } }.toMap()
        }

        fun parseVo2max(e: JsonElement): Double? {
            val o = first(e) ?: return null
            val g = o["generic"] as? JsonObject ?: o
            return (g.num("vo2MaxPreciseValue") ?: g.num("vo2MaxValue"))?.takeIf { it > 0 }
        }

        /** Running records 5 km to marathon (type ids 3 to 6) and the longest run (type 7, in metres). */
        fun parseRecords(e: JsonElement): Pair<List<PersonalRecord>, Double?> {
            val list = (e as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return emptyList<PersonalRecord>() to null
            val ids = mapOf(3 to RaceDistance.FIVE_K, 4 to RaceDistance.TEN_K, 5 to RaceDistance.HALF, 6 to RaceDistance.MARATHON)
            val records = list.mapNotNull { r ->
                val d = ids[r.int("typeId")] ?: return@mapNotNull null
                val t = r.num("value")?.takeIf { it > 0 } ?: return@mapNotNull null
                val date = (r.str("prStartTimeGmtFormatted") ?: r.str("actStartDateTimeInGMTFormatted"))?.take(10)
                PersonalRecord(d, t, date)
            }.sortedBy { it.distance.ordinal }
            val longest = list.firstOrNull { it.int("typeId") == 7 }?.num("value")?.takeIf { it > 0 }
            return records to longest
        }

        /** The running zones, or the default ones when running has none of its own. */
        fun parseHeartRate(e: JsonElement): HeartRate? {
            val list = (e as? JsonArray)?.mapNotNull { it as? JsonObject } ?: listOfNotNull(e as? JsonObject)
            val z = list.firstOrNull { it.str("sport") == "RUNNING" && it.int("zone1Floor") != null }
                ?: list.firstOrNull { it.str("sport") == "DEFAULT" } ?: list.firstOrNull() ?: return null
            val floors = (1..5).mapNotNull { z.int("zone${it}Floor") }
            val hr = HeartRate(
                maxHr = z.int("maxHeartRateUsed")?.takeIf { it > 0 },
                restingHr = z.int("restingHeartRateUsed")?.takeIf { it > 0 },
                thresholdHr = z.int("lactateThresholdHeartRateUsed")?.takeIf { it > 0 },
                zoneFloors = if (floors.size == 5) floors else emptyList(),
            )
            return hr.takeIf { it.maxHr != null || it.zoneFloors.isNotEmpty() }
        }
    }
}
