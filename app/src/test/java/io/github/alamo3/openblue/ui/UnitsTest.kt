package io.github.alamo3.openblue.ui

import io.github.alamo3.openblue.api.CarLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitsTest {
    private val us = Units.of(TempUnit.F, DistanceUnit.MI)
    private val metric = Units.of(TempUnit.C, DistanceUnit.KM)

    @Test fun temperatures() {
        assertEquals("45°", us.temp(7.0))
        assertEquals("7°", metric.temp(7.0))
        assertEquals("74", us.setPoint(23.0)) // the car's own label, not 73.4
        assertEquals("22.5", metric.setPoint(22.5))
    }

    @Test fun distances() {
        assertEquals("221 mi", us.distanceText(221.0, "mi"))
        assertEquals("356 km", metric.distanceText(221.0, "mi"))
        assertEquals("62 mi", us.distanceText(100.0, "km"))
    }

    @Test fun onlyTheNKeepsItsEngineSounds() {
        assertTrue(CarBody.isPlainIoniq5("IONIQ 5", "2026 IONIQ 5", null))
        assertFalse(CarBody.isPlainIoniq5("IONIQ 5 N", null))
        assertFalse(CarBody.isPlainIoniq5("KONA ELECTRIC", "My car"))
    }

    @Test fun ev6GetsItsOwnModelAndColours() {
        assertEquals(CarBody.EV6, CarBody.forModel("EV6"))
        assertEquals(CarBody.EV6, CarBody.forModel("Kia EV6 GT"))
        assertEquals(CarBody.IONIQ5, CarBody.forModel("IONIQ 5"))
        assertEquals(CarPaint.YACHT_BLUE, CarPaint.effective(null, CarBody.EV6))
        assertEquals(CarPaint.WHITE, CarPaint.effective(CarPaint.YACHT_BLUE, CarBody.IONIQ5))
        assertEquals(CarPaint.RED, CarPaint.effective(CarPaint.RED, CarBody.EV6))
    }

    @Test fun homeDistance() {
        assertEquals(111.2, CarLocation(40.0, -75.0).metresTo(CarLocation(40.001, -75.0)), 0.5)
    }
}
