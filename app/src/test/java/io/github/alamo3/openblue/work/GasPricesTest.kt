package io.github.alamo3.openblue.work

import io.github.alamo3.openblue.api.GasAverage
import io.github.alamo3.openblue.api.GasPrices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GasPricesTest {
    @Test fun readsTheGasolineFigureNotTheDiesel() {
        val xml = "<title>Data For 12/21/26</title> Regular Gasoline<br/>\n 3.324  .. U.S. <br/>\n 3.124  .... Lower Atlantic\t<br/>\n" +
            "On-Highway Diesel<br/>\n 4.718 ....  Lower Atlantic <br/>"
        assertEquals(GasAverage(3.124, "12/21/26"), GasPrices.parse(xml))
    }

    @Test fun anythingElseIsIgnored() {
        assertNull(GasPrices.parse("<html>Service unavailable</html>"))
    }
}
