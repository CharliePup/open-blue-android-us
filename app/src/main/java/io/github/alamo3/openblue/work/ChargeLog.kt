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
    /** The highest charging power any report showed. */
    val kw: Double? = null,
    /** Charger level set by hand: 1, 2, or 3 for DC fast. */
    val set: Int? = null,
) {
    /**
     * 1, 2, or 3 (DC fast), or null when it can't be told. The car doesn't name the charger, so
     * this goes by power. Without a reading, the average since the last report before charging is
     * a floor: above what Level 1 can do, it must have been Level 2.
     */
    val level: Int? get() = set ?: when {
        dc || (kw ?: 0.0) > 25 -> 3
        kw != null && kw > 0 -> if (kw <= LEVEL_1_MAX_KW) 1 else 2
        end > after && drawnKwh / ((end - after) / 3_600_000.0) > LEVEL_1_MAX_KW -> 2
        else -> null
    }
    val kwh: Double get() = (to - from) / 100.0 * packKwh
    /** Energy drawn from the wall or charger: some is lost on the way into the battery. */
    val drawnKwh: Double get() = kwh / if (dc) 0.95 else 0.89
    val cost: Double? get() = rate?.let { it * drawnKwh }
}

@Serializable
data class ChargeReading(val at: Long, val battery: Int, val plugged: Boolean, val charging: Boolean, val dc: Boolean, val home: Boolean, val kw: Double? = null)

@Serializable
data class ChargeLogState(val last: ChargeReading? = null, val sessions: List<ChargeSession> = emptyList())

/** Prices per kWh and the battery size, from the charging history screen. */
@Serializable
data class ChargePrices(val home: Double? = null, val away: Double? = null, val packKwh: Double = 84.0)

const val LEVEL_1_MAX_KW = 2.4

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
            open.copy(end = now.at, to = now.battery, dc = open.dc || now.dc, kw = listOfNotNull(open.kw, now.kw, last.kw).maxOrNull())
        } else {
            // Where it charged: the car was at the place it reported while plugged in.
            val home = if (now.plugged || now.charging) now.home else last.home
            ChargeSession(last.at, now.at, last.battery, now.battery, home, now.dc || last.dc, prices.packKwh, if (home) prices.home else prices.away, kw = listOfNotNull(now.kw, last.kw).maxOrNull())
        }
        val sessions = (if (open != null) state.sessions.dropLast(1) else state.sessions) + session
        return ChargeLogState(now, sessions.takeLast(KEEP))
    }
}
