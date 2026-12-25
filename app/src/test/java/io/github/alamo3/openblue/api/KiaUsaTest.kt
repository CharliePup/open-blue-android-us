package io.github.alamo3.openblue.api

import io.github.alamo3.openblue.ui.CarStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kia US replies are made up here, shaped as hyundai_kia_connect_api reads them. */
class KiaUsaTest {
    private val table = TempTables.forVehicle(1, "EV6", "E")

    private val info = Json.parseToJsonElement(
        """{"lastVehicleInfo":{"location":{"coord":{"lat":10.5,"lon":20.5},"head":90},
           "vehicleStatusRpt":{"vehicleStatus":{
             "syncDate":{"utc":"20261225120000"},"doorLock":true,"engine":false,
             "doorStatus":{"frontLeft":1,"frontRight":0,"backLeft":0,"backRight":0,"trunk":0,"hood":0},
             "climate":{"airCtrl":true,"defrost":true,"airTemp":{"value":"72","unit":1},
                        "heatingAccessory":{"steeringWheel":1,"rearWindow":0,"sideMirror":0}},
             "batteryStatus":{"stateOfCharge":85},"tirePressure":{"all":0},
             "evStatus":{"batteryStatus":64,"batteryCharge":true,"batteryPlugin":2,"realTimePower":7.2,
               "remainChargeTime":[{"timeInterval":{"value":0},"etc3":{"value":135}}],
               "drvDistance":[{"rangeByFuel":{"totalAvailableRange":{"value":190,"unit":3}}}]}}}},
           "vehicleConfig":{"vehicleDetail":{"vehicle":{"mileage":"1234.5"}}}}""",
    ).jsonObject

    @Test
    fun statusReadsLikeTheCanadaShape() {
        val targets = Json.parseToJsonElement("""[{"plugType":0,"targetSOClevel":0},{"plugType":1,"targetSOClevel":80}]""") as kotlinx.serialization.json.JsonArray
        val st = CarStatus.from(kiaStatus(info, targets, table), table)
        assertEquals(64, st.battery)
        assertEquals(190, st.range)
        assertEquals("mi", st.rangeUnit)
        assertTrue(st.charging)
        assertEquals(135, st.chargeMinutesLeft)
        assertEquals(80, st.chargeLimitAc)
        assertEquals(null, st.chargeLimitDc) // Zero means not known yet.
        assertEquals(true, st.locked)
        assertEquals(listOf("front left"), st.openDoors)
        assertFalse(st.trunkOpen)
        assertTrue(st.climateOn)
        assertTrue(st.defrost)
        assertTrue(st.wheelHeat)
        assertEquals(85, st.battery12v)
        assertEquals(1234.5, st.odometer!!, 0.01)
        assertEquals(22.2, st.setTempC!!, 0.6)
        assertEquals(10.5, kiaCoord(info)!!.lat, 0.0)
    }

    @Test
    fun climateBodyUsesKiasTerms() {
        val body = kiaClimateBody(ClimateSettings(heating = 3, driverSeat = 8, rearLeftSeat = 6, passengerSeat = 3, durationMin = 30), 90)
        assertEquals("HIGH", body.str("remoteClimate.airTemp.value"))
        assertEquals(1, body.int("remoteClimate.heatingAccessory.steeringWheel"))
        assertEquals(0, body.int("remoteClimate.heatingAccessory.rearWindow"))
        assertEquals(10, body.int("remoteClimate.ignitionOnDuration.value"))
        assertEquals(4, body.int("remoteClimate.heatVentSeat.driverSeat.heatVentLevel"))
        assertEquals(1, body.int("remoteClimate.heatVentSeat.driverSeat.heatVentStep"))
        assertEquals(2, body.int("remoteClimate.heatVentSeat.passengerSeat.heatVentType"))
        assertEquals(2, body.int("remoteClimate.heatVentSeat.passengerSeat.heatVentLevel"))
        assertEquals(3, body.int("remoteClimate.heatVentSeat.passengerSeat.heatVentStep"))
        assertEquals(2, body.int("remoteClimate.heatVentSeat.rearLeftSeat.heatVentLevel"))
        assertEquals(null, kiaClimateBody(ClimateSettings(), 70).at("remoteClimate.heatVentSeat"))
    }

    @Test
    fun commandIsDoneWhenNothingIsPending() {
        assertTrue(kiaCommandDone(Json.parseToJsonElement("""{"remoteStatus":0,"evStatus":0}""").jsonObject))
        assertFalse(kiaCommandDone(Json.parseToJsonElement("""{"remoteStatus":1,"evStatus":0}""").jsonObject))
        assertFalse(kiaCommandDone(null))
    }

    @Test
    fun clientUuidMatchesTheReference() {
        assertEquals("023b07ac-415c-5b40-a2d6-304ba342be20", kiaClientUuid("ABC"))
    }

    @Test
    fun reportHidesAccountAndCar() {
        val line = KiaLog.scrub("message=no user a.b@example.com for KNDAAAAA1AA000000 id 1234567")
        assertEquals("message=no user (email) for (vin) id (number)", line)
    }
}
