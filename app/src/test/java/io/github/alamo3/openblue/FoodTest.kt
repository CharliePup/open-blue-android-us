package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.Eatery
import io.github.alamo3.openblue.api.Food
import io.github.alamo3.openblue.api.FoodMath
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.Station
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodTest {
    private val silverthorne = TripDemo.stations.first()
    private val frisco = TripDemo.station("Frisco", "Electrify America", 350.0, 39.605, -106.115)

    @Test fun favoriteNames() {
        assertTrue(FoodMath.matches("Culver\u2019s of Example", "culvers"))
        assertTrue(FoodMath.matches("Cookout", "Cook Out"))
        assertTrue(FoodMath.matches("A&W Restaurant", "A&W"))
        assertFalse(FoodMath.matches("Law Cafe", "A&W"))
        assertFalse(FoodMath.matches("Burger King", "Culver's"))
    }

    @Test fun onlyWalkableFastFoodAndFavorites() {
        fun at(name: String, miles: Double, fast: Boolean) = Eatery(name, name, silverthorne.lat + miles / 69.0, silverthorne.lon, fast)
        val near = FoodMath.near(
            silverthorne,
            listOf(at("Near Burger", 0.1, true), at("Steak House", 0.05, false), at("Culver's", 0.2, false), at("Far Burger", 0.3, true)),
            listOf("Culver's"),
        )
        assertEquals(listOf("Culver's", "Near Burger"), near.map { it.name })
    }

    @Test fun chainsAsYouType() {
        assertEquals(listOf("Culver's"), FoodMath.chains("Culva"))
        assertEquals(listOf("Chick-fil-A"), FoodMath.chains("chick fil"))
        assertTrue("McDonald's" in FoodMath.chains("mcd"))
        assertTrue("Taco Bell" in FoodMath.chains("bell"))
        assertTrue(FoodMath.chains("c").isEmpty())
    }

    @Test fun openStreetMapPlaces() {
        val reply = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"elements":[{"type":"node","lat":39.1,"lon":-105.1,"tags":{"amenity":"fast_food","name":"Example Burger"}},
                {"type":"way","center":{"lat":39.2,"lon":-105.2},"tags":{"amenity":"restaurant","brand":"Culver's"}},
                {"type":"node","lat":39.3,"lon":-105.3,"tags":{"amenity":"fast_food"}}]}""",
        )
        val found = io.github.alamo3.openblue.api.TripServices.parseEateries(reply)
        assertEquals(listOf("Example Burger", "Culver's"), found.map { it.name })
        assertEquals(listOf(true, false), found.map { it.fast })
    }

    private fun prefer(extra: Int, food: Map<String, List<Food>>): Pair<RoutePlan, RoutePlan> {
        val choices = TripChoices(foodFirst = true, foodExtra = extra)
        val list = listOf(silverthorne, frisco)
        val base = TripDemo.plan(choices = choices, list = list)
        val eats: suspend (Station) -> List<Food> = { food[it.id].orEmpty() }
        return base to runBlocking {
            TripMath.preferFood(base, TripMath.place(TripDemo.road, list), TripDemo.heights, 72, choices, 84.0, 3.2, 28.0, true, eats = eats)
        }
    }

    @Test fun stopMovesToTheFavoriteWhenItCostsLittle() {
        val other = listOf(silverthorne, frisco)
        val first = TripDemo.plan(list = other).stops.first().charger.station.id
        val second = other.first { it.id != first }.id
        val favorite = listOf(Food("x", "Culver's", 0.1, true))

        val (base, moved) = prefer(30, mapOf(second to favorite))
        assertEquals(first, base.stops.first().charger.station.id)
        assertEquals(second, moved.stops.first().charger.station.id)
        assertEquals(1, moved.swapped.size)
        assertTrue(moved.foodAdds <= 30)

        // Food already at the planned stop: nothing to change.
        val (_, kept) = prefer(30, mapOf(first to favorite, second to favorite))
        assertEquals(first, kept.stops.first().charger.station.id)
        assertTrue(kept.swapped.isEmpty())
    }
}
