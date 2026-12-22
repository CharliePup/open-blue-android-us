package io.github.alamo3.openblue.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.api.DAY_NAMES
import io.github.alamo3.openblue.api.TimeOfDay
import io.github.alamo3.openblue.api.daysLabel
import io.github.alamo3.openblue.work.Departure
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

fun departureDays(days: Set<Int>) = if (days.isEmpty()) "Once" else daysLabel(days)

/** Climate that's ready when you leave: a time, the days, and which settings to use. */
@Composable
fun LeaveByScreen(vm: MainViewModel, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Leave by", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp)) {
            Text(
                "Your phone starts climate before you leave, so it needs to be on and online. The app doesn't have to be open.",
                style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
            )
            vm.departures.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider(color = AppTheme.colors.hairline, modifier = Modifier.padding(vertical = 8.dp))
                DepartureEditor(vm, d)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = { vm.saveDeparture(Departure(id = (vm.departures.maxOfOrNull { it.id } ?: 0) + 1, onlyHome = vm.home != null)) }) {
                Text(if (vm.departures.isEmpty()) "Add a departure" else "Add another")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DepartureEditor(vm: MainViewModel, d: Departure) {
    val scheme = MaterialTheme.colorScheme
    val time = TimeOfDay(d.hour, d.minute)
    val next = d.nextStart(ZonedDateTime.now())
    SettingSwitch(
        "Leave at ${time.label}",
        if (next != null) "Climate starts ${next.format(DateTimeFormatter.ofPattern("EEE h:mm a"))}" else "Off",
        d.on,
    ) { vm.saveDeparture(d.copy(on = it)) }
    if (d.on) {
        var picking by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Text("Leaving at", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = { picking = true }) { Text(time.label) }
        }
        if (picking) TimeDialog(time, { picking = false }) { vm.saveDeparture(d.copy(hour = it.hour, minute = it.minute)) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(vertical = 6.dp),
        ) {
            DAY_NAMES.forEachIndexed { i, name ->
                OptionPill(name, i in d.days, { vm.saveDeparture(d.copy(days = if (i in d.days) d.days - i else d.days + i)) })
            }
        }
        if (d.days.isEmpty()) Text("No days picked: it runs once.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        Text("Start climate", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(10, 15, 20, 30).forEach { m -> OptionPill("$m min", d.lead == m, { vm.saveDeparture(d.copy(lead = m)) }) }
        }
        Text("before you leave", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        val presets = vm.serverPresets.map { it.settings } + vm.localPresets
        Picker(
            label = "Settings",
            options = (listOf(null) + presets + listOfNotNull(d.settings)).distinct(),
            selected = d.settings,
            optionLabel = { it?.name?.ifBlank { "Preset" } ?: "Last used" },
            onSelect = { vm.saveDeparture(d.copy(settings = it)) },
            modifier = Modifier.fillMaxWidth(),
        )
        SettingSwitch(
            "Only when the car is at Home",
            if (vm.home == null) "Save your Home on the Location screen to use this" else "Goes by the car's last reported location",
            d.onlyHome && vm.home != null,
        ) { if (vm.home != null) vm.saveDeparture(d.copy(onlyHome = it)) }
    }
    TextButton(onClick = { vm.deleteDeparture(d.id) }) { Text("Delete", color = AppTheme.colors.alert) }
}
