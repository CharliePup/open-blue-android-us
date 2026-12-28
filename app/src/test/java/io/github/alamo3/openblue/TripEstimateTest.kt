package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.ChargeCurve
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
}
