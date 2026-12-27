package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.Charger
import io.github.alamo3.openblue.api.Connector
import io.github.alamo3.openblue.api.Food
import io.github.alamo3.openblue.api.Road
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.Station
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath

/** A made-up mountain drive (Denver to Glenwood Springs), for tests and screenshots. */
object TripDemo {
    val road = Road(
        points = listOf(39.74 to -104.99, 39.70 to -105.40, 39.68 to -105.90, 39.63 to -106.07, 39.53 to -106.20, 39.64 to -106.37, 39.65 to -106.95, 39.55 to -107.32),
        miles = 157.0,
        minutes = 175.0,
    )
    val heights = listOf(0 to 5280, 14 to 6000, 30 to 7700, 46 to 9200, 58 to 11100, 68 to 8800, 80 to 9100, 92 to 10600, 100 to 9000, 120 to 7500, 140 to 6300, 157 to 5760)
        .map { it.first.toDouble() to it.second.toDouble() }

    fun station(id: String, network: String?, kw: Double?, lat: Double, lon: Double) = Station(
        id = id, name = "Fast charger $id", address = "100 Example Street", network = network, lat = lat, lon = lon,
        distanceKm = null, maxKw = kw, speed = null, available = null, total = null, outOfService = 0, price = null, phone = null,
        chargers = listOf(Charger(null, "4 × CCS", listOf(Connector(listOf("CCS"), kw, null, null)), null)),
        dc = true,
    )

    val stations = listOf(station("Silverthorne", "Electrify America", 350.0, 39.63, -106.07))

    /** The same plan with made-up food by its stop. */
    fun withFood(): RoutePlan = plan().copy(
        food = mapOf("Silverthorne" to listOf(Food("a", "Culver's", 0.11, true), Food("b", "Example Burger", 0.2, false))),
        swapped = mapOf("Silverthorne" to "Fast charger Example"),
        foodAdds = 8,
    )

    fun plan(start: Int = 72, choices: TripChoices = TripChoices(), list: List<Station> = stations): RoutePlan =
        TripMath.plan(road, heights, TripMath.place(road, list), start, choices, 84.0, 3.2, 28.0)
}
