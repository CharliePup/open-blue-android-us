package io.github.alamo3.openblue.work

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
        return MonthReport(month, miles, mine.size, mine.sumOf { it.kwh }, cost, efficiency, saved)
    }
}
