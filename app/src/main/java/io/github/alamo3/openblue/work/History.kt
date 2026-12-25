package io.github.alamo3.openblue.work

import io.github.alamo3.openblue.ui.CarStatus
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One report from the car, kept for the graphs. Distances are in miles. */
@Serializable
data class Reading(
    val at: Long,
    val battery: Int? = null,
    val range: Double? = null,
    val odometer: Double? = null,
    val v12: Int? = null,
    val charging: Boolean = false,
    val kw: Double? = null,
    /** Front left, front right, rear left, rear right, psi. */
    val tires: List<Int?> = emptyList(),
)

/** A day's value in a graph. */
data class DayValue(val day: LocalDate, val value: Double)

/** Battery lost while the car sat, over one stretch between two reports. */
data class Drain(val at: Long, val hours: Double, val battery: Int, val v12: Int)

/** Driving between two reports with no charging in between. */
data class Drive(val at: Long, val miles: Double, val kwh: Double)

object History {
    private const val KEEP = 4000
    private const val KEEP_MS = 400L * 24 * 3600_000
    private const val MILES_PER_KM = 0.621371

    /** A reading from a status; null when the status has no time or nothing worth keeping. */
    fun reading(st: CarStatus): Reading? {
        val at = st.updatedAt?.time ?: return null
        if (st.battery == null && st.battery12v == null) return null
        val toMiles = if (st.rangeUnit == "mi") 1.0 else MILES_PER_KM
        return Reading(
            at = at, battery = st.battery, range = st.range?.let { it * toMiles },
            // Only the status's own odometer: an older one would make driving look like loss while parked.
            odometer = st.odometer?.let { it * toMiles },
            v12 = st.battery12v, charging = st.charging, kw = st.chargeKw, tires = st.tirePsi,
        )
    }

    /** Adds [r] if it's newer than the last one, dropping the oldest. */
    fun add(list: List<Reading>, r: Reading): List<Reading> {
        if (list.isNotEmpty() && r.at <= list.last().at) return list
        return (list + r).filter { r.at - it.at <= KEEP_MS }.takeLast(KEEP)
    }

    /** Both lists as one, oldest first; a report in both is kept once. */
    fun merge(a: List<Reading>, b: List<Reading>): List<Reading> {
        val all = (a + b).distinctBy { it.at }.sortedBy { it.at }
        val newest = all.lastOrNull()?.at ?: return all
        return all.filter { newest - it.at <= KEEP_MS }.takeLast(KEEP)
    }

    /** The last value reported each day. */
    fun daily(list: List<Reading>, zone: ZoneId, value: (Reading) -> Double?): List<DayValue> =
        list.mapNotNull { r -> value(r)?.let { day(r.at, zone) to it } }
            .groupBy({ it.first }, { it.second })
            .map { (d, v) -> DayValue(d, v.last()) }
            .sortedBy { it.day }

    fun day(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /**
     * Stretches where the car didn't move or charge. The battery is reported in whole percent, so
     * single stretches are rough; add them up over days.
     */
    fun drains(list: List<Reading>): List<Drain> = list.zipWithNext().mapNotNull { (a, b) ->
        val moved = a.odometer == null || b.odometer == null || b.odometer - a.odometer > 0.2
        if (moved || a.charging || b.charging) return@mapNotNull null
        val battery = if (a.battery != null && b.battery != null) a.battery - b.battery else return@mapNotNull null
        if (battery < 0) return@mapNotNull null // charged in between
        val v12 = if (a.v12 != null && b.v12 != null) (a.v12 - b.v12).coerceAtLeast(0) else 0
        Drain(b.at, (b.at - a.at) / 3_600_000.0, battery, v12)
    }

    fun drives(list: List<Reading>, packKwh: Double): List<Drive> = list.zipWithNext().mapNotNull { (a, b) ->
        val miles = if (a.odometer != null && b.odometer != null) b.odometer - a.odometer else return@mapNotNull null
        val used = if (a.battery != null && b.battery != null) a.battery - b.battery else return@mapNotNull null
        // A battery that went up, or a charge under way, hides what the driving used.
        if (miles <= 0.2 || used < 0 || a.charging || b.charging || miles > 500) return@mapNotNull null
        Drive(b.at, miles, used * packKwh / 100.0)
    }

    /** Miles per kWh over these drives, once there's enough driving to mean something. */
    fun efficiency(drives: List<Drive>): Double? {
        val miles = drives.sumOf { it.miles }
        val kwh = drives.sumOf { it.kwh }
        return if (miles < 10 || kwh <= 0) null else miles / kwh
    }

    /** Miles this much battery would go at the rate of the last 30 days' driving, or null without enough of it. */
    fun yourRange(list: List<Reading>, packKwh: Double, battery: Int?, now: Long): Int? {
        if (battery == null) return null
        val perKwh = efficiency(drives(list.filter { now - it.at <= 30L * 24 * 3600_000 }, packKwh)) ?: return null
        return (perKwh * packKwh * battery / 100).toInt()
    }

    /** What the car's range estimate would be on a full battery, one value a day. */
    fun fullRange(list: List<Reading>, zone: ZoneId): List<DayValue> = daily(list, zone) { r ->
        if (r.range != null && r.battery != null && r.battery >= 20) r.range * 100 / r.battery else null
    }
}
