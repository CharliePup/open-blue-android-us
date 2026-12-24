package io.github.alamo3.openblue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.work.ChargeSession
import java.text.NumberFormat
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val PACKS = listOf(84.0, 77.4, 63.0, 58.0)

/** Every charge the app has noticed, a month at a time, with estimated energy and cost. */
@Composable
fun ChargeLogScreen(vm: MainViewModel, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var month by remember { mutableStateOf(YearMonth.now()) }
    var editing by remember { mutableStateOf<ChargeSession?>(null) }
    var pricing by remember { mutableStateOf<Boolean?>(null) }
    val zone = ZoneId.systemDefault()
    val sessions = vm.chargeLog.filter { YearMonth.from(Instant.ofEpochMilli(it.end).atZone(zone)) == month }.reversed()
    val money = remember { NumberFormat.getCurrencyInstance() }
    val prices = vm.chargePrices

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Charging log", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp)) {
            var months by remember { mutableStateOf<Int?>(6) }
            var showCost by remember { mutableStateOf(false) }
            val byMonth = vm.chargeLog.groupBy { YearMonth.from(Instant.ofEpochMilli(it.end).atZone(zone)) }
            val now = YearMonth.now()
            val count = months ?: (byMonth.keys.minOrNull()?.let { java.time.temporal.ChronoUnit.MONTHS.between(it, now).toInt() + 1 } ?: 1)
            val graphed = (count - 1 downTo 0).map { now.minusMonths(it.toLong()) }
            Chips(listOf(false, true), showCost, { if (it) "Estimated cost" else "Energy (kWh)" }) { showCost = it }
            Chips(listOf(6, 12, null), months, { it?.let { n -> "$n months" } ?: "All" }) { months = it }
            BarChart(
                graphed.map { it.format(DateTimeFormatter.ofPattern("MMM yyyy")) },
                graphed.map { m -> byMonth[m].orEmpty().sumOf { if (showCost) it.cost ?: 0.0 else it.kwh } },
                { if (showCost) money.format(it) else "%.0f kWh".format(it) },
                selected = graphed.indexOf(month).takeIf { it >= 0 },
                onSelect = { month = graphed[it] },
            )

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { month = month.minusMonths(1) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month") }
                Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconButton(onClick = { month = month.plusMonths(1) }, enabled = month < YearMonth.now()) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month") }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Total("Added", "%.0f kWh".format(sessions.sumOf { it.kwh }), Modifier.weight(1f))
                Total("Est. cost", sessions.mapNotNull { it.cost }.takeIf { it.isNotEmpty() }?.sum()?.let(money::format) ?: "–", Modifier.weight(1f))
                Total("Charges", "${sessions.size}", Modifier.weight(1f))
            }
            if (sessions.isEmpty()) {
                Text(
                    "Nothing logged this month. A charge shows up once the app has seen the battery level before and after it.",
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            if (sessions.isNotEmpty()) SectionTitle("Sessions")
            sessions.forEach { s ->
                androidx.compose.material3.Surface(
                    onClick = { editing = s }, shape = MaterialTheme.shapes.medium, color = scheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(Instant.ofEpochMilli(s.end).atZone(zone).format(DateTimeFormatter.ofPattern("EEE, MMM d · HH:mm")), style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOfNotNull(levelName(s.level), if (s.home) "Home" else "Public", "${s.from}% to ${s.to}%").joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("%.1f kWh".format(s.kwh), style = MaterialTheme.typography.titleMedium)
                            s.cost?.let { Text(money.format(it), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
                        }
                    }
                }
            }

            if (byMonth.isNotEmpty()) SectionTitle("Total by month")
            byMonth.keys.sortedDescending().take(24).forEach { m ->
                Row(Modifier.fillMaxWidth().clickable { month = m }.padding(vertical = 8.dp)) {
                    Text(m.format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text("%.0f kWh".format(byMonth.getValue(m).sumOf { it.kwh }), style = MaterialTheme.typography.titleSmall)
                }
            }

            SectionTitle("Prices")
            fun shown(p: Double?) = p?.let { "${money.currency?.symbol.orEmpty()}${"%.4f".format(it).trimEnd('0').trimEnd('.')} per kWh" } ?: "Not set. Tap to add it from your electric bill"
            ClickRow("Home electricity", shown(prices.home)) { pricing = true }
            ClickRow("Public charging", prices.away?.let { shown(it) } ?: "Not set") { pricing = false }
            Picker(
                label = "Battery size", options = PACKS, selected = prices.packKwh,
                optionLabel = { "${if (it % 1.0 == 0.0) it.toInt() else it} kWh" + if (it == 84.0) " (2025 and later, long range)" else if (it == 63.0) " (2025 and later, standard)" else "" },
                onSelect = { vm.changeChargePrices(prices.copy(packKwh = it)) }, modifier = Modifier.fillMaxWidth(),
            )
            SectionTitle("Keeping the log")
            SettingSwitch(
                "Check the car in the background",
                if (vm.isUs) "Every few hours, so charges are logged without opening the app. Doesn't wake the car."
                else "So charges are logged without opening the app. Doesn't wake the car.",
                vm.watchEnabled,
            ) { vm.changeWatch(it) }
            Text(
                "Estimates from the battery level the car reports. The charger level is worked out from charging speed; tap a session to correct it. Cost allows for energy lost while charging (about 11% on AC). " +
                    "Driving and charging between two reports can make a charge look smaller. Price changes apply to new charges.",
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    editing?.let { s ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit this charge") },
            text = {
                Column {
                    Text("Charger", style = MaterialTheme.typography.labelLarge)
                    Chips(listOf(1, 2, 3), s.level ?: 0, { levelName(it) }) { vm.changeChargeLevel(s, it); editing = null }
                    Text("Where it was (sets the price)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                    Chips(listOf(true, false), s.home, { if (it) "Home" else "Public" }) { vm.changeCharge(s, it); editing = null }
                }
            },
            confirmButton = { TextButton(onClick = { editing = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { vm.changeCharge(s, null); editing = null }) { Text("Delete", color = AppTheme.colors.alert) } },
        )
    }
    pricing?.let { home ->
        var text by remember(home) { mutableStateOf((if (home) prices.home else prices.away)?.toString().orEmpty()) }
        val value = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 && it < 100 }
        AlertDialog(
            onDismissRequest = { pricing = null },
            title = { Text(if (home) "Home electricity" else "Public charging") },
            text = {
                OutlinedTextField(
                    text, { text = it }, label = { Text("Price per kWh, e.g. 0.15") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.changeChargePrices(if (home) prices.copy(home = value) else prices.copy(away = value)); pricing = null },
                    enabled = value != null || text.isBlank(),
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pricing = null }) { Text("Cancel") } },
        )
    }
}

private fun levelName(level: Int?) = when (level) {
    1 -> "Level 1"
    2 -> "Level 2"
    3 -> "DC fast"
    else -> "Level unknown"
}

@Composable
private fun Total(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.large).padding(12.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}
