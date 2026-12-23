package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.Trips
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TripsTest {
    private val body = Json.parseToJsonElement(
        """{"tripdetails":[
            {"startdate":"2026-12-22 17:00:00.0","odometer":{"value":8150},"totalused":4000,"drivetrain":3000,"climate":700,"regen":500},
            {"startdate":"2026-12-22 08:00:00.0","odometer":{"value":"8138"},"totalused":3500},
            {"totalused":1}
        ]}""",
    ).jsonObject

    @Test fun readsTripsAndFillsDistance() {
        val trips = Trips.merge(emptyList(), Trips.parse(body))
        assertEquals(2, trips.size)
        assertEquals("2026-12-22 17:00:00", trips[0].start)
        assertEquals(12.0, trips[0].miles!!, 0.001)
        assertEquals(700.0, trips[0].climateWh, 0.001)
        assertEquals(2, Trips.merge(trips, Trips.parse(body)).size)
    }
}
