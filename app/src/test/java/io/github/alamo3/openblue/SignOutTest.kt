package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.api.CarLocation
import io.github.alamo3.openblue.api.VehicleInfo
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.DistanceUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SignOutTest {
    private fun signedIn() = SecureStore(DocsPrefs()).apply {
        brand = Brand.HYUNDAI_USA
        username = "Driver@Example.com"
        password = "x"
        pin = "0000"
        refreshToken = "r"
        vehicle = VehicleInfo("demo", "My IONIQ 5", "IONIQ 5", "2026", "KM8DEMO0000000000", "E")
        distanceUnit = DistanceUnit.MI
        homeLocation = CarLocation(1.0, 2.0)
    }

    @Test fun signingOutRemovesTheLogin() {
        val s = signedIn()
        s.signOut()
        assertNull(s.username)
        assertNull(s.password)
        assertNull(s.pin)
        assertNull(s.refreshToken)
        assertNull(s.vehicle)
        assertEquals("demo", s.keptCarId)
    }

    @Test fun sameAccountGetsItsDataBack() {
        val s = signedIn()
        s.signOut()
        s.claimData(Brand.HYUNDAI_USA, " driver@example.com ")
        assertEquals(DistanceUnit.MI, s.distanceUnit)
        assertEquals(1.0, s.homeLocation!!.lat, 0.0)
    }

    @Test fun anotherAccountStartsClean() {
        val s = signedIn()
        val device = s.deviceId
        s.signOut()
        s.username = "other@example.com"
        s.claimData(Brand.HYUNDAI_USA, "other@example.com")
        assertNull(s.homeLocation)
        assertNull(s.keptCarId)
        assertEquals(DistanceUnit.PHONE, s.distanceUnit)
        assertEquals("other@example.com", s.username)
        assertEquals(device, s.deviceId)
    }
}
