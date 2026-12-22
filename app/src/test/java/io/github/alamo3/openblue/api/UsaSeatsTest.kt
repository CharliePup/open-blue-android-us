package io.github.alamo3.openblue.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class UsaSeatsTest {
    private fun option(json: String) = usSeatOption(Json.parseToJsonElement(json).jsonObject)

    /** As a 2026 IONIQ 5 Limited reports them. */
    @Test fun readsYesNoAndTheSupportedLevels() {
        assertEquals(6, option("""{"seatLocationID":"1","heatingCapable":"YES","ventCapable":"YES","supportedLevels":"2,6,7,8,3,4,5"}"""))
        // Rear: low and high heat only, no medium.
        assertEquals(1, option("""{"seatLocationID":"3","heatingCapable":"YES","ventCapable":"NO","supportedLevels":"2,6,8"}"""))
    }

    @Test fun fallsBackToTheFlags() {
        assertEquals(2, option("""{"heatingCapable":"YES","ventCapable":"NO"}"""))
        assertEquals(0, option("""{"heatingCapable":"NO","ventCapable":"NO"}"""))
    }
}
