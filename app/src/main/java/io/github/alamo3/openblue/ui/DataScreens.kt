package io.github.alamo3.openblue.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Route as RouteIcon
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.TireRepair
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.work.History
import io.github.alamo3.openblue.work.Reading
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val KM_PER_MILE = 1.609344

/** A screen with the usual header and a scrolling column. */
@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title, onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 96.dp), content = content)
    }
}

/** The Data tab: everything the app has recorded. */
@Composable
fun DataScreen(vm: MainViewModel, onBack: () -> Unit, open: (Route) -> Unit) {
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    Page("Data", onBack) {
        Freshness(st?.updatedAt)
        NavRow(Icons.Rounded.EvStation, "Charging log", "Energy and cost by month", onClick = { open(Route.ChargeLog) })
        NavRow(Icons.Rounded.Bolt, "Energy", "Each drive's use, and your real range", onClick = { open(Route.Energy) })
        NavRow(Icons.Rounded.BatteryFull, "Batteries", "Charge, range, 12V and what's lost while parked", onClick = { open(Route.Battery) })
        NavRow(Icons.Rounded.RouteIcon, "Driving", "Miles, efficiency and range trend", onClick = { open(Route.Driving) })
        NavRow(Icons.Rounded.TireRepair, "Tires", "Pressure over time", onClick = { open(Route.Tires) })
        NavRow(Icons.Rounded.Summarize, "Monthly report", "A PDF summary with charts", onClick = { open(Route.Report) })
        NavRow(Icons.Rounded.DirectionsCar, "Vehicle", "Doors, tires and everything the car reports", onClick = { open(Route.Vehicle) })
    }
}

private fun zone() = ZoneId.systemDefault()

private fun within(list: List<Reading>, span: Span): List<Reading> {
    val days = span.days ?: return list
    val from = System.currentTimeMillis() - days * 24 * 3600_000L
    return list.filter { it.at >= from }
}

private enum class Which(val label: String) { HV("High voltage"), V12("12V") }
private enum class Metric(val label: String) { LEVEL("Charge level"), RANGE("Range"), SPEED("Charging speed") }

@Composable
fun BatteryScreen(vm: MainViewModel, onBack: () -> Unit) {
    var which by remember { mutableStateOf(Which.HV) }
    var metric by remember { mutableStateOf(Metric.LEVEL) }
    var span by remember { mutableStateOf(Span.MONTH) }
    val list = within(vm.history, span)
    val km = !vm.units.miles
    val shown = if (which == Which.V12) Metric.LEVEL else metric
    val value: (Reading) -> Double? = { r ->
        when {
            which == Which.V12 -> r.v12?.toDouble()
            shown == Metric.LEVEL -> r.battery?.toDouble()
            shown == Metric.RANGE -> r.range?.let { if (km) it * KM_PER_MILE else it }
            else -> r.kw
        }
    }
    val format: (Double) -> String = { v ->
        when (shown) {
            Metric.LEVEL -> "${v.toInt()}%"
            Metric.RANGE -> "${v.toInt()} ${if (km) "km" else "mi"}"
            Metric.SPEED -> powerText(v)
        }
    }
    val points = list.mapNotNull { r -> value(r)?.let { History.day(r.at, zone()) to it } }
    // One point a day keeps long spans readable: the last report, or the fastest charging seen.
    val daily = points.groupBy({ it.first }, { it.second }).toSortedMap().map { (d, v) -> d to if (shown == Metric.SPEED) v.max() else v.last() }

    Page("Batteries", onBack) {
        Chips(Which.entries, which, { it.label }) { which = it }
        if (which == Which.HV) Chips(Metric.entries, metric, { it.label }) { metric = it }
        Chips(Span.entries, span, { it.label }) { span = it }
        LineChart(listOf("" to daily), format)
        if (points.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
            StatTile("Latest", format(points.last().second), Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            StatTile("Lowest", format(points.minOf { it.second }), Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            StatTile("Highest", format(points.maxOf { it.second }), Modifier.weight(1f))
        }
        if (which == Which.V12) Text(
            "The car reports the 12V battery as a percentage only, not volts.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
        )

        SectionTitle("Lost while parked")
        val drains = History.drains(list)
        val byDay = drains.groupBy { History.day(it.at, zone()) }.toSortedMap()
        val lost = byDay.values.map { d -> d.sumOf { (if (which == Which.HV) it.battery else it.v12) }.toDouble() }
        BarChart(byDay.keys.map { it.format(DateTimeFormatter.ofPattern("MMM d")) }, lost, { "${it.toInt()}%" })
        val hours = drains.sumOf { it.hours }
        if (hours >= 24) Text(
            "About %.1f%% a day over this time.".format(lost.sum() / (hours / 24)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Counted between reports where the car didn't move or charge. The car rounds to whole percent, so short stretches are rough.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private enum class Bucket(val label: String) { DAY("By day"), WEEK("By week"), MONTH("By month") }
private enum class DriveMetric(val label: String) { EFFICIENCY("Efficiency"), DISTANCE("Distance"), ENERGY("Energy used") }

@Composable
fun DrivingScreen(vm: MainViewModel, onBack: () -> Unit) {
    var bucket by remember { mutableStateOf(Bucket.DAY) }
    var metric by remember { mutableStateOf(DriveMetric.EFFICIENCY) }
    var span by remember { mutableStateOf(Span.QUARTER) }
    val km = !vm.units.miles
    val factor = if (km) KM_PER_MILE else 1.0
    val unit = if (km) "km" else "mi"
    val list = within(vm.history, span)
    val drives = History.drives(list, vm.chargePrices.packKwh)
    fun key(d: LocalDate): LocalDate = when (bucket) {
        Bucket.DAY -> d
        Bucket.WEEK -> d.minusDays((d.dayOfWeek.value % 7).toLong())
        Bucket.MONTH -> d.withDayOfMonth(1)
    }
    val groups = drives.groupBy { key(History.day(it.at, zone())) }.toSortedMap()
    val labels = groups.keys.map {
        it.format(DateTimeFormatter.ofPattern(when (bucket) { Bucket.DAY -> "MMM d"; Bucket.WEEK -> "'Week of' MMM d"; Bucket.MONTH -> "MMM yyyy" }))
    }
    val values = groups.values.map { g ->
        val miles = g.sumOf { it.miles }
        val kwh = g.sumOf { it.kwh }
        when (metric) {
            DriveMetric.EFFICIENCY -> if (kwh > 0) miles * factor / kwh else 0.0
            DriveMetric.DISTANCE -> miles * factor
            DriveMetric.ENERGY -> kwh
        }
    }
    val format: (Double) -> String = {
        when (metric) {
            DriveMetric.EFFICIENCY -> "%.1f %s/kWh".format(it, unit)
            DriveMetric.DISTANCE -> "${it.toInt()} $unit"
            DriveMetric.ENERGY -> "%.0f kWh".format(it)
        }
    }
    Page("Driving", onBack) {
        Chips(DriveMetric.entries, metric, { it.label }) { metric = it }
        Chips(Bucket.entries, bucket, { it.label }) { bucket = it }
        Chips(Span.entries, span, { it.label }) { span = it }
        BarChart(labels, values, format)
        Row(Modifier.fillMaxWidth()) {
            StatTile("Distance", "${(drives.sumOf { it.miles } * factor).toInt()} $unit", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            StatTile("Efficiency", History.efficiency(drives)?.let { "%.1f %s/kWh".format(it * factor, unit) } ?: "–", Modifier.weight(1f))
        }
        SectionTitle("Range on a full battery")
        LineChart(listOf("" to History.fullRange(list, zone()).map { it.day to it.value * factor }), { "${it.toInt()} $unit" })
        Text(
            "Estimates from the battery level and odometer. The range figure is the car's own guess scaled to 100%, so it moves with weather and driving style.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val WHEELS = listOf("Front left", "Front right", "Rear left", "Rear right")

@Composable
fun TiresScreen(vm: MainViewModel, onBack: () -> Unit) {
    var wheel by remember { mutableStateOf(-1) }
    var span by remember { mutableStateOf(Span.MONTH) }
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val list = within(vm.history, span)
    val colors = seriesColors()
    val picked = if (wheel < 0) WHEELS.indices.toList() else listOf(wheel)
    Page("Tires", onBack) {
        Freshness(st?.updatedAt)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            WHEELS.forEachIndexed { i, _ ->
                if (i > 0) Spacer(Modifier.width(8.dp))
                StatTile(
                    listOf("FL", "FR", "RL", "RR")[i], st?.tirePsi?.getOrNull(i)?.toString() ?: "–", Modifier.weight(1f),
                    if (st?.tireLow?.getOrNull(i) == true) AppTheme.colors.alert else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Chips(listOf(-1, 0, 1, 2, 3), wheel, { if (it < 0) "All" else WHEELS[it] }) { wheel = it }
        Chips(Span.entries, span, { it.label }) { span = it }
        LineChart(
            picked.map { i -> listOf("FL", "FR", "RL", "RR")[i] to History.daily(list, zone()) { it.tires.getOrNull(i)?.toDouble() }.map { it.day to it.value } },
            { "${it.toInt()} psi" },
            colors = picked.map { colors[it] },
        )
        Text(
            "Pressure drops roughly 1 psi for every 10°F the air cools.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
