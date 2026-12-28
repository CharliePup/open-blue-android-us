package io.github.alamo3.openblue.api

import kotlin.math.roundToInt

/** What the charging on a trip should cost, stop by stop. */
data class TripCost(val kwh: Double, val total: Double, val stops: List<StopCost>) {
    data class StopCost(val kwh: Double, val price: ChargePrice, val total: Double)

    val perKwh: Double get() = if (kwh > 0) total / kwh else 0.0

    companion object {
        /** The energy put in at every stop, each priced at what that charger is likely to cost. Null with no stop. */
        fun of(plan: RoutePlan, packKwh: Double, price: (Station) -> ChargePrice): TripCost? {
            if (plan.stops.isEmpty()) return null
            val stops = plan.stops.map { s ->
                val kwh = (s.leave - s.arrive).coerceAtLeast(0) / 100.0 * packKwh
                val p = price(s.charger.station)
                StopCost(kwh / ChargePrice.DC_LOSS, p, p.cost(kwh))
            }
            return TripCost(stops.sumOf { it.kwh }, stops.sumOf { it.total }, stops)
        }

        /** Just the total, for comparing plans. */
        fun total(plan: RoutePlan, packKwh: Double, price: (Station) -> ChargePrice): Double = of(plan, packKwh, price)?.total ?: 0.0
    }

    val kwhText: String get() = "${kwh.roundToInt()} kWh"
}
