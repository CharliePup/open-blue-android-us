package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.GoogleTrip
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import io.github.alamo3.openblue.api.TripServices
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripPlannerTest {
    @Test fun stopsWhenTheBatteryWouldRunShort() {
        val plan = TripDemo.plan()
        assertEquals(1, plan.stops.size)
        assertNull(plan.problem)
        assertTrue(plan.arrive >= 20)
        val stop = plan.stops.single()
        assertTrue(stop.arrive >= 10 && stop.leave > stop.arrive && stop.minutes > 0)
    }

    @Test fun noStopWithPlentyOfCharge() {
        assertTrue(TripDemo.plan(start = 100).stops.isEmpty())
    }

    @Test fun fillsToEightyWhenAsked() {
        assertEquals(80, TripDemo.plan(choices = TripChoices(to80 = true)).stops.single().leave)
    }

    @Test fun skippedNetworksAndSlowChargersAreNotUsed() {
        val skipped = TripDemo.plan(choices = TripChoices(skip = setOf("electrifyamerica")))
        assertTrue(skipped.stops.isEmpty())
        assertNotNull(skipped.problem)
        val slow = listOf(TripDemo.station("Slow", "Blink Network", 60.0, 39.63, -106.07))
        assertTrue(TripDemo.plan(choices = TripChoices(minKw = 150), list = slow).stops.isEmpty())
        assertEquals(1, TripDemo.plan(list = slow).stops.size)
    }

    @Test fun networksAreMatchedHoweverTheyAreWritten() {
        assertEquals(TripMath.networkKey("Shell Recharge"), TripMath.networkKey("SHELL_RECHARGE"))
        assertEquals("evgo", TripMath.networkKey("eVgo Network"))
        assertEquals(TripMath.INDEPENDENT, TripMath.networkKey(null))
    }

    @Test fun climbingColdAndSpeedCostEnergy() {
        val plan = TripDemo.plan(start = 100)
        assertTrue(plan.weatherPct > 0 && plan.highwayPct > 0 && plan.climbPct > 0)
        assertTrue(plan.energyKwh > 157 / 3.2)
    }

    @Test fun readsARouteAndBuildsTheMapsLink() {
        val road = TripServices.parseRoad(
            Json.parseToJsonElement("""{"routes":[{"distance":16093.44,"duration":1200,"geometry":{"coordinates":[[-105.0,39.7],[-105.1,39.8]]}}]}"""),
        )
        assertEquals(10.0, road.miles, 0.001)
        assertEquals(39.7 to -105.0, road.points.first())
        val url = TripMath.mapsUrl(null, 39.55 to -107.32, TripDemo.plan().stops)
        assertTrue("origin" !in url && "destination=39.55,-107.32" in url && "waypoints=39.63,-106.07" in url)
    }

    @Test fun readsAddressSuggestions() {
        val found = TripServices.parseSuggestions(
            Json.parseToJsonElement(
                """{"features":[{"geometry":{"type":"Point","coordinates":[-105.0,39.7]},"properties":{"housenumber":"100","street":"Example Street","city":"Denver","state":"Colorado","countrycode":"US"}},{"properties":{"name":"No position"}}]}""",
            ),
        )
        assertEquals(1, found.size)
        assertEquals("100 Example Street", found[0].name)
        assertEquals("Denver, Colorado", found[0].detail)
        assertEquals(39.7, found[0].lat, 0.0)
    }

    @Test fun polylinesRoundTrip() {
        // Google's own documented example.
        val points = listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", GoogleTrip.encode(points))
        assertEquals(points, GoogleTrip.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@"))
    }

    @Test fun readsGoogleChargers() {
        val found = GoogleTrip.parseChargers(
            Json.parseToJsonElement(
                """{"places":[{"id":"a","displayName":{"text":"Electrify America Charging Station"},"location":{"latitude":39.6,"longitude":-106.0},
                "evChargeOptions":{"connectorAggregation":[{"type":"EV_CONNECTOR_TYPE_CCS_COMBO_1","maxChargeRateKw":350,"count":4,"availableCount":3}]}},
                {"id":"b","displayName":{"text":"Plug only for J1772"},"location":{"latitude":39.6,"longitude":-106.0},
                "evChargeOptions":{"connectorAggregation":[{"type":"EV_CONNECTOR_TYPE_J1772","maxChargeRateKw":7,"count":2}]}}]}""",
            ) as JsonObject,
        )
        assertEquals(1, found.size)
        assertEquals("Electrify America", found[0].network)
        assertEquals(3, found[0].available)
        assertEquals(350.0, found[0].maxKw!!, 0.0)
        assertNull(GoogleTrip.networkIn("Florence Town Hall Charger"))
        assertEquals("FLO", GoogleTrip.networkIn("FLO Charging Station"))
    }

    @Test fun readsGoogleSuggestions() {
        val found = GoogleTrip.parsePredictions(
            Json.parseToJsonElement(
                """{"suggestions":[{"placePrediction":{"placeId":"abc","structuredFormat":{"mainText":{"text":"100 Example Street"},"secondaryText":{"text":"Denver, CO, USA"}}}},{"queryPrediction":{}}]}""",
            ) as JsonObject,
        )
        assertEquals(listOf(GoogleTrip.Prediction("abc", "100 Example Street", "Denver, CO, USA")), found)
    }

    @Test fun keepsLevel2ForTheChargerList() {
        val reply = Json.parseToJsonElement(
            """{"places":[{"id":"a","displayName":{"text":"Example Garage"},"location":{"latitude":39.0,"longitude":-105.0},"evChargeOptions":{"connectorAggregation":[{"type":"EV_CONNECTOR_TYPE_J1772","maxChargeRateKw":7,"count":2}]}}]}""",
        ) as JsonObject
        assertEquals(0, GoogleTrip.parseChargers(reply).size)
        val station = GoogleTrip.parseChargers(reply, fastOnly = false).single()
        assertEquals(false, station.isDc)
    }

    @Test fun aBackupNetworkIsUsedOnlyWhenNeededOrWorthIt() {
        val choices = TripChoices(backup = setOf("tesla"))
        val tesla = TripDemo.station("T", "Tesla", 250.0, 39.63, -106.07)
        // Nothing else to stop at.
        val needed = TripDemo.plan(choices = choices, list = listOf(tesla))
        assertEquals("T", needed.stops.single().charger.station.id)
        assertNotNull(needed.backupNote)
        // An equally placed charger on a preferred network wins.
        val other = TripDemo.station("E", "Electrify America", 350.0, 39.63, -106.07)
        val spared = TripDemo.plan(choices = choices, list = listOf(other, tesla))
        assertEquals("E", spared.stops.single().charger.station.id)
        assertEquals(null, spared.backupNote)
        // A much slower preferred charger is worth leaving out.
        val slow = TripDemo.station("S", "Blink Network", 20.0, 39.63, -106.07)
        assertEquals("T", TripDemo.plan(start = 55, choices = choices.copy(to80 = true), list = listOf(slow, tesla)).stops.single().charger.station.id)
    }
}
