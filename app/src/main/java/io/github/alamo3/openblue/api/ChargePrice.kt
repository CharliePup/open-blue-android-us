package io.github.alamo3.openblue.api

import kotlin.math.cos
import kotlin.math.sqrt

/** A public charge the driver paid for, and where. */
data class PaidCharge(val lat: Double, val lon: Double, val perKwh: Double)

/**
 * What a fast charger is likely to cost, best source first: what the driver paid there before,
 * the price the station lists, its network's typical posted rate, what the driver pays at public
 * chargers lately, and last the national average. All of them are estimates: real prices change
 * with the time of day, the state and memberships.
 */
data class ChargePrice(val perKwh: Double, val sessionFee: Double, val from: Source) {
    enum class Source(val text: String) {
        YOU_PAID("what you paid here before"),
        LISTED("the price the station lists"),
        NETWORK("the network's typical rate"),
        YOUR_AVERAGE("what you've paid at public chargers lately"),
        AVERAGE("the US average for fast charging"),
    }

    /** The cost of putting [kwh] into the battery here. */
    fun cost(kwh: Double): Double = kwh / DC_LOSS * perKwh + sessionFee

    companion object {
        /** Energy lost between a DC charger and the battery. */
        const val DC_LOSS = 0.95

        /**
         * Typical guest (no membership) rates per kWh and fees per session, as of late 2026:
         * Tesla's non-member average from Paren's Q3 2026 report, IONNA's posted cap,
         * Electrify America's typical mid-cost-state rate, EVgo's rate implied by its revenue,
         * and Red E's and Blink's averages from network comparisons. Networks that let each site
         * set its price use the average for non-Tesla networks.
         */
        private val NETWORKS = listOf(
            "tesla" to (0.57 to 0.0),
            "ionna" to (0.39 to 0.0),
            "electrifyamerica" to (0.52 to 0.0),
            "evgo" to (0.62 to 0.0),
            "rede" to (0.51 to 0.0),
            "blink" to (0.64 to 0.49),
            "chargepoint" to (NON_TESLA to 0.99),
        )

        /** Paren's Q3 2026 averages: all US fast chargers, and the ones not run by Tesla. */
        const val US_AVERAGE = 0.54
        const val NON_TESLA = 0.53

        /** How close a past charge has to be to count as one at this charger (about 200 m). */
        private const val SAME_PLACE_MILES = 0.12

        fun of(station: Station, paid: List<PaidCharge>, yourAverage: Double?): ChargePrice {
            val here = paid.filter { it.perKwh in 0.05..2.0 && miles(it.lat, it.lon, station.lat, station.lon) < SAME_PLACE_MILES }
            val network = network(station.network)
            if (here.isNotEmpty()) return ChargePrice(here.takeLast(5).map { it.perKwh }.average(), 0.0, Source.YOU_PAID)
            listed(station.price)?.let { return ChargePrice(it, network?.second ?: 0.0, Source.LISTED) }
            network?.let { return ChargePrice(it.first, it.second, Source.NETWORK) }
            yourAverage?.takeIf { it in 0.05..2.0 }?.let { return ChargePrice(it, 0.0, Source.YOUR_AVERAGE) }
            return ChargePrice(US_AVERAGE, 0.0, Source.AVERAGE)
        }

        /** The typical rate and session fee for a network, if it's one of the big ones. */
        fun network(name: String?): Pair<Double, Double>? {
            val key = TripMath.networkKey(name)
            return NETWORKS.firstOrNull { key.contains(it.first) }?.second
        }

        private val perKwh = Regex("""\$?\s*(\d+(?:\.\d+)?)\s*(¢|cents?)?\s*(?:/|per|a|an)\s*kwh""", RegexOption.IGNORE_CASE)

        /**
         * The price per kWh in a station's own price text ("$0.48/kWh", "48 cents per kWh",
         * "Free"), or null when it gives none. With several (members and guests, peak and off
         * peak), the highest, which is what a driver with no membership is likely to pay.
         */
        fun listed(text: String?): Double? {
            if (text.isNullOrBlank()) return null
            if (Regex("""^\s*free\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) && !text.contains("$")) return 0.0
            val prices = perKwh.findAll(text).mapNotNull { m ->
                val n = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                if (m.groupValues[2].isNotEmpty()) n / 100 else n
            }.filter { it in 0.05..2.0 }.toList()
            return prices.maxOrNull()
        }

        private fun miles(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dy = (lat2 - lat1) * 69.0
            val dx = (lon2 - lon1) * 69.0 * cos(Math.toRadians((lat1 + lat2) / 2))
            return sqrt(dx * dx + dy * dy)
        }
    }
}
