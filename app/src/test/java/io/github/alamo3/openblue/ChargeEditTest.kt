package io.github.alamo3.openblue

import io.github.alamo3.openblue.work.ChargeLog
import io.github.alamo3.openblue.work.ChargeLogState
import io.github.alamo3.openblue.work.ChargePrices
import io.github.alamo3.openblue.work.ChargeReading
import org.junit.Assert.assertEquals
import org.junit.Test

class ChargeEditTest {
    private fun at(time: Long, battery: Int, plugged: Boolean) =
        ChargeReading(time, battery, plugged = plugged, charging = plugged, dc = plugged, home = false, public = true)

    private fun log(state: ChargeLogState, vararg readings: ChargeReading) =
        readings.fold(state) { s, r -> ChargeLog.add(s, r, ChargePrices()) }

    /** Caught partway at 28% and 37%, then corrected to the real 20% to 70%. */
    private fun corrected(plugged: Boolean) = log(ChargeLogState(), at(1, 28, true), at(2, 37, plugged)).let { s ->
        s.copy(sessions = s.sessions.map { it.copy(from = 20, to = 70, fixed = true) })
    }

    @Test fun laterReportsDoNotUndoACorrection() {
        for (plugged in listOf(true, false)) {
            val after = log(corrected(plugged), at(3, 60, false))
            assertEquals(1, after.sessions.size)
            assertEquals(20 to 70, after.sessions.single().let { it.from to it.to })
        }
    }

    @Test fun aLaterChargeStillCounts() {
        val after = log(corrected(false), at(3, 70, false), at(4, 50, false), at(5, 80, true))
        assertEquals(listOf(20 to 70, 50 to 80), after.sessions.map { it.from to it.to })
    }
}
