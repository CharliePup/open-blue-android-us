package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.ChargePrice
import io.github.alamo3.openblue.api.PaidCharge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChargePriceTest {
    private fun at(network: String?, price: String? = null) =
        TripDemo.station("S", network, 350.0, 35.0, -100.0).copy(price = price)

    @Test fun readsListedPrices() {
        assertEquals(0.48, ChargePrice.listed("\$0.48/kWh")!!, 1e-9)
        assertEquals(0.43, ChargePrice.listed("\$0.43 per kWh; \$0.35 per kWh for members")!!, 1e-9)
        assertEquals(0.48, ChargePrice.listed("48 cents per kWh")!!, 1e-9)
        assertEquals(0.0, ChargePrice.listed("Free")!!, 1e-9)
        assertNull(ChargePrice.listed("\$0.32 per minute"))
        assertNull(ChargePrice.listed(null))
    }

    @Test fun bestSourceFirst() {
        val paid = listOf(PaidCharge(35.0, -100.0, 0.41))
        assertEquals(ChargePrice.Source.YOU_PAID, ChargePrice.of(at("Tesla", "\$0.60/kWh"), paid, 0.3).from)
        assertEquals(0.41, ChargePrice.of(at("Tesla"), paid, 0.3).perKwh, 1e-9)
        assertEquals(ChargePrice.Source.LISTED, ChargePrice.of(at("Tesla", "\$0.60/kWh"), emptyList(), 0.3).from)
        val tesla = ChargePrice.of(at("Tesla"), emptyList(), 0.3)
        assertEquals(ChargePrice.Source.NETWORK, tesla.from)
        assertEquals(0.57, tesla.perKwh, 1e-9)
        assertEquals(ChargePrice.Source.NETWORK, ChargePrice.of(at("ELECTRIFY_AMERICA"), emptyList(), null).from)
        assertEquals(ChargePrice.Source.YOUR_AVERAGE, ChargePrice.of(at("Some Small Network"), emptyList(), 0.3).from)
        assertEquals(ChargePrice.Source.AVERAGE, ChargePrice.of(at(null), emptyList(), null).from)
    }

    @Test fun sessionFeeAndLoss() {
        val p = ChargePrice(0.5, 0.99, ChargePrice.Source.NETWORK)
        assertEquals(40 / 0.95 * 0.5 + 0.99, p.cost(40.0), 1e-9)
    }
}
