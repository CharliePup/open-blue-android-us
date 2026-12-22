package io.github.alamo3.openblue.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeLogTest {
    private val prices = ChargePrices(home = 0.15, away = 0.5, packKwh = 84.0)
    private fun r(h: Int, battery: Int, plugged: Boolean = false, charging: Boolean = false, dc: Boolean = false, home: Boolean = true) =
        ChargeReading(h * 3_600_000L, battery, plugged, charging, dc, home)
    private fun run(vararg rs: ChargeReading) = rs.fold(ChargeLogState()) { s, x -> ChargeLog.add(s, x, prices) }.sessions

    @Test fun overnightChargeIsOneSession() {
        val s = run(r(18, 50), r(21, 60, true, true), r(24, 75, true, true), r(27, 80, true), r(30, 80, true), r(33, 74))
        assertEquals(1, s.size)
        assertEquals(50 to 80, s[0].from to s[0].to)
        assertEquals(25.2, s[0].kwh, 0.001)
        assertEquals(25.2 / 0.89 * 0.15, s[0].cost!!, 0.001)
    }

    @Test fun missedWhilePluggedStillCounts() = assertEquals(1, run(r(1, 30), r(9, 80)).size)

    @Test fun drivingAndWobbleDontCount() = assertTrue(run(r(1, 60), r(2, 55), r(3, 56), r(4, 50)).isEmpty())

    @Test fun repeatedReportsDontCount() {
        val a = r(5, 70, true, true)
        assertEquals(1, run(r(1, 60), a, a, a).size)
    }

    @Test fun twoChargesWithADriveBetween() {
        val s = run(r(1, 60), r(3, 80, true, true), r(5, 60), r(6, 85, true, true, dc = true, home = false))
        assertEquals(2, s.size)
        assertTrue(s[1].dc && !s[1].home)
        assertEquals(0.5, s[1].rate!!, 0.0)
    }
}
