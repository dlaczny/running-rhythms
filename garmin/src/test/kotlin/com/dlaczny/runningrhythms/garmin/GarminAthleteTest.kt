package com.dlaczny.runningrhythms.garmin

import com.dlaczny.runningrhythms.domain.RaceDistance
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import kotlinx.serialization.json.Json

class GarminAthleteTest {
    private fun j(s: String) = Json.parseToJsonElement(s)

    @Test fun predictions() {
        val p = GarminAthlete.parsePredictions(j("""{"calendarDate":"2026-12-20","time5K":1290,"time10K":2700.5,"timeHalfMarathon":6000,"timeMarathon":0}"""))
        assertEquals(mapOf(RaceDistance.FIVE_K to 1290.0, RaceDistance.TEN_K to 2700.5, RaceDistance.HALF to 6000.0), p)
    }

    @Test fun vo2maxFromGenericOrList() {
        assertEquals(52.4, GarminAthlete.parseVo2max(j("""{"generic":{"vo2MaxPreciseValue":52.4,"vo2MaxValue":52}}""")))
        assertEquals(50.0, GarminAthlete.parseVo2max(j("""[{"generic":{"vo2MaxValue":50}}]""")))
        assertNull(GarminAthlete.parseVo2max(j("""{"generic":null}""")))
    }

    @Test fun recordsKeepRunningDistancesAndLongestRun() {
        val (prs, longest) = GarminAthlete.parseRecords(j("""[
            {"typeId":1,"value":220.0},
            {"typeId":3,"value":1305.2,"prStartTimeGmtFormatted":"2026-05-04T07:12:00.0"},
            {"typeId":5,"value":6120.0},
            {"typeId":7,"value":30123.4},
            {"typeId":12,"value":99.0}
        ]"""))
        assertEquals(listOf(RaceDistance.FIVE_K, RaceDistance.HALF), prs.map { it.distance })
        assertEquals("2026-05-04", prs[0].date)
        assertEquals(30123.4, longest)
    }

    @Test fun heartRatePrefersRunningZones() {
        val hr = GarminAthlete.parseHeartRate(j("""[
            {"sport":"DEFAULT","zone1Floor":100,"zone2Floor":120,"zone3Floor":140,"zone4Floor":160,"zone5Floor":175,"maxHeartRateUsed":190,"restingHeartRateUsed":50},
            {"sport":"RUNNING","zone1Floor":110,"zone2Floor":132,"zone3Floor":151,"zone4Floor":164,"zone5Floor":176,"maxHeartRateUsed":188,"restingHeartRateUsed":52,"lactateThresholdHeartRateUsed":168}
        ]"""))!!
        assertEquals(listOf(110, 132, 151, 164, 176), hr.zoneFloors)
        assertEquals(188, hr.maxHr)
        assertEquals(168, hr.thresholdHr)
    }
}
