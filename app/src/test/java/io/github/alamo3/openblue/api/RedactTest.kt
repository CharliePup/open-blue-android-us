package io.github.alamo3.openblue.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactTest {
    // Made-up data in the shape sltvhcl returns.
    private val raw = """
        {"vehicle":{"vehicleId":"AbC123==","nickName":"Omar's car","vin":"KM8KRDAF0PU000001","modelName":"IONIQ 5 EV","modelYear":"2023",
          "photoUrl":"https://example.com/p.jpg","genType":"G3"},
         "features":{"seatHeatVent":{"drvSeatHeatOption":0},"hvacTempType":1},
         "featuresModel":{"features":[{"category":"Menu","features":[{"featureName":"Home"}]}]},
         "status":{"vehicleLocation":{"coord":{"lat":43.65,"lon":-79.38,"alt":90},"heading":10},
           "note":"VIN KM8KRDAF0PU000001 seen","doorLock":true}}
    """.trimIndent()

    @Test fun removesWhatIdentifiesTheCar() {
        val out = Redact.json(Json.parseToJsonElement(raw)).toString()
        for (s in listOf("AbC123", "Omar", "000001", "43.65", "-79.38", "example.com")) assertFalse("$s left in $out", s in out)
        val v = Json.parseToJsonElement(out).jsonObject["vehicle"]!!.jsonObject
        assertEquals("\"KM8KRDAF0PU******\"", v["vin"].toString())
        // What helps debugging stays.
        for (s in listOf("IONIQ 5 EV", "2023", "G3", "drvSeatHeatOption", "featureName", "doorLock")) assert(s in out) { s }
    }

    @Test fun usRawDataKeepsReadingsAndDropsOwnerDetails() {
        val status = Json.parseToJsonElement(
            """{"vehicleStatus":{"evStatus":{"batteryStatus":61,"realTimePower":7.2},"tirePressure":{"tirePressureFrontLeft":36},
               "vehicleLocation":{"coord":{"lat":43.65,"lon":-79.38}},"note":"KM8KRDAF0PU000001"}}""",
        ).jsonObject
        val details = Json.parseToJsonElement(
            """{"regid":"AbC123","nickName":"Omar's car","vin":"KM8KRDAF0PU000001","enrollmentId":"E-999","modelCode":"IONIQ 5"}""",
        ).jsonObject
        val out = Redact.json(shareableData(status, details)).toString()
        for (s in listOf("AbC123", "Omar", "000001", "E-999", "43.65", "-79.38")) assertFalse("$s left in $out", s in out)
        for (s in listOf("realTimePower", "7.2", "tirePressureFrontLeft", "36", "IONIQ 5")) assert(s in out) { s }
    }
}
