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
import androidx.compose.material.icons.rounded.Build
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
        val app = AppTheme.colors
        val month = YearMonth.now(zone())
        val charged = vm.chargeLog.filter { YearMonth.from(java.time.Instant.ofEpochMilli(it.end).atZone(zone())) == month }.sumOf { it.kwh }
        val psi = st?.tirePsi?.filterNotNull().orEmpty()
        Spacer(Modifier.height(12.dp))
        ServiceCard(vm) { open(Route.Service) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DataCard(Icons.Rounded.EvStation, "Charging log", "%.0f kWh".format(charged),
                vm.chargeLog.filter { YearMonth.from(java.time.Instant.ofEpochMilli(it.end).atZone(zone())) == month }.mapNotNull { it.cost }
                    .takeIf { it.isNotEmpty() }?.sum()?.let { java.text.NumberFormat.getCurrencyInstance().format(it) + " this month" } ?: "charged this month", app.charge, Modifier.weight(1f)) { open(Route.ChargeLog) }
            DataCard(Icons.Rounded.Bolt, "Energy", vm.yourRange()?.let { vm.units.distanceText(it.toDouble(), "mi") } ?: "–", "your real range", app.cool, Modifier.weight(1f)) { open(Route.Energy) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DataCard(Icons.Rounded.BatteryFull, "Batteries", st?.battery?.let { "$it%" } ?: "–", st?.battery12v?.let { "12V at $it%" } ?: "charge and 12V", app.charge, Modifier.weight(1f)) { open(Route.Battery) }
            DataCard(
                Icons.Rounded.TireRepair, "Tires",
                if (psi.isEmpty()) "–" else if (psi.min() == psi.max()) "${psi.min()}" else "${psi.min()}–${psi.max()}",
                "psi", if (st?.tireWarning == true) app.heat else app.charge, Modifier.weight(1f),
            ) { open(Route.Tires) }
        }
        LinkRow(Icons.Rounded.Summarize, "Monthly report", "A PDF summary with charts", Modifier.padding(top = 14.dp)) { open(Route.Report) }
        LinkRow(Icons.Rounded.DirectionsCar, "Vehicle", "Doors, tires and everything the car reports", Modifier.padding(top = 10.dp)) { open(Route.Vehicle) }
    }
}

/** Service, which used to be its own tab: what's due next, tinted when it's soon or overdue. */
@Composable
private fun ServiceCard(vm: MainViewModel, onClick: () -> Unit) {
    val app = AppTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val next = remember(vm.odometerMiles) {
        runCatching {
            val data = io.github.alamo3.openblue.data.ServiceStore(context).load()
            io.github.alamo3.openblue.work.Maintenance.due(data, vm.odometerMiles, java.time.LocalDate.now()).firstOrNull()
        }.getOrNull()
    }
    val tint = when (next?.state) {
        io.github.alamo3.openblue.work.DueState.OVERDUE -> app.alert
        io.github.alamo3.openblue.work.DueState.SOON -> app.warn
        else -> null
    }
    val line = when {
        next == null -> "Schedule, records and the owner's manual"
        next.state == io.github.alamo3.openblue.work.DueState.OVERDUE -> "${next.job.title} is due now"
        else -> "Next: ${next.job.title} at %,d mi".format(next.miles)
    }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
            .background(tint?.copy(alpha = 0.16f) ?: MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Build, contentDescription = null, tint = tint ?: MaterialTheme.colorScheme.onSurface)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text("Service", style = MaterialTheme.typography.titleSmall)
            Text(line, style = MaterialTheme.typography.bodySmall, color = tint ?: MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null)
    }
}

@Composable
private fun DataCard(
    icon: ImageVector, title: String, value: String, note: String, tint: Color, modifier: Modifier, onClick: () -> Unit,
) {
    Column(
        modifier.clip(MaterialTheme.shapes.extraLarge).background(tint.copy(alpha = 0.16f)).clickable(onClick = onClick).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(12.dp))
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Text(value, style = MaterialTheme.typography.headlineMedium, color = tint, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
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
            Metric.LEVEL -> if (which == Which.V12) twelveVolt(v.toInt()) else "${v.toInt()}%"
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
