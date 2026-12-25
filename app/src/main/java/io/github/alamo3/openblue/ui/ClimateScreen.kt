package io.github.alamo3.openblue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Switch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.Heating
import io.github.alamo3.openblue.api.SeatLevel

private const val MIN_MINUTES = 5
private const val MAX_MINUTES = 30

/**
 * Laid out like the official app's "Climate Start": one card with temperature, duration, the
 * heaters and the start button, then Cool-down and Warm-up modes and the schedule.
 */
@Composable
fun ClimateScreen(vm: MainViewModel, onBack: () -> Unit, onSchedule: () -> Unit = {}) {
    var seatsOpen by remember { mutableStateOf(false) }
    /** The quick mode being edited: false = cool-down, true = warm-up. */
    var editing by remember { mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshWeather() }

    val warm = editing
    when {
        warm != null -> {
            BackHandler { editing = null }
            PresetEditor(vm, warm, onDone = { editing = null })
        }
        seatsOpen -> {
            BackHandler { seatsOpen = false }
            SeatTemperatures(vm, vm.editor, { new -> vm.updateEditor { new } }, onDone = { seatsOpen = false })
        }
        else -> ClimateStart(vm, onBack, onSeats = { seatsOpen = true }, onEdit = { editing = it }, onSchedule = onSchedule)
    }
}

private fun splitCode(wheel: Boolean, rear: Boolean) = when {
    wheel && rear -> Heating.STEERING_REAR_MIRRORS.code
    wheel -> Heating.STEERING.code
    rear -> Heating.REAR_MIRRORS.code
    else -> Heating.OFF.code
}

/** The car's temperature steps, within what Hyundai USA accepts for US accounts. */
private fun temperatureSteps(vm: MainViewModel): List<Double> = vm.tempTable
    .filterNot { it.isLimit }
    .filter { !vm.isUs || (it.fahrenheit.toIntOrNull() ?: 70) in 62..82 }
    .mapNotNull { it.celsiusValue }.distinct().sorted()

private fun temperatureText(vm: MainViewModel, c: Double): String =
    if (vm.units.fahrenheit) io.github.alamo3.openblue.api.TempTables.fahrenheitFor(c, vm.tempTable) else ClimateSettings.fmt(c)

private fun wheelOn(vm: MainViewModel, s: ClimateSettings) =
    if (vm.caps.splitHeating) s.heating == Heating.STEERING.code || s.heating == Heating.STEERING_REAR_MIRRORS.code else s.heating != 0

private fun rearOn(vm: MainViewModel, s: ClimateSettings) =
    if (vm.caps.splitHeating) s.heating == Heating.REAR_MIRRORS.code || s.heating == Heating.STEERING_REAR_MIRRORS.code else s.heating != 0

private fun toggleWheel(vm: MainViewModel, s: ClimateSettings) = s.copy(
    heating = if (vm.caps.splitHeating) splitCode(!wheelOn(vm, s), rearOn(vm, s)) else if (s.heating != 0) 0 else Heating.ALL.code,
)

private fun toggleRear(vm: MainViewModel, s: ClimateSettings) = s.copy(
    heating = if (vm.caps.splitHeating) splitCode(wheelOn(vm, s), !rearOn(vm, s)) else if (s.heating != 0) 0 else Heating.ALL.code,
)

private fun seatsSummary(s: ClimateSettings): String {
    val heated = s.seats.count { SeatLevel.of(it).isHeat }
    val cooled = s.seats.count { SeatLevel.of(it).isCool }
    return listOfNotNull("$heated heated".takeIf { heated > 0 }, "$cooled cooled".takeIf { cooled > 0 }).joinToString(", ")
}

@Composable
private fun ClimateStart(vm: MainViewModel, onBack: () -> Unit, onSeats: () -> Unit, onEdit: (Boolean) -> Unit, onSchedule: () -> Unit) {
    val e = vm.editor
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val running = st?.climateOn == true
    val temps = temperatureSteps(vm)
    val units = vm.units
    var saving by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Climate", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 120.dp)) {
            if (running) Text(
                "Climate is on" + (st?.setTempC?.let { " at ${temperatureText(vm, it)} ${units.tempLabel}" } ?: ""),
                style = MaterialTheme.typography.bodyLarge,
                color = if (e.tempC >= 20) app.heat else app.cool,
                modifier = Modifier.padding(bottom = 10.dp),
            )

            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(scheme.surfaceContainer).padding(16.dp),
            ) {
                Stepper(
                    "Cooler", "Warmer",
                    onLess = { vm.updateEditor { s -> s.copy(tempC = temps.lastOrNull { it < s.tempC } ?: s.tempC) } },
                    onMore = { vm.updateEditor { s -> s.copy(tempC = temps.firstOrNull { it > s.tempC } ?: s.tempC) } },
                ) {
                    Text("${temperatureText(vm, e.tempC)}${units.tempLabel}", style = MaterialTheme.typography.displayMedium)
                }
                HorizontalDivider(color = app.hairline, modifier = Modifier.padding(vertical = 12.dp))
                Stepper(
                    "Shorter", "Longer",
                    onLess = { vm.updateEditor { it.copy(durationMin = (it.durationMin - 5).coerceAtLeast(MIN_MINUTES)) } },
                    onMore = { vm.updateEditor { it.copy(durationMin = (it.durationMin + 5).coerceAtMost(MAX_MINUTES)) } },
                ) {
                    Text("${e.durationMin} min", style = MaterialTheme.typography.titleMedium)
                    Text("Duration", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(symbol(R.drawable.ic_front_defrost), "Front defroster", e.defrost, Modifier.weight(1f)) { vm.updateEditor { it.copy(defrost = !it.defrost) } }
                    Tile(symbol(R.drawable.ic_mirror_defrost), "Rear & mirror defrosters", rearOn(vm, e), Modifier.weight(1f)) { vm.updateEditor { toggleRear(vm, it) } }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(symbol(R.drawable.ic_wheel_heat), "Steering wheel heating", wheelOn(vm, e), Modifier.weight(1f)) { vm.updateEditor { toggleWheel(vm, it) } }
                    Tile(
                        symbol(R.drawable.ic_seat_heat),
                        seatsSummary(e).ifEmpty { "Seat temperatures" }, seatsSummary(e).isNotEmpty(), Modifier.weight(1f), more = true, onClick = onSeats,
                    )
                }
                val note = vm.seatWarning()?.substringBefore(". ")?.let { "$it, check the seats" }
                    ?: vm.weather?.let { w ->
                        "${units.temp(w.tempC)} outside" + (if (vm.weatherNearPhone) " near you" else "") +
                            w.summary.takeIf { it.isNotBlank() }?.let { ", ${it.lowercase()}" }.orEmpty()
                    }
                if (note != null) Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (vm.seatWarning() != null) app.alert else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                )

                Spacer(Modifier.height(14.dp))
                BigButton(
                    if (running) "Stop Climate" else "Start Climate",
                    if (running) app.alert else scheme.primary,
                    if (running) Color.Black else scheme.onPrimary,
                    enabled = vm.canAct,
                ) { if (running) vm.stopClimate() else vm.startClimate() }
            }

            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModeCard(vm, vm.quickPreset(false), app.cool, Icons.Rounded.AcUnit, Modifier.weight(1f), onEdit = { onEdit(false) })
                ModeCard(vm, vm.quickPreset(true), app.heat, Icons.Rounded.WbSunny, Modifier.weight(1f), onEdit = { onEdit(true) })
            }

            LinkRow(Icons.Rounded.Schedule, "Climate Schedule", "Set a time to have your cabin ready", Modifier.padding(top = 14.dp), onSchedule)

            // Other presets
            Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("More presets", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { saving = true }) { Text("Save current") }
            }
            val presets = vm.serverPresets.map { it.settings to true } + vm.localPresets.map { it to false }
            presets.forEach { (p, fromServer) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleSmall)
                        Text(p.summary(units.fahrenheit), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    ActionPill("Start", enabled = vm.canAct) { vm.startClimate(p) }
                    IconButton(onClick = { vm.editPreset(p) }) { Icon(Icons.Rounded.Edit, contentDescription = "Load into controls") }
                    if (!fromServer) IconButton(onClick = { vm.deleteLocalPreset(p) }) { Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete") }
                }
            }
        }
    }

    if (saving) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { saving = false },
            title = { Text("Save preset") },
            text = {
                Column {
                    Text(e.summary(units.fahrenheit), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { vm.saveLocalPreset(name); saving = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { saving = false }) { Text("Cancel") } },
        )
    }
}

/** Edits Cool-down or Warm-up mode. Nothing is kept until Save. */
@Composable
internal fun PresetEditor(vm: MainViewModel, warm: Boolean, onDone: () -> Unit) {
    var p by remember { mutableStateOf(vm.quickPreset(warm)) }
    var seatsOpen by remember { mutableStateOf(false) }
    if (seatsOpen) {
        BackHandler { seatsOpen = false }
        SeatTemperatures(vm, p, { p = it }, onDone = { seatsOpen = false })
        return
    }
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val temps = temperatureSteps(vm)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Climate Preset", onDone)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp)) {
            OutlinedTextField(
                value = p.name, onValueChange = { p = p.copy(name = it) }, label = { Text("Preset name") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Text("Climate settings", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            @Composable
            fun Line(label: String, icon: Int? = null, control: @Composable () -> Unit) {
                HorizontalDivider(color = app.hairline)
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Icon(symbol(icon), contentDescription = null, modifier = Modifier.padding(end = 12.dp).size(24.dp))
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    control()
                }
            }
            @Composable
            fun Amount(value: String, onLess: () -> Unit, onMore: () -> Unit) {
                RoundStep(Icons.Rounded.Remove, "Less", onLess)
                Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.width(76.dp))
                RoundStep(Icons.Rounded.Add, "More", onMore)
            }
            Line("Temperature") {
                Amount(
                    "${temperatureText(vm, p.tempC)}${vm.units.tempLabel}",
                    { p = p.copy(tempC = temps.lastOrNull { it < p.tempC } ?: p.tempC) },
                    { p = p.copy(tempC = temps.firstOrNull { it > p.tempC } ?: p.tempC) },
                )
            }
            Line("Duration") {
                Amount(
                    "${p.durationMin} min",
                    { p = p.copy(durationMin = (p.durationMin - 5).coerceAtLeast(MIN_MINUTES)) },
                    { p = p.copy(durationMin = (p.durationMin + 5).coerceAtMost(MAX_MINUTES)) },
                )
            }
            Line("Front defroster", R.drawable.ic_front_defrost) { Switch(p.defrost, { p = p.copy(defrost = it) }) }
            Line("Rear & mirror defrosters", R.drawable.ic_mirror_defrost) { Switch(rearOn(vm, p), { p = toggleRear(vm, p) }) }
            Line("Steering wheel heater", R.drawable.ic_wheel_heat) { Switch(wheelOn(vm, p), { p = toggleWheel(vm, p) }) }
            HorizontalDivider(color = app.hairline)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { seatsOpen = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(symbol(R.drawable.ic_seat_heat), contentDescription = null, modifier = Modifier.padding(end = 12.dp).size(24.dp))
                Text("Seat temperatures", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(seatsSummary(p).ifEmpty { "Off" }, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(20.dp))
            BigButton("Save", scheme.primary, scheme.onPrimary) { vm.saveQuickPreset(warm, p); onDone() }
        }
    }
}

/**
 * The cabin from above: tap a seat to pick it, tap again for the next level, and choose Heat or
 * Cool on the switch below it (only what the car can do for that seat).
 */
@Composable
internal fun SeatTemperatures(
    vm: MainViewModel,
    settings: ClimateSettings,
    onChange: (ClimateSettings) -> Unit,
    onDone: () -> Unit,
    initial: Int? = null,
) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    var selected by remember { mutableStateOf(initial) }
    fun levels(seat: Int, cool: Boolean) = vm.caps.seatLevels(seat).filter { if (cool) it.isCool else it.isHeat }.sortedBy { it.bars }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Seat temperatures", onDone)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ActionPill("All off", primary = false) {
                selected = null
                onChange(settings.copy(driverSeat = 0, passengerSeat = 0, rearLeftSeat = 0, rearRightSeat = 0))
            }
            Spacer(Modifier.height(12.dp))
            val seat = selected
            CabinView(
                body = vm.carBody,
                seats = settings.seats.map { SeatLevel.of(it) },
                wheelHeated = wheelOn(vm, settings),
                defrost = settings.defrost,
                onSeat = { i ->
                    val now = SeatLevel.of(settings.seats[i])
                    val cool = now.isCool || levels(i, false).isEmpty()
                    val steps = levels(i, cool)
                    // The first tap on a lit seat only picks it; after that, taps step the level.
                    if (steps.isNotEmpty() && (selected == i || now == SeatLevel.OFF)) {
                        val next = steps.getOrNull(steps.indexOf(now) + 1) ?: SeatLevel.OFF
                        onChange(settings.withSeat(i, next.code))
                    }
                    selected = i
                },
                paint = vm.carPaint,
                modifier = Modifier.width(270.dp),
                selected = seat,
                canHeat = seat != null && levels(seat, false).isNotEmpty(),
                canCool = seat != null && levels(seat, true).isNotEmpty(),
                onMode = { cool ->
                    if (seat != null) {
                        val now = SeatLevel.of(settings.seats[seat])
                        val steps = levels(seat, cool)
                        val next = steps.firstOrNull { it.bars == now.bars } ?: steps.firstOrNull()
                        if (next != null) onChange(settings.withSeat(seat, next.code))
                    }
                },
            )
            Text(
                if (vm.caps.remoteSeats) "Tap a seat, then tap again to change the level" else "Bluelink can't heat or cool the seats on this car remotely",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 10.dp),
            )
            vm.seatWarning(settings)?.let {
                Text(it.substringBefore(". "), style = MaterialTheme.typography.bodySmall, color = app.alert)
            }
            Spacer(Modifier.height(8.dp))
            BigButton("Apply", scheme.primary, scheme.onPrimary, onClick = onDone)
        }
    }
}

/** The car's own dashboard symbols for its heaters. */
@Composable
private fun symbol(id: Int): ImageVector = ImageVector.vectorResource(id)

@Composable
internal fun BigButton(text: String, background: Color, content: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(CircleShape).background(if (enabled) background else background.copy(alpha = 0.4f))
            .pressable(enabled, onClick = onClick).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.titleMedium, color = content) }
}

@Composable
internal fun RoundStep(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 52.dp, height = 38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = description, modifier = Modifier.size(22.dp)) }
}

/** A value with − on its left and + on its right. */
@Composable
internal fun Stepper(
    less: String, more: String, onLess: () -> Unit, onMore: () -> Unit,
    lessIcon: ImageVector = Icons.Rounded.Remove, moreIcon: ImageVector = Icons.Rounded.Add, value: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundStep(lessIcon, less, onLess)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { value() }
        RoundStep(moreIcon, more, onMore)
    }
}

@Composable
internal fun Tile(
    icon: ImageVector, label: String, on: Boolean, modifier: Modifier, more: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (on) accent else scheme.onSurfaceVariant
    Box(
        modifier.clip(MaterialTheme.shapes.large)
            .background(if (on) accent.copy(alpha = 0.18f) else scheme.surfaceContainerHigh)
            .pressable(enabled, onLongClick, onClick).heightIn(min = 84.dp).padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) scheme.onSurface else tint, textAlign = TextAlign.Center)
        }
        if (more) Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = tint, modifier = Modifier.align(Alignment.CenterEnd).size(18.dp))
    }
}

/** Cool-down or Warm-up: its temperature in the mode's colour, what it switches on, and Start. */
@Composable
private fun ModeCard(vm: MainViewModel, p: ClimateSettings, tint: Color, icon: ImageVector, modifier: Modifier, onEdit: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.clip(MaterialTheme.shapes.extraLarge).background(tint.copy(alpha = 0.16f)).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Edit ${p.name}", onClick = onEdit).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ChevronRight, contentDescription = "Edit", modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text("${temperatureText(vm, p.tempC)}${vm.units.tempLabel}", style = MaterialTheme.typography.displaySmall, color = tint)
        Text("${p.durationMin} min", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        // What it switches on; the row keeps its height when that's nothing, so the cards line up.
        Row(
            Modifier.padding(vertical = 10.dp).height(24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val small = Modifier.size(20.dp)
            Icon(icon, contentDescription = null, tint = tint, modifier = small)
            if (p.defrost) Icon(symbol(R.drawable.ic_front_defrost), contentDescription = "Front defroster", tint = tint, modifier = small)
            if (rearOn(vm, p)) Icon(symbol(R.drawable.ic_mirror_defrost), contentDescription = "Rear and mirror defrosters", tint = tint, modifier = small)
            if (wheelOn(vm, p)) Icon(symbol(R.drawable.ic_wheel_heat), contentDescription = "Steering wheel heating", tint = tint, modifier = small)
            if (seatsSummary(p).isNotEmpty()) Icon(symbol(R.drawable.ic_seat_heat), contentDescription = "Seats", tint = tint, modifier = small)
        }
        Box(
            Modifier.fillMaxWidth().clip(CircleShape).background(scheme.surfaceContainerHighest)
                .pressable(vm.canAct, onClick = { vm.startClimate(p) }).padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Start", style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
internal fun LinkRow(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(scheme.surfaceContainer).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null)
    }
}
