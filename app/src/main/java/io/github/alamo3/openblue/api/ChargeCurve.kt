package io.github.alamo3.openblue.api

import kotlin.math.min

/**
 * How fast the car takes a DC charge at each state of charge.
 *
 * The points are the measured curve of the 2025-26 IONIQ 5 Long Range with the 84 kWh pack, on a
 * 350 kW charger with a warm battery (EVKX): about 221 kW at 10%, 257 kW at 50%, 195 kW at 60%,
 * 119 kW at 70%, 67 kW at 80% and 32 kW at 90%. That's 10 to 80% in about 19 minutes.
 * A smaller pack takes power in proportion to its size.
 */
object ChargeCurve {
    /** The pack the curve was measured on. */
    const val MEASURED_PACK_KWH = 84.0

    /**
     * Tesla's 400 V stalls charge this 800 V car through its boost converter: it peaks near
     * 135 kW on a V3 Supercharger (InsideEVs, 2025 IONIQ 5).
     */
    const val TESLA_KW = 135.0

    /** What a charger delivers against what it's rated for. */
    private const val STATION_SHARE = 0.92

    /** (state of charge %, kW). */
    val POINTS = listOf(
        0.0 to 180.0, 5.0 to 205.0, 10.0 to 221.0, 20.0 to 224.0, 30.0 to 249.0, 40.0 to 253.0,
        50.0 to 257.0, 55.0 to 235.0, 60.0 to 195.0, 65.0 to 155.0, 70.0 to 119.0, 75.0 to 92.0,
        80.0 to 67.0, 85.0 to 48.0, 90.0 to 32.0, 95.0 to 20.0, 100.0 to 8.0,
    )

    /** What the car itself can take at [soc], before the charger's limit. */
    fun carKw(soc: Double, packKwh: Double = MEASURED_PACK_KWH): Double {
        val s = soc.coerceIn(0.0, 100.0)
        val i = POINTS.indexOfFirst { it.first >= s }.coerceAtLeast(1)
        val (s0, k0) = POINTS[i - 1]
        val (s1, k1) = POINTS[i]
        val kw = if (s1 <= s0) k1 else k0 + (k1 - k0) * (s - s0) / (s1 - s0)
        return kw * packKwh / MEASURED_PACK_KWH
    }

    /** What the car gets at [soc] from a charger rated [stationKw] on [network]. */
    fun kw(soc: Double, stationKw: Double, network: String?, packKwh: Double = MEASURED_PACK_KWH): Double {
        val car = carKw(soc, packKwh)
        val cap = if (TripMath.networkKey(network) == "tesla") TESLA_KW else Double.MAX_VALUE
        return min(min(car, cap), stationKw * STATION_SHARE).coerceAtLeast(1.0)
    }

    /** The fastest the car charges anywhere between [from] and [to] percent at this charger. */
    fun peakKw(from: Int, to: Int, stationKw: Double, network: String?, packKwh: Double = MEASURED_PACK_KWH): Double =
        (from until to.coerceAtLeast(from + 1)).maxOf { kw(it.toDouble(), stationKw, network, packKwh) }
}
