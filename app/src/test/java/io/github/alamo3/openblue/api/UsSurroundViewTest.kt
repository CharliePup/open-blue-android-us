package io.github.alamo3.openblue.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsSurroundViewTest {
    private fun reply(time: String) = Json.parseToJsonElement(
        """{"svmDetails":[{"svmDetail":{"svmImage":"abc","gpsDetail":{"time":"$time"},
           "imageSize":["4472","720","960","720","632","720"]}}]}""",
    ).jsonObject

    private fun parse(time: String) = parseSurroundView(reply(time)) { it.toByteArray() }.single()

    @Test fun readsTheStripItsSizesAndTime() {
        val shot = parse("2026-06-23T12:34:56Z")
        assertEquals("20260623123456", shot.utcTime)
        assertEquals(960, shot.frameWidth)
        assertEquals(632, shot.topWidth)
        assertEquals("20260623123456", parse("Tue, 23 Jun 2026 12:34:56 GMT").utcTime)
        assertEquals("20260623123456", parse("20260623123456").utcTime)
        assertTrue(parse("soon").utcTime!!.startsWith("x"))
    }

    @Test fun nothingWhenThereAreNoPhotos() {
        assertTrue(parseSurroundView(Json.parseToJsonElement("{}").jsonObject) { it.toByteArray() }.isEmpty())
    }
}
