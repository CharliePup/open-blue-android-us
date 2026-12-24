package io.github.alamo3.openblue

import io.github.alamo3.openblue.ui.twelveVolt
import org.junit.Assert.assertEquals
import org.junit.Test

class TwelveVoltTest {
    @Test fun estimatesRestingVoltage() {
        assertEquals("85% (≈12.6 V)", twelveVolt(85))
        assertEquals("0% (≈11.8 V)", twelveVolt(0))
        assertEquals("100% (≈12.8 V)", twelveVolt(100))
    }
}
