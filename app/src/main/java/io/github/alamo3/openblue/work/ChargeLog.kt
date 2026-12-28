package io.github.alamo3.openblue.work

import kotlinx.serialization.Serializable

/** Where a charge happened. Home and Work have a set price; Public is paid for each time. */
enum class ChargePlace(val label: String) { HOME("Home"), WORK("Work"), PUBLIC("Public") }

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
    /** A public charger; without this, a charge away from home was at work. */
    val public: Boolean = false,
    /** What a public charge cost in total, with taxes and fees, typed in by hand. */
    val paid: Double? = null,
    /** The levels were corrected by hand, so later reports mustn't pull them back. */
    val fixed: Boolean = false,
    /** Where a charge away from home happened, so the trip planner can tell how that charger did. */
    val lat: Double? = null,
    val lon: Double? = null,
) {
    val place: ChargePlace get() = when {
        home -> ChargePlace.HOME
        public -> ChargePlace.PUBLIC
        else -> ChargePlace.WORK
    }
    /** For a public charge: the total over the energy that reached the battery. */
    val paidPerKwh: Double? get() = paid?.takeIf { place == ChargePlace.PUBLIC && kwh > 0 }?.let { it / kwh }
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
    val cost: Double? get() = if (place == ChargePlace.PUBLIC) paid else rate?.let { it * drawnKwh }
}

@Serializable
data class ChargeReading(
    val at: Long, val battery: Int, val plugged: Boolean, val charging: Boolean, val dc: Boolean, val home: Boolean, val kw: Double? = null, val public: Boolean = false,
    /** The car's position, kept only away from home. */
    val lat: Double? = null,
    val lon: Double? = null,
)

@Serializable
data class ChargeLogState(val last: ChargeReading? = null, val sessions: List<ChargeSession> = emptyList())

/** Prices per kWh (home, and [away] for work) and the battery size, from the charging log. */
@Serializable
data class ChargePrices(val home: Double? = null, val away: Double? = null, val packKwh: Double = 84.0)

const val LEVEL_1_MAX_KW = 2.4

object ChargeLog {
    private const val KEEP = 600

    /**
     * [here] plus the charges only [old] has. A charge in both (the same stretch of time) stays as
     * it is here.
     */
    fun merge(here: ChargeLogState, old: ChargeLogState): ChargeLogState {
        val added = old.sessions.filter { o ->
            here.sessions.none { it.after == o.after || (it.after < o.end && o.after < it.end) }
        }
        return ChargeLogState(
            last = listOfNotNull(here.last, old.last).maxByOrNull { it.at },
            sessions = (here.sessions + added).sortedBy { it.after }.takeLast(KEEP),
        )
    }

    /** Adds [now] to the log. Reports that are no newer than the last one change nothing. */
    fun add(state: ChargeLogState, now: ChargeReading, prices: ChargePrices): ChargeLogState {
        val last = state.last ?: return state.copy(last = now)
        if (now.at <= last.at) return state
        val gain = now.battery - last.battery
        val plugged = now.plugged || last.plugged || now.charging || last.charging
        // A resting battery can read a percent higher by itself; without a cable that isn't a charge.
        if (gain < 1 || (!plugged && gain < 3)) return state.copy(last = now)
        // A rise already covered by a hand-corrected charge isn't a second charge.
        val corrected = state.sessions.lastOrNull()?.takeIf { it.fixed && it.end == last.at }
        if (corrected != null && now.battery <= corrected.to) {
            return ChargeLogState(now, state.sessions.dropLast(1) + corrected.copy(end = if (last.plugged) now.at else corrected.end))
        }
        val open = state.sessions.lastOrNull()?.takeIf { it.end == last.at && last.plugged }
        val session = if (open != null) {
            open.copy(
                end = now.at, to = if (open.fixed) maxOf(open.to, now.battery) else now.battery, dc = open.dc || now.dc, kw = listOfNotNull(open.kw, now.kw, last.kw).maxOrNull(),
                lat = open.lat ?: now.lat.takeUnless { open.home }, lon = open.lon ?: now.lon.takeUnless { open.home },
            )
        } else {
            // Where it charged: the car was at the place it reported while plugged in.
            val at = if (now.plugged || now.charging) now else last
            val rate = if (at.home) prices.home else if (at.public) null else prices.away
            ChargeSession(
                last.at, now.at, maxOf(last.battery, corrected?.to ?: 0), now.battery, at.home, now.dc || last.dc, prices.packKwh, rate,
                kw = listOfNotNull(now.kw, last.kw).maxOrNull(), public = !at.home && at.public,
                lat = at.lat.takeUnless { at.home }, lon = at.lon.takeUnless { at.home },
            )
        }
        val sessions = (if (open != null) state.sessions.dropLast(1) else state.sessions) + session
        return ChargeLogState(now, sessions.takeLast(KEEP))
    }
}
