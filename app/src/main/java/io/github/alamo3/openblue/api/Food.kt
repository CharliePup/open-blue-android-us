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

    /** Chains offered as soon as a couple of letters are typed, with no search. */
    private val CHAINS = listOf(
        "A&W", "Arby's", "Bojangles", "Burger King", "Captain D's", "Carl's Jr.", "Checkers", "Chick-fil-A", "Chipotle",
        "Church's Chicken", "Cook Out", "Culver's", "Dairy Queen", "Del Taco", "Domino's", "Dunkin'", "El Pollo Loco",
        "Firehouse Subs", "Five Guys", "Freddy's", "Hardee's", "In-N-Out Burger", "Jack in the Box", "Jersey Mike's",
        "Jimmy John's", "KFC", "Krystal", "Little Caesars", "Long John Silver's", "McDonald's", "Moe's", "Panda Express",
        "Panera Bread", "Pizza Hut", "Popeyes", "Qdoba", "Raising Cane's", "Shake Shack", "Sheetz", "Sonic Drive-In",
        "Starbucks", "Steak 'n Shake", "Subway", "Taco Bell", "Tim Hortons", "Wawa", "Wendy's", "Whataburger",
        "White Castle", "Wingstop", "Zaxby's",
    )

    /** Chains whose name starts, in whole or in one of its words, like [typed]; a slip of one letter is forgiven. */
    fun chains(typed: String): List<String> {
        val q = plain(typed).replace(" ", "")
        if (q.length < 2) return emptyList()
        fun starts(name: String): Boolean {
            val words = plain(name).split(" ")
            return words.indices.any { words.drop(it).joinToString("").startsWith(q) }
        }
        val exact = CHAINS.filter(::starts)
        if (exact.isNotEmpty() || q.length < 4) return exact.take(5)
        return CHAINS.filter { name ->
            val joined = plain(name).replace(" ", "")
            (q.length - 1..q.length + 1).any { slips(q, joined.take(it)) <= 1 }
        }.take(5)
    }

    /** Letters to add, drop or change to turn [a] into [b]. */
    private fun slips(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    /** 2 for a favorite, 1 for other fast food, 0 for none. */
    fun score(food: List<Food>): Int = when {
        food.any { it.favorite } -> 2
        food.isNotEmpty() -> 1
        else -> 0
    }
}
