package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.Serializable

// Running shoes. The app only stores and shows them: which shoe suits which run is decided by the
// AI (it knows the shoes), which writes its recommendations here through the host server.

/** One pair of shoes. [startKm] is the mileage it already had when it was added. */
@Serializable
data class Shoe(
    val id: String,
    val name: String,
    val brand: String? = null,
    /** Free notes: model, cushioning, plate, what it is good for. Written by the AI or the runner. */
    val notes: String? = null,
    val startKm: Double = 0.0,
    /** Replace the shoe at about this mileage; informational only. */
    val retireAtKm: Double? = null,
    val retired: Boolean = false,
)

/** The AI's advice: [shoeId] is the one for these kinds of run, and why. An empty [types] means every run. */
@Serializable
data class ShoeRecommendation(
    val shoeId: String,
    val types: List<WorkoutType> = emptyList(),
    val reason: String,
)

/** All shoe data, kept as one JSON value. [runShoes] maps an activity id to the shoe it was run in. */
@Serializable
data class ShoeData(
    val shoes: List<Shoe> = emptyList(),
    val recommendations: List<ShoeRecommendation> = emptyList(),
    val runShoes: Map<String, String> = emptyMap(),
) {
    /** The shoe's mileage: what it had when added plus the runs assigned to it. */
    fun km(shoe: Shoe, activities: List<Activity>): Double {
        val ids = runShoes.filterValues { it == shoe.id }.keys
        return shoe.startKm + activities.filter { it.id.toString() in ids }.sumOf { it.distanceM } / 1000.0
    }

    /**
     * The AI's advice for one kind of run, as stored: the shoes recommended for exactly this kind, or else
     * those recommended for every run. Retired shoes are left out.
     */
    fun recommendedFor(type: WorkoutType): List<Pair<Shoe, ShoeRecommendation>> {
        val usable = recommendations.mapNotNull { r -> shoes.firstOrNull { it.id == r.shoeId && !it.retired }?.let { it to r } }
        return usable.filter { type in it.second.types }.ifEmpty { usable.filter { it.second.types.isEmpty() } }
    }

    /** Removes a shoe together with its recommendations and run assignments. */
    fun without(shoeId: String) = copy(
        shoes = shoes.filter { it.id != shoeId },
        recommendations = recommendations.filter { it.shoeId != shoeId },
        runShoes = runShoes.filterValues { it != shoeId },
    )
}
