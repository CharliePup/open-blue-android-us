package io.github.alamo3.openblue

import io.github.alamo3.openblue.widget.Daylight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DaylightTest {
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()

    // New York City on December 23: sunrise about 12:18 UTC, sunset about 21:33 UTC.
    @Test fun winterDayInNewYork() {
        assertEquals(false, Daylight.isDay(40.71, -74.0, at("2026-12-23T12:05:00Z")))
        assertEquals(true, Daylight.isDay(40.71, -74.0, at("2026-12-23T12:30:00Z")))
        assertEquals(true, Daylight.isDay(40.71, -74.0, at("2026-12-23T21:20:00Z")))
        assertEquals(false, Daylight.isDay(40.71, -74.0, at("2026-12-23T21:45:00Z")))
    }

    // Same day: low and rising soon after sunrise, about 26° at noon, low and sinking before sunset.
    @Test fun skyThroughAWinterDay() {
        assertEquals(Daylight.Sky.NIGHT, Daylight.sky(40.71, -74.0, at("2026-12-23T11:30:00Z")))
        assertEquals(Daylight.Sky.MORNING, Daylight.sky(40.71, -74.0, at("2026-12-23T13:00:00Z")))
        assertEquals(Daylight.Sky.MIDDAY, Daylight.sky(40.71, -74.0, at("2026-12-23T17:00:00Z")))
        assertEquals(Daylight.Sky.EVENING, Daylight.sky(40.71, -74.0, at("2026-12-23T21:00:00Z")))
        assertEquals(Daylight.Sky.NIGHT, Daylight.sky(40.71, -74.0, at("2026-12-23T22:00:00Z")))
    }

    @Test fun nextChangeIsSunset() {
        val sunset = Daylight.nextChange(40.71, -74.0, at("2026-12-23T15:00:00Z"))
        assertTrue(sunset in at("2026-12-23T21:25:00Z")..at("2026-12-23T21:42:00Z"))
    }
}
