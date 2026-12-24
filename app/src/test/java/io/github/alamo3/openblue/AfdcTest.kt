package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.AfdcClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfdcTest {
    private val reply = """
        {"fuel_stations":[
          {"id":2,"station_name":"Far Level 2","latitude":40.1,"longitude":-75.1,"distance":3.0,"ev_network":"Non-Networked",
           "ev_level2_evse_num":2,"ev_dc_fast_num":null,
           "ev_charging_units":[{"charging_level":"2","port_count":2,"connectors":{"J1772":{"power_kw":6.6,"port_count":2}}}]},
          {"id":1,"station_name":"Near Fast","latitude":40.0,"longitude":-75.0,"distance":1.0,"ev_network":"EVgo",
           "street_address":"1 Main St","city":"Town","state":"PA","ev_dc_fast_num":4,"access_days_time":"24 hours daily",
           "ev_charging_units":[{"charging_level":"dc_fast","port_count":4,"connectors":{"J1772COMBO":{"power_kw":null}}}]},
          {"id":3,"station_name":"No position"}
        ]}
    """

    @Test fun readsStationsNearestFirst() {
        val (fast, slow) = AfdcClient.parse(reply)
        assertEquals("Near Fast", fast.name)
        assertEquals("1 Main St, Town, PA", fast.address)
        assertEquals(1.609344, fast.distanceKm!!, 1e-6)
        assertTrue(fast.isDc)
        assertNull(fast.maxKw)
        assertEquals("DC fast", fast.speedLabel)
        assertNull(fast.availability)
        assertEquals("4 × CCS", fast.chargers.single().reference)
        assertEquals("Level 2", slow.speedLabel)
        assertNull(slow.network)
        assertEquals(2, AfdcClient.parse(reply).size)
    }
}
