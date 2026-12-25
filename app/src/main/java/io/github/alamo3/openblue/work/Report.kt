package io.github.alamo3.openblue.work

import io.github.alamo3.openblue.api.EvTrip
import java.time.YearMonth
import java.time.ZoneId

/** One month's driving and charging, from the app's own records. */
data class MonthReport(
    val month: YearMonth,
    val miles: Double,
    val charges: Int,
    val kwh: Double,
    val cost: Double?,
    val milesPerKwh: Double?,
    /** What a gas car would have cost for the same miles, minus the charging cost. */
    val saved: Double?,
    /** Public charges whose total hasn't been typed in, so they aren't in [cost]. */
    val unpaid: Int = 0,
)

object Reports {
    fun month(
        month: YearMonth, history: List<Reading>, sessions: List<ChargeSession>, packKwh: Double,
        gasPrice: Double?, gasMpg: Double?, zone: ZoneId,
    ): MonthReport {
        fun inMonth(at: Long) = YearMonth.from(History.day(at, zone)) == month
        val miles = history.zipWithNext().filter { inMonth(it.second.at) }.sumOf { (a, b) ->
            if (a.odometer != null && b.odometer != null) (b.odometer - a.odometer).coerceAtLeast(0.0) else 0.0
        }
        val mine = sessions.filter { inMonth(it.end) }
        val costs = mine.mapNotNull { it.cost }
        val cost = if (costs.isEmpty()) null else costs.sum()
        val drives = History.drives(history, packKwh).filter { inMonth(it.at) }
        val efficiency = History.efficiency(drives)
        val saved = if (cost == null || gasPrice == null || gasMpg == null || gasMpg <= 0 || miles <= 0) null
        else miles / gasMpg * gasPrice - cost
        val unpaid = mine.count { it.place == ChargePlace.PUBLIC && it.paid == null }
        return MonthReport(month, miles, mine.size, mine.sumOf { it.kwh }, cost, efficiency, saved, unpaid)
    }
}

data class PlaceTotal(val place: ChargePlace, val kwh: Double, val cost: Double?)

/** Total paid over total energy, so a big charge counts for more than a top-up. */
fun publicAverage(charges: List<ChargeSession>): Double? {
    val paid = charges.filter { it.paidPerKwh != null }
    return if (paid.isEmpty()) null else paid.sumOf { it.paid ?: 0.0 } / paid.sumOf { it.kwh }
}

/** Everything the app recorded in one month, for the report screen and its PDF. Distances are in miles. */
data class MonthDetail(
    val summary: MonthReport,
    /** The month before, for comparison; null when nothing was recorded then. */
    val before: MonthReport?,
    /** Miles driven on each day of the month, zero where there was no driving. */
    val dailyMiles: List<Double>,
    /** kWh added on each day of the month. */
    val dailyKwh: List<Double>,
    val battery: List<DayValue>,
    val fullRange: List<DayValue>,
    val v12: List<DayValue>,
    /** Daily tire pressure, front left, front right, rear left, rear right. */
    val tires: List<List<DayValue>>,
    /** Battery percent lost while parked. */
    val parkedLoss: Int,
    /** Energy and cost at home, work and public chargers. */
    val places: List<PlaceTotal>,
    /** Average paid per kWh at public chargers, over the charges with a total. */
    val publicPerKwh: Double?,
    /** kWh by charger: Level 1, Level 2, DC fast, unknown. */
    val byLevel: List<Double>,
    /** Where the energy went, kWh, from Hyundai's drives: driving, climate, accessories, battery care. */
    val usage: List<Double>,
    val regenKwh: Double,
    val drives: Int,
    val startOdometer: Double?,
    val endOdometer: Double?,
)

fun Reports.detail(
    month: YearMonth, history: List<Reading>, sessions: List<ChargeSession>, trips: List<EvTrip>, packKwh: Double,
    gasPrice: Double?, gasMpg: Double?, zone: ZoneId,
): MonthDetail {
    fun summaryOf(m: YearMonth) = month(m, history, sessions, packKwh, gasPrice, gasMpg, zone)
    fun inMonth(at: Long) = YearMonth.from(History.day(at, zone)) == month
    val days = month.lengthOfMonth()
    val mine = history.filter { inMonth(it.at) }
    val charges = sessions.filter { inMonth(it.end) }
    val miles = DoubleArray(days)
    history.zipWithNext().filter { inMonth(it.second.at) }.forEach { (a, b) ->
        if (a.odometer != null && b.odometer != null) miles[History.day(b.at, zone).dayOfMonth - 1] += (b.odometer - a.odometer).coerceAtLeast(0.0)
    }
    val kwh = DoubleArray(days)
    charges.forEach { kwh[History.day(it.end, zone).dayOfMonth - 1] += it.kwh }
    val drivesOfMonth = trips.filter { it.start.startsWith(month.toString()) }
    val before = summaryOf(month.minusMonths(1)).takeIf { it.miles > 0 || it.charges > 0 }
    return MonthDetail(
        summary = summaryOf(month),
        before = before,
        dailyMiles = miles.toList(),
        dailyKwh = kwh.toList(),
        battery = History.daily(mine, zone) { it.battery?.toDouble() },
        fullRange = History.fullRange(mine, zone),
        v12 = History.daily(mine, zone) { it.v12?.toDouble() },
        tires = (0..3).map { i -> History.daily(mine, zone) { it.tires.getOrNull(i)?.toDouble() } },
        parkedLoss = History.drains(history).filter { inMonth(it.at) }.sumOf { it.battery },
        places = ChargePlace.entries.map { p ->
            val mine = charges.filter { it.place == p }
            PlaceTotal(p, mine.sumOf { it.kwh }, mine.mapNotNull { it.cost }.takeIf { it.isNotEmpty() }?.sum())
        },
        publicPerKwh = publicAverage(charges),
        byLevel = listOf(1, 2, 3, null).map { l -> charges.filter { it.level == l }.sumOf { it.kwh } },
        usage = listOf(
            drivesOfMonth.sumOf { it.driveWh }, drivesOfMonth.sumOf { it.climateWh },
            drivesOfMonth.sumOf { it.accessoriesWh }, drivesOfMonth.sumOf { it.batteryCareWh },
        ).map { it / 1000 },
        regenKwh = drivesOfMonth.sumOf { it.regenWh } / 1000,
        drives = drivesOfMonth.size,
        startOdometer = mine.firstNotNullOfOrNull { it.odometer },
        endOdometer = mine.lastOrNull { it.odometer != null }?.odometer,
    )
}
