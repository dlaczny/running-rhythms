package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable

/** A best time at one distance, from the Garmin account's personal records. */
@Serializable
data class PersonalRecord(val distance: RaceDistance, val timeSec: Double, val date: IsoDate? = null)

/** Heart rate settings from the Garmin account. [zoneFloors] holds the lower bound of zones 1 to 5. */
@Serializable
data class HeartRate(
    val maxHr: Int? = null,
    val restingHr: Int? = null,
    val thresholdHr: Int? = null,
    val zoneFloors: List<Int> = emptyList(),
)

/**
 * What the Garmin account says about the runner, beyond the runs themselves: Garmin's race time
 * predictions, VO2max, personal records and heart rate zones. Every part is optional, because each
 * comes from its own request and a watch may not record it.
 */
@Serializable
data class Athlete(
    /** Garmin's predicted finish time per distance, in seconds. */
    val predictions: Map<RaceDistance, Double> = emptyMap(),
    val vo2max: Double? = null,
    val records: List<PersonalRecord> = emptyList(),
    /** Longest run ever, in metres. */
    val longestRunM: Double? = null,
    val heartRate: HeartRate? = null,
    /** When it was fetched, as an ISO instant. */
    val fetchedAt: String,
)
