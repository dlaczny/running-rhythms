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
    /**
     * Local time ("YYYY-MM-DD HH:MM:SS") at which [startKm] was right. Only later runs with no shoe recorded are
     * expected on top of the mileage; earlier ones may already be in it. Set by the repository.
     */
    val countFrom: String? = null,
)

/**
 * When a shoe reaches its replacement mileage. The planned kilometres are shared out by the AI's recommendations;
 * the app adds no opinion of its own on which shoe suits which run.
 */
data class ShoeForecast(
    /** Mileage now, with [unrecordedKm] included. */
    val km: Double,
    /** Kilometres of recent runs with no shoe recorded that the recommendations put in this one. */
    val unrecordedKm: Double,
    /** Kilometres left to the limit; below zero once it is passed. */
    val kmLeft: Double,
    /** The planned workout on which the limit is reached; null when it already is, or not within the plan. */
    val replaceDate: IsoDate?,
    /** Kilometres this shoe still gets in the whole plan. Zero: no recommendation covers a planned run. */
    val plannedKm: Double,
    /** The plan's last day, or null without a plan ahead. */
    val planEnd: IsoDate?,
) {
    val worn: Boolean get() = kmLeft <= 0
}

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

    /** The part of a run of this [type] that falls to [shoe]: all, none, or a share when several shoes are advised. */
    private fun share(shoe: Shoe, type: WorkoutType): Double {
        val advised = recommendedFor(type).map { it.first.id }.distinct()
        return if (shoe.id in advised) 1.0 / advised.size else 0.0
    }

    /** When [shoe] will be due for replacement, or null when it is retired or has no replacement mileage. */
    fun forecast(shoe: Shoe, activities: List<Activity>, plan: Plan?, today: IsoDate): ShoeForecast? {
        val limit = shoe.retireAtKm?.takeIf { it > 0 && !shoe.retired } ?: return null
        val workouts = plan?.workouts.orEmpty()
        val typeOf = workouts.flatMap { w -> w.activityIds.map { it to w.type } }.toMap()
        // A run outside the plan has no kind of its own, so only advice for every run covers it.
        val unrecorded = if (shoe.countFrom == null) 0.0 else activities
            .filter { it.startLocal > shoe.countFrom && it.id.toString() !in runShoes }
            .sumOf { it.distanceM / 1000.0 * share(shoe, typeOf[it.id] ?: WorkoutType.CUSTOM) }
        val km = km(shoe, activities) + unrecorded
        val ahead = workouts.filter { it.date >= today && it.skipped == null && it.completedActivityId == null }.sortedBy { it.date }
        var total = km
        var date: IsoDate? = null
        for (w in ahead) {
            total += w.plannedKm * share(shoe, w.type)
            if (date == null && km < limit && total >= limit) date = w.date
        }
        return ShoeForecast(km, unrecorded, limit - km, date, total - km, ahead.lastOrNull()?.date)
    }

    /** Notes [now] as the time of the starting mileage for shoes that are new or got another one since [before]. */
    fun stamped(before: ShoeData, now: String): ShoeData = copy(shoes = shoes.map { s ->
        val old = before.shoes.firstOrNull { it.id == s.id }
        if (s.countFrom == null || (old != null && old.startKm != s.startKm && old.countFrom == s.countFrom)) s.copy(countFrom = now) else s
    })

    /** Removes a shoe together with its recommendations and run assignments. */
    fun without(shoeId: String) = copy(
        shoes = shoes.filter { it.id != shoeId },
        recommendations = recommendations.filter { it.shoeId != shoeId },
        runShoes = runShoes.filterValues { it != shoeId },
    )
}
