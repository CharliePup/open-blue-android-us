package io.github.alamo3.openblue.api

import kotlin.math.roundToInt

/** What the charging on a trip should cost. */
data class TripCost(val kwh: Double, val perKwh: Double, val total: Double, val from: Source) {
    enum class Source { PAID, AWAY_RATE }

    companion object {
        /** Energy lost between a DC charger and the battery. */
        private const val DC_LOSS = 0.95

        /**
         * The energy put in at every stop, priced at what public charges cost the driver lately
         * (from what they typed in the charging log), or else at their away rate. Null when
         * there's neither, or no stop.
         */
        fun of(plan: RoutePlan, packKwh: Double, paidPerKwh: List<Double>, awayRate: Double?): TripCost? {
            if (plan.stops.isEmpty()) return null
            val kwh = plan.stops.sumOf { (it.leave - it.arrive).coerceAtLeast(0) / 100.0 * packKwh } / DC_LOSS
            val recent = paidPerKwh.takeLast(10).filter { it in 0.05..2.0 }
            val (rate, from) = when {
                recent.isNotEmpty() -> recent.average() to Source.PAID
                awayRate != null && awayRate > 0 -> awayRate to Source.AWAY_RATE
                else -> return null
            }
            return TripCost(kwh, rate, kwh * rate, from)
        }
    }

    val kwhText: String get() = "${kwh.roundToInt()} kWh"
}
