package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.ChargeCurve
import io.github.alamo3.openblue.api.Conditions
import io.github.alamo3.openblue.api.TripCost
import io.github.alamo3.openblue.api.ChargePrice
import io.github.alamo3.openblue.api.TripLoad
import io.github.alamo3.openblue.api.TripWeather
import kotlinx.serialization.json.Json
import io.github.alamo3.openblue.api.Road
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripEstimateTest {
    @Test fun followsTheMeasuredCurve() {
        assertEquals(257.0, ChargeCurve.carKw(50.0), 0.01)
        assertEquals(119.0, ChargeCurve.carKw(70.0), 0.01)
        assertEquals((249.0 + 253.0) / 2, ChargeCurve.carKw(35.0), 0.01)
        // 10 to 80% on a 350 kW charger: about 19 minutes for the 84 kWh pack.
        val minutes = TripMath.chargeMinutes(10, 80, 84.0, 350.0, "Electrify America")
        assertTrue("took $minutes", minutes in 17..21)
    }

    @Test fun teslaAndSmallChargersLimitTheCar() {
        assertEquals(ChargeCurve.TESLA_KW, ChargeCurve.kw(40.0, 250.0, "Tesla"), 0.01)
        assertEquals(150 * 0.92, ChargeCurve.kw(40.0, 150.0, "eVgo Network"), 0.01)
        // Above the cap the car's own curve rules again.
        assertEquals(ChargeCurve.carKw(80.0), ChargeCurve.kw(80.0, 250.0, "Tesla"), 0.01)
        assertTrue(TripMath.chargeMinutes(10, 80, 84.0, 250.0, "Tesla") > TripMath.chargeMinutes(10, 80, 84.0, 350.0, null))
    }

    @Test fun aSmallerPackTakesLessPower() {
        assertEquals(257.0 * 63 / 84, ChargeCurve.carKw(50.0, 63.0), 0.01)
    }

    @Test fun stopsReportTheirTopSpeed() {
        val stop = TripDemo.plan().stops.single()
        assertTrue(stop.peakKw!! > 200)
    }

    /** A flat 600-mile road with a fast charger every 40 miles. */
    private fun longRoad(): Pair<Road, List<io.github.alamo3.openblue.api.RouteCharger>> {
        val road = Road((0..60).map { 35.0 to -100.0 + it * 0.1754 }, 600.0, 540.0)
        val stations = (1..14).map { TripDemo.station("S$it", "Electrify America", 350.0, 35.0, -100.0 + it * 40 / 600.0 * 60 * 0.1754) }
        return road to TripMath.place(road, stations)
    }

    @Test fun theChosenChargeIsNeverSlowerThanFillingTo80() {
        val (road, chargers) = longRoad()
        val quick = TripMath.plan(road, emptyList(), chargers, 90, TripChoices(), 84.0, 3.2, 70.0)
        val full = TripMath.plan(road, emptyList(), chargers, 90, TripChoices(to80 = true), 84.0, 3.2, 70.0)
        assertNull(quick.problem)
        assertTrue(TripMath.stopMinutes(quick) <= TripMath.stopMinutes(full))
    }

    /** A flat road due east, 200 miles at 65 mph. */
    private val east = Road((0..40).map { 35.0 to -100.0 + it * 0.0882 }, 200.0, 185.0)

    private fun eastPlan(weather: List<Conditions> = emptyList(), choices: TripChoices = TripChoices()) =
        TripMath.plan(east, emptyList(), emptyList(), 100, choices, 84.0, 3.4, 60.0, weather)

    @Test fun windAgainstTheCarCostsAndWindBehindHelps() {
        fun wind(from: Double) = (0..4).map { Conditions(it * 50.0, 60.0, 20.0, from) }
        val calm = eastPlan(wind(0.0).map { it.copy(windMph = 0.0) })
        val head = eastPlan(wind(90.0))  // from the east, into the car's face
        val tail = eastPlan(wind(270.0))
        assertTrue(head.energyKwh > calm.energyKwh * 1.08)
        assertTrue(tail.energyKwh < calm.energyKwh * 0.95)
        assertTrue(head.windPct > 0 && tail.windPct < 0)
        assertEquals("east", TripWeather.compass(90.0))
        assertEquals(90.0, TripWeather.bearing(35.0 to -100.0, 35.0 to -99.0), 1.0)
    }

    @Test fun eachPartOfTheRouteUsesItsOwnForecast() {
        val cold = eastPlan((0..4).map { Conditions(it * 50.0, 20.0) })
        val split = eastPlan((0..4).map { Conditions(it * 50.0, if (it < 2) 20.0 else 65.0) })
        val mild = eastPlan((0..4).map { Conditions(it * 50.0, 65.0) })
        assertTrue(cold.energyKwh > split.energyKwh && split.energyKwh > mild.energyKwh)
        assertTrue(cold.weatherPct > split.weatherPct)
    }

    @Test fun goingFasterTakesMoreEnergyAndLessTime() {
        val limit = eastPlan()
        val fast = eastPlan(choices = TripChoices(speedOver = 10))
        assertTrue(fast.energyKwh > limit.energyKwh * 1.05)
        assertTrue(fast.minutes < limit.minutes)
        assertEquals(75, fast.mph)
    }

    @Test fun aTrailerTakesMuchMore() {
        assertTrue(eastPlan(choices = TripChoices(load = TripLoad.TRAILER)).energyKwh > eastPlan().energyKwh * 1.35)
    }

    @Test fun readsTheHourNearestEachPoint() {
        val reply = Json.parseToJsonElement(
            """[{"hourly":{"time":[1800000000,1800003600],"temperature_2m":[30.0,34.0],"wind_speed_10m":[10.0,12.0],"wind_direction_10m":[180.0,190.0],"precipitation":[0.0,0.4]}},
               {"hourly":{"time":[1800000000,1800003600],"temperature_2m":[40.0,44.0],"wind_speed_10m":[5.0,6.0],"wind_direction_10m":[0.0,10.0],"precipitation":[0.0,0.0]}}]""",
        )
        val found = TripWeather.parse(reply, listOf(0.0 to 1_800_000_000_000L, 100.0 to 1_800_003_000_000L))
        assertEquals(2, found.size)
        assertEquals(30.0, found[0].tempF, 0.0)
        assertEquals(44.0, found[1].tempF, 0.0)
        assertEquals(100.0, found[1].mile, 0.0)
        // A time well past the forecast isn't guessed at.
        assertTrue(TripWeather.parse(reply, listOf(0.0 to 1_900_000_000_000L)).isEmpty())
    }

    @Test fun arrivalComesWithALikelyRange() {
        val plan = TripDemo.plan()
        assertTrue(plan.arriveLow < plan.arrive && plan.arrive < plan.arriveHigh)
        val stop = plan.stops.single()
        assertTrue(stop.arriveLow <= stop.arrive && stop.arrive <= stop.arriveHigh)
        assertTrue(plan.battery.all { it.low <= it.soc && it.soc <= it.high })
    }

    @Test fun costPricesEachStop() {
        val plan = TripDemo.plan()
        val stop = plan.stops.single()
        val kwh = (stop.leave - stop.arrive) / 100.0 * 84
        val cost = TripCost.of(plan, 84.0) { ChargePrice(0.50, 1.0, ChargePrice.Source.NETWORK) }!!
        assertEquals(kwh / 0.95 * 0.5 + 1.0, cost.total, 0.01)
        assertEquals(ChargePrice.Source.NETWORK, cost.stops.single().price.from)
        assertNull(TripCost.of(TripDemo.plan(start = 100), 84.0) { ChargePrice(0.5, 0.0, ChargePrice.Source.AVERAGE) })
    }
}

class StaysTest {
    private val road = Road((0..60).map { 35.0 to -100.0 + it * 0.1754 }, 600.0, 540.0, legs = listOf(300.0, 300.0))
    private val chargers = TripMath.place(road, (1..14).map { TripDemo.station("S$it", "Electrify America", 350.0, 35.0, -100.0 + it * 40 / 600.0 * 60 * 0.1754) })

    @Test fun aNightsChargeStartsTheNextDayFull() {
        val stay = io.github.alamo3.openblue.api.Stay(road.waypointMiles.single(), "Hotel", 90)
        val without = TripMath.plan(road, emptyList(), chargers, 90, TripChoices(), 84.0, 3.2, 70.0)
        val with = TripMath.plan(road, emptyList(), chargers, 90, TripChoices(), 84.0, 3.2, 70.0, stays = listOf(stay))
        assertEquals(300.0, road.waypointMiles.single(), 0.0)
        val night = with.overnights.single()
        assertEquals(90, night.leave)
        assertTrue(night.arrive >= 15)
        assertTrue(with.stops.size < without.stops.size)
        assertTrue(with.battery.any { it.mile == 300.0 && it.soc >= 89.0 })
    }

    @Test fun chargingAtTheEndLetsTheLastLegEndLower() {
        val short = Road((0..20).map { 35.0 to -100.0 + it * 0.0877 }, 100.0, 95.0)
        val low = TripMath.plan(short, emptyList(), emptyList(), 60, TripChoices(reserve = 20, chargeAtEnd = true), 84.0, 3.2, 70.0)
        val strict = TripMath.plan(short, emptyList(), emptyList(), 60, TripChoices(reserve = 20), 84.0, 3.2, 70.0)
        assertTrue(low.problem == null && strict.problem != null)
    }

    @Test fun readsLegsBetweenStopsOnTheWay() {
        val r = io.github.alamo3.openblue.api.TripServices.parseRoad(
            Json.parseToJsonElement("""{"routes":[{"distance":32186.88,"duration":1800,"legs":[{"distance":16093.44},{"distance":16093.44}],"geometry":{"coordinates":[[-105.0,39.7],[-105.1,39.8]]}}]}"""),
        )
        assertEquals(listOf(10.0, 10.0), r.legs.map { Math.round(it * 1000) / 1000.0 })
        assertEquals(10.0, r.waypointMiles.single(), 0.001)
    }
}

class AlternativesTest {
    private val road = Road((0..60).map { 35.0 to -100.0 + it * 0.1754 }, 600.0, 540.0)
    private val chargers = TripMath.place(
        road,
        (1..14).flatMap { listOf(
            TripDemo.station("E$it", "Electrify America", 350.0, 35.0, -100.0 + it * 40 / 600.0 * 60 * 0.1754),
            TripDemo.station("T$it", "Tesla", 250.0, 35.0005, -100.0 + it * 40 / 600.0 * 60 * 0.1754),
        ) },
    )

    @Test fun offersFewerStopsAndCheapest() {
        // Electrify America priced high, Tesla low: the cheapest plan should stop only at the cheap ones.
        val price = { s: io.github.alamo3.openblue.api.Station ->
            ChargePrice(if (s.network == "Tesla") 0.35 else 0.70, 0.0, ChargePrice.Source.NETWORK)
        }
        val base = TripMath.plan(road, emptyList(), chargers, 90, TripChoices(), 84.0, 3.2, 70.0)
        val alts = TripMath.alternatives(base, road, emptyList(), chargers, 90, TripChoices(), 84.0, 3.2, 70.0, emptyList(), emptyList(), price)
        val fewer = alts.firstOrNull { it.label == "Fewer stops" }
        if (fewer != null) assertTrue(fewer.plan.stops.size <= base.stops.size && fewer.plan.stops.all { it.leave <= 95 })
        assertTrue(alts.none { it.label.endsWith("only") })
        val cheap = alts.firstOrNull { it.label == "Cheapest (estimated)" }
        assertTrue(base.stops.any { it.charger.station.network == "Electrify America" })
        assertTrue(cheap != null)
        assertTrue(cheap!!.plan.stops.all { it.charger.station.network == "Tesla" })
        assertTrue(cheap.saves!! >= TripMath.CHEAP_SAVES)
        assertTrue(cheap.choices.only.isNotEmpty())
    }
}
