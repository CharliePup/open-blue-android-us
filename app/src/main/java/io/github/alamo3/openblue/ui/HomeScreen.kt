package io.github.alamo3.openblue.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.MoreHoriz
import io.github.alamo3.openblue.CommandProgress
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel, open: (Route) -> Unit, onUnlock: () -> Unit) {
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val app = AppTheme.colors
    val v = vm.vehicle
    val caps = vm.caps
    var hornDialog by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshWeather() }

    PullToRefreshBox(isRefreshing = vm.refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 120.dp),
        ) {
            // The car on its stage, full width, with the battery number over it.
            HomeStage(vm, st, open)
            Column(Modifier.padding(horizontal = 20.dp)) {
            StatusChips(vm, st, open)

            val isEv = v?.fuelKindCode.equals("E", ignoreCase = true)
            // Four round controls: the first three you chose, then More for the rest.
            val busy = vm.progress?.takeIf { it.stage == CommandProgress.Stage.SENDING || it.stage == CommandProgress.Stage.WAITING }?.action
            val available = buildList {
                add(HomeButton.LOCK)
                add(HomeButton.CLIMATE)
                if (isEv && !vm.isUs) add(HomeButton.PORT)
                if (!vm.isKia) add(HomeButton.HORN)
                if (caps.hasSvm || (vm.isUs && !vm.isKia)) add(HomeButton.CAMERA)
                add(HomeButton.FIND)
                add(HomeButton.WAKE)
            }
            val chosen = vm.homeButtons.filter { it in available }
            val control: @Composable (HomeButton, Modifier) -> Unit = { b, m ->
                when (b) {
                    HomeButton.LOCK -> {
                        // One button: it shows the car's state and does the opposite. Unlock still asks who you are.
                        val locked = st?.locked == true
                        val known = st?.locked != null
                        RoundTile(
                            if (locked || !known) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            when { !known -> "Lock"; locked -> "Locked"; else -> "Unlocked" },
                            known, m, accent = if (locked) app.charge else app.warn, enabled = vm.canAct,
                            busy = busy == CommandProgress.Action.LOCK || busy == CommandProgress.Action.UNLOCK,
                            onClick = { if (locked) onUnlock() else vm.lock() },
                        )
                    }
                    HomeButton.CLIMATE -> {
                        // Tap opens the climate screen; press and hold starts or stops with the last settings.
                        val climateOn = st?.climateOn == true
                        RoundTile(
                            Icons.Rounded.Air, if (climateOn) (st?.setTempC?.let { c -> "${vm.units.setPoint(c)}° on" } ?: "On") else "Climate", climateOn, m,
                            accent = if ((st?.setTempC ?: vm.editor.tempC) >= 20) app.heat else app.cool,
                            busy = busy == CommandProgress.Action.CLIMATE_START || busy == CommandProgress.Action.CLIMATE_STOP,
                            onLongClick = { if (vm.canAct) { if (climateOn) vm.stopClimate() else vm.startClimate() } }, onClick = { open(Route.Climate) },
                        )
                    }
                    HomeButton.PORT -> {
                        val portOpen = st?.chargePortOpen == true
                        RoundTile(
                            Icons.Rounded.EvStation, if (portOpen) "Port open" else "Charge port", portOpen, m, accent = app.charge, enabled = vm.canAct,
                            busy = busy == CommandProgress.Action.PORT_OPEN || busy == CommandProgress.Action.PORT_CLOSE,
                            onClick = { vm.chargePort(open = !portOpen) },
                        )
                    }
                    HomeButton.HORN -> RoundTile(
                        Icons.Rounded.Campaign, "Horn & lights", false, m, enabled = vm.canAct,
                        busy = busy == CommandProgress.Action.HORN || busy == CommandProgress.Action.LIGHTS, onClick = { hornDialog = true },
                    )
                    HomeButton.CAMERA -> RoundTile(Icons.Rounded.PhotoCamera, "Camera", false, m, busy = busy == CommandProgress.Action.CAMERA, onClick = { open(Route.Camera) })
                    HomeButton.FIND -> RoundTile(Icons.Rounded.NearMe, "Find my car", false, m, onClick = { open(Route.FindCar) })
                    HomeButton.WAKE -> RoundTile(Icons.Rounded.Sync, "Wake car", false, m, enabled = vm.canAct, busy = busy == CommandProgress.Action.WAKE, onClick = { vm.wakeCar() })
                }
            }
            val onHome = if (chosen.size <= 4 && available.size <= 4) chosen else chosen.take(3)
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onHome.forEach { b -> control(b, Modifier.weight(1f)) }
                if (onHome.size < available.size) {
                    RoundTile(Icons.Rounded.MoreHoriz, "More", false, Modifier.weight(1f), onClick = { showMore = true })
                }
                repeat((4 - onHome.size - (if (onHome.size < available.size) 1 else 0)).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
            }
            if (showMore) ControlsSheet(
                available = available, chosen = chosen, control = control,
                // Keeps any choice this account can't show (like the charge port on US accounts) in the saved list.
                onArrange = { first -> vm.changeHomeButtons(listOf(first) + vm.homeButtons.filter { it != first }) },
                onDismiss = { showMore = false },
            )
            Spacer(Modifier.height(14.dp))

            HomeTiles(vm, st, open)

            Spacer(Modifier.height(4.dp))

            HomeLink(
                Icons.Rounded.Place, "Location",
                vm.location?.let { l -> listOfNotNull(if (vm.carAtHome == true) "Home" else vm.place, "located ${relativeTime(java.util.Date(l.fetchedAt))}").joinToString(" · ").replaceFirstChar { it.uppercase() } }
                    ?: "Find your car on a map",
                onClick = { open(Route.Location) },
            )
            if (vm.showEngineSound) HomeLink(
                Icons.Rounded.GraphicEq, "Engine sound",
                if (vm.sound.soundOn) "On · ${vm.sound.engineSound.label}" else "A virtual engine that follows the car",
                onClick = { open(Route.Sound) },
                iconTint = if (vm.sound.soundOn) AppTheme.colors.heat else MaterialTheme.colorScheme.onSurface,
            )
            HomeLink(Icons.Rounded.DirectionsCar, "Vehicle", st?.let { vehicleLine(it) }, onClick = { open(Route.Vehicle) },
                iconTint = if (st != null && needsAttention(st)) app.alert else MaterialTheme.colorScheme.onSurface)
            HomeLink(
                Icons.Rounded.Alarm, "Leave by",
                vm.departures.filter { it.on }.let { on ->
                    when (on.size) {
                        0 -> "Warm or cool the car before you go"
                        1 -> "${io.github.alamo3.openblue.api.TimeOfDay(on[0].hour, on[0].minute).label} · ${departureDays(on[0].days)}"
                        else -> "${on.size} departures"
                    }
                },
                onClick = { open(Route.LeaveBy) },
            )
            if (isEv) HomeLink(
                Icons.Rounded.Route, "Plan a trip",
                if (vm.isUs) "Range, charging stops and Google Maps" else "A route with charging stops",
                onClick = { open(Route.Trip) },
            )
            // Schedules use the Canadian service; for US accounts the screen could only show an error.
            if (!vm.isUs) HomeLink(Icons.Rounded.Schedule, "Schedules", if (isEv) "Climate starts and a charging window" else "Climate starts", onClick = { open(Route.Schedules) })
            if (vm.brand.hasStore) {
                HomeLink(Icons.Rounded.Storefront, "Bluelink Store", "Features on demand from Hyundai", onClick = { open(Route.Store) })
            }
            }
        }
    }

    if (hornDialog) {
        AlertDialog(
            onDismissRequest = { hornDialog = false },
            title = { Text("Horn and lights") },
            text = { Text("Flash the hazard lights to find the car, or sound the horn too.") },
            confirmButton = {
                TextButton(onClick = { hornDialog = false; vm.hornLights(horn = true) }) { Text("Horn and lights") }
            },
            dismissButton = {
                TextButton(onClick = { hornDialog = false; vm.hornLights(horn = false) }) { Text("Lights only") }
            },
        )
    }
}

fun limitsLine(st: CarStatus): String? =
    if (st.chargeLimitAc == null && st.chargeLimitDc == null) null
    else "AC ${st.chargeLimitAc ?: "–"}% · DC ${st.chargeLimitDc ?: "–"}%"

fun chargingLine(st: CarStatus): String = when {
    st.charging -> listOfNotNull(
        "Charging" + (st.chargeKw?.let { " at ${powerText(it)}" } ?: ""),
        st.chargeMinutesLeft?.let { "done in ${formatMinutes(it)}" },
    ).joinToString(", ")
    st.pluggedIn -> "Plugged in, not charging"
    else -> "Not plugged in"
}

fun needsAttention(st: CarStatus) =
    st.locked == false || st.openDoors.isNotEmpty() || st.openWindows.isNotEmpty() || st.trunkOpen || st.frunkOpen || st.tireWarning

fun vehicleLine(st: CarStatus): String {
    val issues = buildList {
        if (st.openDoors.isNotEmpty()) add(if (st.openDoors.size == 1) "a door is open" else "${st.openDoors.size} doors open")
        if (st.openWindows.isNotEmpty()) add("windows open")
        if (st.trunkOpen) add("trunk open")
        if (st.frunkOpen) add("frunk open")
        if (st.tireWarning) add("check tire pressure")
    }
    return if (issues.isEmpty()) "Everything closed" + (st.battery12v?.let { ", 12V at ${twelveVolt(it)}" } ?: "")
    else issues.joinToString(", ").replaceFirstChar { it.uppercase() }
}

/** At-a-glance tiles, two to a row; Settings chooses which. */
@Composable
private fun HomeTiles(vm: MainViewModel, st: CarStatus?, open: (Route) -> Unit) {
    val app = AppTheme.colors
    val zone = java.time.ZoneId.systemDefault()
    val plain = MaterialTheme.colorScheme.onSurface
    val orange = app.warn
    fun health(attention: Boolean) = if (attention) orange else app.charge
    androidx.compose.runtime.LaunchedEffect(vm.vehicle?.id) { vm.refreshTripsIfOld() }
    val tiles = vm.homeTiles.map { tile ->
        when (tile) {
            HomeTile.TIRES -> {
                val psi = st?.tirePsi?.filterNotNull().orEmpty()
                val low = st?.tireWarning == true || st?.tireLow?.any { it } == true
                val value = when {
                    psi.isEmpty() -> if (low) "Check tires" else if (st != null) "OK" else "–"
                    psi.min() == psi.max() -> "${psi.min()} psi"
                    else -> "${psi.min()}–${psi.max()} psi"
                }
                TileData(tile.label, value, if (low) orange else plain, Route.Tires, TireIcon, st?.let { health(low) })
            }
            HomeTile.BATTERY_12V -> {
                val level = st?.battery12v
                val low = level != null && level < 60
                TileData(tile.label, level?.let { twelveVolt(it) } ?: "–", if (low) orange else plain, Route.Battery, Icons.Rounded.BatteryStd, level?.let { health(low) })
            }
            HomeTile.TODAY -> {
                val today = java.time.LocalDate.now(zone)
                val pack = vm.chargePrices.packKwh
                // Hyundai's drives for today when it has them, else worked out from battery levels.
                val reported = vm.trips.filter { it.start.take(10) == today.toString() }
                val kwh = if (reported.isNotEmpty()) reported.sumOf { it.totalWh } / 1000 else
                    io.github.alamo3.openblue.work.History.drives(vm.history, pack).filter { io.github.alamo3.openblue.work.History.day(it.at, zone) == today }.sumOf { it.kwh } +
                        io.github.alamo3.openblue.work.History.drains(vm.history).filter { io.github.alamo3.openblue.work.History.day(it.at, zone) == today }.sumOf { it.battery * pack / 100 }
                TileData(tile.label, "%.1f kWh".format(kwh), plain, Route.Energy, Icons.Rounded.Bolt)
            }
            HomeTile.CHARGED -> {
                val month = java.time.YearMonth.now(zone)
                val kwh = vm.chargeLog.filter { java.time.YearMonth.from(java.time.Instant.ofEpochMilli(it.end).atZone(zone)) == month }.sumOf { it.kwh }
                val name = month.format(java.time.format.DateTimeFormatter.ofPattern("MMM"))
                TileData("Charged in $name", "%.0f kWh".format(kwh), plain, Route.ChargeLog, Icons.Rounded.EvStation)
            }
        }
    }
    tiles.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            row.forEachIndexed { i, t ->
                if (i > 0) Spacer(Modifier.width(10.dp))
                HomeCard(t, Modifier.weight(1f)) { open(t.route) }
            }
            if (row.size == 1) { Spacer(Modifier.width(10.dp)); Spacer(Modifier.weight(1f)) }
        }
    }
}

private class TileData(
    val label: String,
    val value: String,
    val color: androidx.compose.ui.graphics.Color,
    val route: Route,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val outline: androidx.compose.ui.graphics.Color? = null,
)

@Composable
private fun HomeCard(t: TileData, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint = t.outline
    Column(
        modifier.clip(MaterialTheme.shapes.extraLarge).background(tint?.copy(alpha = 0.16f) ?: scheme.surfaceContainer)
            .clickable(onClick = onClick).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(t.icon, contentDescription = null, tint = tint ?: scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(t.value, style = if (t.value.length > 10) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, color = tint ?: scheme.onSurface, maxLines = 1)
        }
    }
}

@Composable
private fun HomeLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String?, onClick: () -> Unit,
    iconTint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(MaterialTheme.shapes.extraLarge).background(scheme.surfaceContainer)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = iconTint)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null)
    }
}

/** Six hours: checks run every three, so a report older than two of them is worth pointing out. */
private const val STALE_MS = 6 * 3600_000L

/**
 * Home's stage: the 3D car full width on a dark floor, lit from below by a soft glow in the paint's
 * colour (green while charging, warm or cool while climate runs). The name, settings and battery
 * figures have their own space above the car, so they never cover it.
 */
@Composable
private fun HomeStage(vm: MainViewModel, st: CarStatus?, open: (Route) -> Unit) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val glow = when {
        st?.charging == true -> app.charge
        st?.climateOn == true -> if ((st?.setTempC ?: vm.editor.tempC) >= 20) app.heat else app.cool
        else -> androidx.compose.ui.graphics.Color(vm.carPaint.swatch)
    }
    val glowColor by androidx.compose.animation.animateColorAsState(glow, androidx.compose.animation.core.tween(700), label = "stageGlow")
    Column(
        Modifier
            .fillMaxWidth()
            .background(app.stage)
            .drawBehind {
                drawRect(
                    androidx.compose.ui.graphics.Brush.radialGradient(
                        listOf(glowColor.copy(alpha = if (dark) 0.34f else 0.24f), androidx.compose.ui.graphics.Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(size.width / 2, size.height * 0.68f),
                        radius = size.width * 0.75f,
                    ),
                )
                // Fade into the page under the stage, so it has no hard bottom edge.
                drawRect(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(androidx.compose.ui.graphics.Color.Transparent, scheme.background),
                        startY = size.height * 0.86f, endY = size.height,
                    ),
                )
            },
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(vm.vehicle?.nickname ?: "Your car", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(scheme.surfaceContainerHigh.copy(alpha = 0.7f)).pressable(onClick = { open(Route.Settings) }),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Settings, contentDescription = "Settings") }
        }

        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalAlignment = Alignment.Bottom) {
            Text(st?.battery?.toString() ?: "–", style = HeroNumber)
            if (st?.battery != null) Text(
                "%", style = MaterialTheme.typography.displaySmall, color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, bottom = 10.dp),
            )
            Column(Modifier.weight(1f).padding(start = 16.dp, bottom = 14.dp), horizontalAlignment = Alignment.End) {
                val range = st?.range?.let { vm.units.distanceText(it.toDouble(), st.rangeUnit) }
                if (st?.charging == true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = app.charge, modifier = Modifier.size(18.dp))
                        Text(chargingLine(st).removePrefix("Charging "), style = MaterialTheme.typography.titleSmall, color = app.charge, textAlign = TextAlign.End)
                    }
                    if (range != null) Text(range, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                } else {
                    if (range != null) Text("$range of range", style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
                    if (st != null && st.pluggedIn) Text(chargingLine(st), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.End)
                }
                vm.yourRange()?.let {
                    Text(
                        "Your driving suggests ≈ ${vm.units.distanceText(it.toDouble(), "mi")}",
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.End,
                        modifier = Modifier.padding(top = 2.dp).clip(MaterialTheme.shapes.small).clickable { open(Route.Energy) },
                    )
                }
            }
        }

        // The car, in 3D: doors, frunk and tailgate follow the status; airflow shows climate,
        // and the charging cable shows when it's plugged in.
        Car3D(
            st.toPose(vm.editor.tempC),
            Modifier.fillMaxWidth().height(250.dp),
            body = vm.carBody, paint = vm.carPaint,
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** One row of what you'd check first: locked, where and the weather, how fresh the report is, and anything open. */
@Composable
private fun StatusChips(vm: MainViewModel, st: CarStatus?, open: (Route) -> Unit) {
    val app = AppTheme.colors
    val w = vm.weather
    val place = if (vm.carAtHome == true) "Home" else vm.place ?: if (vm.location != null) "Car located" else null
    val weather = w?.let { listOf(vm.units.temp(it.tempC), it.summary).filter { s -> s.isNotBlank() }.joinToString(" ") }
    val stale = st?.updatedAt?.let { System.currentTimeMillis() - it.time > STALE_MS } ?: true
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (st != null && st.locked != null) {
            val locked = st.locked == true
            StatusChip(if (locked) "Locked" else "Unlocked", if (locked) app.charge else app.warn, dot = true) { open(Route.Vehicle) }
        }
        if (st != null && needsAttention(st) && st.locked != false) {
            StatusChip(vehicleLine(st), app.warn, icon = Icons.Rounded.DirectionsCar) { open(Route.Vehicle) }
        }
        val where = listOfNotNull(place, weather?.let { if (vm.weatherNearPhone && place == null) "$it near you" else it }).joinToString(" · ")
        if (where.isNotEmpty()) StatusChip(where, null, icon = if (place != null) Icons.Rounded.Place else Icons.Rounded.Thermostat) { open(Route.Location) }
        StatusChip(relativeTime(st?.updatedAt).replaceFirstChar { it.uppercase() }, if (stale) app.warn else null) { vm.refresh() }
    }
}

@Composable
private fun StatusChip(
    text: String, tint: androidx.compose.ui.graphics.Color?, dot: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.clip(CircleShape).background(tint?.copy(alpha = 0.14f) ?: scheme.surfaceContainer)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot) Box(Modifier.size(8.dp).clip(CircleShape).background(tint ?: scheme.onSurfaceVariant))
        if (icon != null) Icon(icon, contentDescription = null, tint = tint ?: scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        if (dot || icon != null) Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = tint ?: scheme.onSurface, maxLines = 1)
    }
}

/**
 * A round control with its label under it. While its command is on the way to the car, a ring
 * runs round it; [on] fills it with [accent] (locked, climate running, port open).
 */
@Composable
private fun RoundTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, modifier: Modifier,
    accent: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true, busy: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bg by androidx.compose.animation.animateColorAsState(if (on) accent.copy(alpha = 0.18f) else scheme.surfaceContainerHigh, androidx.compose.animation.core.tween(240), label = "tileBg")
    val fg by androidx.compose.animation.animateColorAsState(if (on) accent else scheme.onSurface, androidx.compose.animation.core.tween(240), label = "tileFg")
    // The ring only animates while a command is on its way, so idle buttons cost nothing.
    val angle = if (busy) {
        val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "busy")
        spin.animateFloat(
            0f, 360f,
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing)),
            label = "busyAngle",
        ).value
    } else 0f
    // On (locked, climate running), the circle springs into a rounded square; it stays round while busy so the ring fits.
    val corner by androidx.compose.animation.core.animateDpAsState(if (on && !busy) 20.dp else 32.dp, MORPH, label = "tileCorner")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(corner)).background(bg).pressable(enabled, onLongClick, onClick)
                .drawBehind {
                    val stroke = 3.dp.toPx()
                    if (busy) drawArc(
                        accent, angle - 90f, 100f, false,
                        topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                    ) else if (on) {
                        val inset = 0.75.dp.toPx()
                        drawRoundRect(
                            accent.copy(alpha = 0.45f), topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                            size = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner.toPx() - inset),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.AnimatedContent(
                icon,
                transitionSpec = {
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.scaleIn(ICON_POP, 0.6f)) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                },
                label = "tileIcon",
            ) { i -> Icon(i, contentDescription = null, tint = if (enabled) fg else scheme.onSurfaceVariant, modifier = Modifier.size(26.dp)) }
        }
        Text(
            label, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            color = if (on) scheme.onSurface else scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * Every control in one sheet. Arrange mode: tap one to put it first; the first three show on Home.
 * Settings > Appearance > Home buttons still lists the same choices.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlsSheet(
    available: List<HomeButton>, chosen: List<HomeButton>, control: @Composable (HomeButton, Modifier) -> Unit,
    onArrange: (HomeButton) -> Unit, onDismiss: () -> Unit,
) {
    var arranging by remember { mutableStateOf(false) }
    val ordered = chosen + available.filter { it !in chosen }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AppTheme.colors.sheet) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Controls", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { arranging = !arranging }) { Text(if (arranging) "Done" else "Arrange") }
            }
            if (arranging) Text(
                "Tap a control to put it first. The first three show on Home.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            ordered.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { b ->
                        if (arranging) {
                            val place = ordered.indexOf(b)
                            Box(Modifier.weight(1f)) {
                                Column(
                                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                        .clickable { onArrange(b) }
                                        .padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(if (place < 3) "On Home" else " ", style = MaterialTheme.typography.labelSmall, color = AppTheme.colors.charge)
                                    Text(b.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                            }
                        } else control(b, Modifier.weight(1f))
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
