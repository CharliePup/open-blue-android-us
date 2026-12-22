package io.github.alamo3.openblue.work

import kotlinx.serialization.Serializable

/** One charge, worked out from the battery level going up between two reports from the car. */
@Serializable
data class ChargeSession(
    /** When the car last reported before the battery started rising; the real start is some time after. */
    val after: Long,
    /** The report with the highest level so far. */
    val end: Long,
    val from: Int,
    val to: Int,
    val home: Boolean,
    val dc: Boolean = false,
    /** Usable battery size and price per kWh when it was logged, so later changes don't rewrite history. */
    val packKwh: Double,
    val rate: Double? = null,
) {
    val kwh: Double get() = (to - from) / 100.0 * packKwh
    /** Energy drawn from the wall or charger: some is lost on the way into the battery. */
    val drawnKwh: Double get() = kwh / if (dc) 0.95 else 0.89
    val cost: Double? get() = rate?.let { it * drawnKwh }
}

@Serializable
data class ChargeReading(val at: Long, val battery: Int, val plugged: Boolean, val charging: Boolean, val dc: Boolean, val home: Boolean)

@Serializable
data class ChargeLogState(val last: ChargeReading? = null, val sessions: List<ChargeSession> = emptyList())

/** Prices per kWh and the battery size, from the charging history screen. */
@Serializable
data class ChargePrices(val home: Double? = null, val away: Double? = null, val packKwh: Double = 84.0)

object ChargeLog {
    private const val KEEP = 600

    /** Adds [now] to the log. Reports that are no newer than the last one change nothing. */
    fun add(state: ChargeLogState, now: ChargeReading, prices: ChargePrices): ChargeLogState {
        val last = state.last ?: return state.copy(last = now)
        if (now.at <= last.at) return state
        val gain = now.battery - last.battery
        val plugged = now.plugged || last.plugged || now.charging || last.charging
        // A resting battery can read a percent higher by itself; without a cable that isn't a charge.
        if (gain < 1 || (!plugged && gain < 3)) return state.copy(last = now)
        val open = state.sessions.lastOrNull()?.takeIf { it.end == last.at && last.plugged }
        val session = if (open != null) {
            open.copy(end = now.at, to = now.battery, dc = open.dc || now.dc)
        } else {
            // Where it charged: the car was at the place it reported while plugged in.
            val home = if (now.plugged || now.charging) now.home else last.home
            ChargeSession(last.at, now.at, last.battery, now.battery, home, now.dc || last.dc, prices.packKwh, if (home) prices.home else prices.away)
        }
        val sessions = (if (open != null) state.sessions.dropLast(1) else state.sessions) + session
        return ChargeLogState(now, sessions.takeLast(KEEP))
    }
}
