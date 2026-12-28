package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.LiveTrack
import io.github.alamo3.openblue.api.LiveTrip
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTripTest {
    private val plan = TripDemo.plan()
    private val stop = plan.stops.single()

    @Test fun findsWhereAlongTheRouteThePhoneIs() {
        val track = LiveTrack(TripDemo.road)
        val (mile, off) = track.locate(39.63, -106.07)
        assertTrue(off < 0.5)
        assertEquals(stop.charger.mile, mile, 3.0)
    }

    @Test fun knowsWhatThePlanExpects() {
        assertEquals(72.0, LiveTrip.plannedAt(plan, 0.0), 0.5)
        // Just before the stop it's the arrival charge, not the leaving one.
        assertEquals(stop.arrive.toDouble(), LiveTrip.plannedAt(plan, stop.charger.mile), 1.0)
        assertEquals(0, LiveTrip.nextStop(plan, 10.0))
        assertNull(LiveTrip.nextStop(plan, stop.charger.mile + 1))
    }

    @Test fun carriesTheCarsReportForward() {
        val at = 20.0
        val planned = LiveTrip.plannedAt(plan, at)
        // The car said 6% more than planned ten miles back.
        val now = LiveTrip.estimate(plan, at, Math.round(LiveTrip.plannedAt(plan, 10.0) + 6).toInt(), 10.0)
        assertEquals(planned + 6, now, 1.0)
        assertTrue(LiveTrip.offPlan(plan, at, now))
        assertFalse(LiveTrip.offPlan(plan, at, planned + 2))
        // A report from before a stop says nothing about after it.
        assertEquals(LiveTrip.plannedAt(plan, stop.charger.mile + 10), LiveTrip.estimate(plan, stop.charger.mile + 10, 30, 10.0), 0.01)
    }

    @Test fun plansAgainFromPartWay() {
        val mile = 30.0
        val rest = LiveTrip.remainder(TripDemo.road, mile)
        assertEquals(TripDemo.road.miles - mile, rest.miles, 0.01)
        val chargers = LiveTrip.shift(TripMath.place(TripDemo.road, TripDemo.stations), mile)
        val again = TripMath.plan(rest, LiveTrip.shiftHeights(TripDemo.heights, mile), chargers, 40, TripChoices(), 84.0, 3.2, 28.0)
        assertEquals(stop.charger.station.id, again.stops.single().charger.station.id)
        assertEquals(stop.charger.mile - mile, again.stops.single().charger.mile, 0.5)
    }
}
