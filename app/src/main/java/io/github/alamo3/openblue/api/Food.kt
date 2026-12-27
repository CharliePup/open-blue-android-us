package io.github.alamo3.openblue.api

import kotlin.math.ceil

/** A place to eat that Google lists near a charger. Kept only while the app is open. */
data class Eatery(val placeId: String, val name: String, val lat: Double, val lon: Double, val fast: Boolean)

/** One worth showing under a charging stop: fast food, or one of the driver's favorites. */
data class Food(
    /** Google's id for the place; empty for one from OpenStreetMap. */
    val placeId: String,
    val name: String,
    val miles: Double,
    val favorite: Boolean,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
) {
    /** A rough walk: the straight line, a bit longer for corners, at 3 mph. */
    val walkMinutes: Int get() = ceil(miles * 1.3 * 20).toInt().coerceAtLeast(1)
}

object FoodMath {
    /** The furthest the driver wants to walk. */
    const val MAX_MILES = 0.25

    private fun plain(name: String) = name.lowercase().replace(Regex("['\u2019]"), "").replace(Regex("[^a-z0-9&]+"), " ").trim()

    /** Whether a place is one the driver named: "Culver's" matches "Culver\u2019s of Richmond". */
    fun matches(place: String, favorite: String): Boolean {
        val name = plain(place)
        val wanted = plain(favorite)
        if (wanted.isEmpty()) return false
        if (" $wanted " in " $name ") return true
        // "Cook Out" written as "Cookout", and the other way round.
        val joined = wanted.replace(" ", "")
        return joined.length >= 5 && name.replace(" ", "").startsWith(joined)
    }

    /** What's within walking distance of [charger], favorites first, then nearest. */
    fun near(charger: Station, places: List<Eatery>, favorites: List<String>): List<Food> = places
        .map { p ->
            Food(p.placeId, p.name, TripMath.milesBetween(charger.lat to charger.lon, p.lat to p.lon), favorites.any { matches(p.name, it) }, p.lat, p.lon) to p.fast
        }
        .filter { (food, fast) -> food.miles <= MAX_MILES && (fast || food.favorite) }
        .map { it.first }
        .sortedWith(compareBy<Food> { !it.favorite }.thenBy { it.miles })

    /** 2 for a favorite, 1 for other fast food, 0 for none. */
    fun score(food: List<Food>): Int = when {
        food.any { it.favorite } -> 2
        food.isNotEmpty() -> 1
        else -> 0
    }
}
