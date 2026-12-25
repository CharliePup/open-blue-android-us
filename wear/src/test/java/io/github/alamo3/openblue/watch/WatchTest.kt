package io.github.alamo3.openblue.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.MaterialTheme
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import io.github.alamo3.openblue.shared.CarSnapshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WatchTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.WEAR_OS_SMALL_ROUND, theme = "android:Theme.DeviceDefault", maxPercentDifference = 1.0)

    private val car = CarSnapshot(
        signedIn = true, name = "2026 IONIQ 5", battery = 80, range = "221 mi", charging = false, line = "", locked = true, outside = "46°",
        battery12v = 86, limit = 90, odometer = "7,386 mi", place = "Parked · Home", updatedAt = System.currentTimeMillis() - 720_000, canCharge = true,
        canUnlock = true, lat = 40.0, lon = -75.0, locatedAt = System.currentTimeMillis() - 1_140_000,
    )

    private fun shot(content: @Composable () -> Unit) = paparazzi.snapshot { MaterialTheme(colors = WatchColors) { Box(Modifier.background(Color.Black)) { content() } } }

    @Test fun parked() = shot { CarScreen(car, true, null, {}, {}, {}) }
    @Test fun charging() = shot { CarScreen(car.copy(charging = true, line = "Charging, full in 1 h 5 min"), true, null, {}, {}, {}) }
    @Test fun find() = shot { FindScreen(car, null, null, false, {}, {}, {}) }
    @Test fun unlock() = shot { UnlockScreen(car.name, {}, {}) }

    @Test fun updateReady() = shot { UpdateContent(300, WatchRelease(305, "0.1.305", "ab", 1), null, null) {} }
    @Test fun updateCurrent() = shot { UpdateContent(305, WatchRelease(305, "0.1.305", "ab", 1), null, null) {} }

    @Test fun distances() {
        assertEquals("160 ft", distanceText(50f, true))
        assertEquals("0.3 mi", distanceText(480f, true))
        assertEquals("480 m", distanceText(480f, false))
        assertEquals("2.5 km", distanceText(2500f, false))
    }

    @Test fun paintedRing() = shot { CarScreen(car.copy(paint = 0xFFB33A3AL), true, null, {}, {}, {}) }

    @Test fun ringColors() {
        assertEquals(0xFFB33A3A.toInt(), Car.ring(car.copy(paint = 0xFFB33A3AL)))
        assertEquals(Car.BLUE, Car.ring(car.copy(paint = 0xFF1A1C1EL))) // black paint would vanish on a black face
        assertEquals(Car.BLUE, Car.ring(car))
        assertEquals(0xFF34C77B.toInt(), Car.ring(car.copy(paint = 0xFFB33A3AL, charging = true)))
        assertEquals(0xFFFF5A52.toInt(), Car.ring(car.copy(battery = 12)))
    }
}
