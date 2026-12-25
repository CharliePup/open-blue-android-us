package io.github.alamo3.openblue.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.api.EvTrip
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private enum class Window(val label: String, val days: Long) { DAY("Day", 1), WEEK("7 days", 7), MONTH("30 days", 30), ALL("All", 100_000) }

private val PARTS = listOf("Driving" to Color(0xFF3EA6FF), "Climate" to Color(0xFF45D483), "Accessories" to Color(0xFFFFA24C), "Battery care" to Color(0xFFC77DFF))

private fun parts(t: List<EvTrip>) =
    listOf(t.sumOf { it.driveWh }, t.sumOf { it.climateWh }, t.sumOf { it.accessoriesWh }, t.sumOf { it.batteryCareWh })

private fun kwh(wh: Double) = "%.2f kWh".format(wh / 1000)

private fun day(t: EvTrip): LocalDate? = runCatching { LocalDate.parse(t.start.take(10)) }.getOrNull()

/** Where the energy went: totals, a ring by use, each day, and each drive. */
@Composable
fun EnergyScreen(vm: MainViewModel, onBack: () -> Unit, today: LocalDate = LocalDate.now(), startDay: Boolean = false) {
    var window by remember { mutableStateOf(if (startDay) Window.DAY else Window.MONTH) }
    var open by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.loadTrips() }
    var picked by remember { mutableStateOf(today) }
    val list = vm.trips.filter { t -> day(t)?.let { if (window == Window.DAY) it == picked else it > today.minusDays(window.days) } ?: false }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Page("Energy", onBack) {
        vm.yourRange()?.let { miles ->
            StatTile("Range from your own driving", "≈ ${vm.units.distanceText(miles.toDouble(), "mi")}", Modifier.fillMaxWidth())
            Text(
                "From how far you went on each percent of battery over the last 30 days, at the current level.",
                style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
        }
        if (vm.trips.isEmpty()) {
            Text(
                when {
                    vm.tripsLoading -> "Asking Hyundai for your drives…"
                    vm.isKia -> "Kia doesn't send trip energy to this app yet."
                    !vm.isUs -> "Trip energy is only available for US accounts."
                    else -> vm.tripsError ?: "Hyundai hasn't sent any drives for this car yet."
                },
                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            Chips(Window.entries, window, { it.label }) { window = it }
            if (window == Window.DAY) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { picked = picked.minusDays(1) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous day") }
                    Text(
                        picked.format(DateTimeFormatter.ofPattern("EEEE, MMM d")), style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { picked = picked.plusDays(1) }, enabled = picked < today) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next day") }
                }
                if (list.isEmpty()) Text("No drives reported for this day.", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(vertical = 8.dp))
            }
            val used = list.sumOf { it.totalWh }
            val miles = list.sumOf { it.miles ?: 0.0 }
            val measured = list.filter { it.miles != null }.sumOf { it.totalWh }
            Row(Modifier.fillMaxWidth()) {
                StatTile("Used", "%.1f kWh".format(used / 1000), Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                StatTile("Regained", "%.1f kWh".format(list.sumOf { it.regenWh } / 1000), Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                StatTile("mi/kWh", if (measured > 0) "%.1f".format(miles / (measured / 1000)) else "–", Modifier.weight(1f))
            }
            val split = parts(list)
            val whole = split.sum()
            if (whole > 0) {
                // Where the energy went, as one bar cut into parts: easier to compare from day to day than a ring.
                Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(14.dp).clip(androidx.compose.foundation.shape.CircleShape)) {
                        var from = 0f
                        split.forEachIndexed { i, v ->
                            val w = (v / whole).toFloat() * size.width
                            drawRect(PARTS[i].second, Offset(from, 0f), Size(w, size.height))
                            from += w
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        split.forEachIndexed { i, v ->
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(8.dp)) { Canvas(Modifier.size(8.dp)) { drawCircle(PARTS[i].second) } }
                                    Text(PARTS[i].first, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
                                }
                                Text("${(v / whole * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
            val days = list.groupBy { day(it)!! }.toSortedMap()
            if (days.size > 1) {
                BarChart(days.keys.map { it.format(DateTimeFormatter.ofPattern("MMM d")) }, days.values.map { g -> g.sumOf { it.totalWh } / 1000 }, { "%.1f kWh".format(it) })
            }
            if (list.isNotEmpty()) SectionTitle("Drives")
            list.take(60).forEach { t ->
                Surface(
                    onClick = { open = if (open == t.start) null else t.start },
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(day(t)!!.format(DateTimeFormatter.ofPattern("EEE, MMM d")) + " · " + t.start.drop(11).take(5), style = MaterialTheme.typography.titleMedium)
                                t.miles?.let { Text(vm.units.distanceText(it, "mi"), style = MaterialTheme.typography.bodyMedium, color = muted) }
                            }
                            Text(kwh(t.totalWh), style = MaterialTheme.typography.titleMedium)
                        }
                        if (open == t.start) {
                            Spacer(Modifier.height(8.dp))
                            parts(listOf(t)).forEachIndexed { i, v -> DetailRow(PARTS[i].first, kwh(v)) }
                            DetailRow("Regained braking", kwh(t.regenWh))
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = { vm.loadTrips() }, enabled = vm.isUs && !vm.isKia && !vm.tripsLoading, modifier = Modifier.padding(top = 12.dp)) {
            Text(if (vm.tripsLoading) "Loading…" else "Check for new drives")
        }
    }
}
