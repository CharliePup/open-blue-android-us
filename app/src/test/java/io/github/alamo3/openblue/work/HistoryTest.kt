package io.github.alamo3.openblue.work

import io.github.alamo3.openblue.ui.CarStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

class HistoryTest {
    private val hour = 3_600_000L
    private val utc = ZoneId.of("UTC")

    private fun status(ev: String) = CarStatus.from(Json.parseToJsonElement("""{"evStatus":$ev}""").jsonObject, emptyList())

    @Test fun chargingSpeedAndFinishTimeFromTheLevel2Estimate() {
        val st = status(
            """{"batteryCharge":true,"batteryPlugin":2,"realTimePower":7.5,
               "remainTime2":{"etc1":{"value":0},"etc2":{"value":480},"etc3":{"value":55},"atc":{"value":0}}}""",
        )
        assertEquals(7.5, st.chargeKw!!, 0.0)
        assertEquals(55, st.chargeMinutesLeft)
    }

    @Test fun nothingAboutChargingWhenItIsNotCharging() {
        val st = status("""{"batteryCharge":false,"realTimePower":7.5,"remainTime2":{"etc3":{"value":55},"atc":{"value":0}}}""")
        assertNull(st.chargeKw)
        assertNull(st.chargeMinutesLeft)
    }

    @Test fun olderReportsAreNotAddedAgain() {
        val list = History.add(emptyList(), Reading(at = 10 * hour, battery = 50))
        assertSame(list, History.add(list, Reading(at = 10 * hour, battery = 50)))
        assertEquals(2, History.add(list, Reading(at = 11 * hour, battery = 49)).size)
    }

    @Test fun parkedLossAndDrivingAreKeptApart() {
        val list = listOf(
            Reading(at = 0, battery = 80, odometer = 100.0, v12 = 90),
            Reading(at = 12 * hour, battery = 78, odometer = 100.0, v12 = 87),
            Reading(at = 15 * hour, battery = 68, odometer = 126.0, v12 = 88),
        )
        val drain = History.drains(list).single()
        assertEquals(2, drain.battery)
        assertEquals(3, drain.v12)
        val drive = History.drives(list, 80.0).single()
        assertEquals(26.0, drive.miles, 0.001)
        assertEquals(8.0, drive.kwh, 0.001)
        assertEquals(3.25, History.efficiency(listOf(drive))!!, 0.001)
    }

    @Test fun monthReportAddsUpAndComparesWithGasOnlyWhenAsked() {
        val day = 24 * hour
        val list = listOf(Reading(at = 40 * day, battery = 80, odometer = 100.0), Reading(at = 41 * day, battery = 60, odometer = 160.0))
        val sessions = listOf(ChargeSession(41 * day, 41 * day + hour, 40, 60, true, false, 80.0, 0.10))
        val month = YearMonth.of(1970, 2)
        val r = Reports.month(month, list, sessions, 80.0, 3.0, 30.0, utc)
        assertEquals(60.0, r.miles, 0.001)
        assertEquals(16.0, r.kwh, 0.001)
        assertTrue(r.saved!! > 0)
        assertNull(Reports.month(month, list, sessions, 80.0, null, null, utc).saved)
    }

    @Test fun weatherRule() {
        val d = Departure(id = 1, belowC = 0.0, aboveC = 29.0)
        assertTrue(d.wants(-3.0))
        assertTrue(d.wants(31.0))
        assertFalse(d.wants(15.0))
        assertTrue(Departure(id = 2).wants(15.0))
    }
}
