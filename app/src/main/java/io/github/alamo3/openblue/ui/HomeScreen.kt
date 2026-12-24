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
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshWeather() }

    PullToRefreshBox(isRefreshing = vm.refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 120.dp),
        ) {
            // Name and freshness
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(v?.nickname ?: "Your car", style = MaterialTheme.typography.headlineMedium)
                    Freshness(st?.updatedAt)
                    PlaceAndWeather(vm, onClick = { open(Route.Location) })
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).pressable(onClick = { open(Route.Settings) }),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Settings, contentDescription = "Settings") }
            }

            // Battery and range: a ring while charging, otherwise the figures and a bar.
            Spacer(Modifier.height(20.dp))
            if (st?.charging == true) {
                LiveCharge(st, st.range?.let { vm.units.distanceText(it.toDouble(), st.rangeUnit) })
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(st?.battery?.let { "$it%" } ?: "–", style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        st?.range?.let { vm.units.distanceText(it.toDouble(), st.rangeUnit) } ?: "",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    if (st?.charging == true) {
                        Icon(Icons.Rounded.Bolt, contentDescription = "Charging", tint = app.charge, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                BatteryBar(st?.battery, st?.charging == true, Modifier.fillMaxWidth())
            }
            vm.yourRange()?.let {
                Text(
                    "Your driving suggests ≈ ${vm.units.distanceText(it.toDouble(), "mi")}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).clickable { open(Route.Energy) },
                )
            }
            if (st != null && !st.charging && st.pluggedIn) {
                Text(
                    chargingLine(st),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (st.charging) app.charge else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            // The car, in 3D: doors, frunk and tailgate follow the status; airflow shows climate,
            // and the charging cable shows when it's plugged in.
            Car3D(st.toPose(vm.editor.tempC), Modifier.fillMaxWidth().height(240.dp), body = vm.carBody, paint = vm.carPaint)

            // One-tap controls, three to a row.
            val isEv = v?.fuelKindCode.equals("E", ignoreCase = true)
            val buttons = buildMap<HomeButton, @Composable () -> Unit> {
                put(HomeButton.LOCK) {
                    RoundControl(
                        icon = Icons.Rounded.Lock,
                        label = "Lock",
                        active = st?.locked == true,
                        tint = app.charge,
                        enabled = vm.canAct,
                        onClick = { vm.lock() },
                    )
                }
                put(HomeButton.CLIMATE) {
                    // Tap opens the climate screen; press and hold starts or stops with the last settings.
                    val climateOn = st?.climateOn == true
                    RoundControl(
                        icon = Icons.Rounded.Air,
                        label = if (climateOn) (st?.setTempC?.let { c -> "${vm.units.setPoint(c)}° on" } ?: "On") else "Climate",
                        active = climateOn,
                        tint = if ((st?.setTempC ?: vm.editor.tempC) >= 20) app.heat else app.cool,
                        onClick = { open(Route.Climate) },
                        onLongClick = { if (vm.canAct) { if (climateOn) vm.stopClimate() else vm.startClimate() } },
                    )
                }
                if (isEv && !vm.isUs) put(HomeButton.PORT) {
                    val portOpen = st?.chargePortOpen == true
                    RoundControl(
                        icon = Icons.Rounded.EvStation,
                        label = if (portOpen) "Port open" else "Charge port",
                        active = portOpen,
                        tint = app.charge,
                        enabled = vm.canAct,
                        onClick = { vm.chargePort(open = !portOpen) },
                    )
                }
                put(HomeButton.HORN) {
                    RoundControl(icon = Icons.Rounded.Campaign, label = "Horn & lights", enabled = vm.canAct, onClick = { hornDialog = true })
                }
                if (caps.hasSvm || vm.isUs) put(HomeButton.CAMERA) {
                    RoundControl(icon = Icons.Rounded.PhotoCamera, label = "Camera", onClick = { open(Route.Camera) })
                }
                put(HomeButton.FIND) {
                    RoundControl(icon = Icons.Rounded.NearMe, label = "Find my car", onClick = { open(Route.FindCar) })
                }
                put(HomeButton.WAKE) {
                    RoundControl(icon = Icons.Rounded.Sync, label = "Wake car", enabled = vm.canAct, onClick = { vm.wakeCar() })
                }
            }
            val unlock: @Composable () -> Unit = {
                RoundControl(
                    icon = Icons.Rounded.LockOpen,
                    label = "Unlock",
                    active = st?.locked == false,
                    tint = app.alert,
                    enabled = vm.canAct,
                    onClick = onUnlock,
                )
            }
            // Lock in Settings stands for the pair.
            val controls = vm.homeButtons.flatMap { b -> listOfNotNull(buttons[b], unlock.takeIf { b == HomeButton.LOCK }) }
            // Seven or eight go four to a row, a short last row spread out rather than leaving gaps.
            val perRow = if (controls.size > 6) 4 else 3
            controls.chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    row.forEach { c -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { c() } }
                    if (perRow == 3) repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }

            HomeTiles(vm, st, open)

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = app.hairline)
            Spacer(Modifier.height(8.dp))

            NavRow(
                Icons.Rounded.Place, "Location",
                vm.location?.let { l -> listOfNotNull(if (vm.carAtHome == true) "Home" else vm.place, "located ${relativeTime(java.util.Date(l.fetchedAt))}").joinToString(" · ").replaceFirstChar { it.uppercase() } }
                    ?: "Find your car on a map",
                onClick = { open(Route.Location) },
            )
            if (vm.showEngineSound) NavRow(
                Icons.Rounded.GraphicEq, "Engine sound",
                if (vm.sound.soundOn) "On · ${vm.sound.engineSound.label}" else "A virtual engine that follows the car",
                onClick = { open(Route.Sound) },
                iconTint = if (vm.sound.soundOn) AppTheme.colors.heat else MaterialTheme.colorScheme.onSurface,
            )
            NavRow(Icons.Rounded.DirectionsCar, "Vehicle", st?.let { vehicleLine(it) }, onClick = { open(Route.Vehicle) },
                iconTint = if (st != null && needsAttention(st)) app.alert else MaterialTheme.colorScheme.onSurface)
            NavRow(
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
            // Schedules use the Canadian service; for US accounts the screen could only show an error.
            if (!vm.isUs) NavRow(Icons.Rounded.Schedule, "Schedules", if (isEv) "Climate starts and a charging window" else "Climate starts", onClick = { open(Route.Schedules) })
            if (vm.brand.hasStore) {
                NavRow(Icons.Rounded.Storefront, "Bluelink Store", "Features on demand from Hyundai", onClick = { open(Route.Store) })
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

/** Where the car is and the weather there: "100 Queen St W, Toronto · 8° Cloudy". */
@Composable
private fun PlaceAndWeather(vm: MainViewModel, onClick: () -> Unit) {
    val w = vm.weather
    val place = if (vm.carAtHome == true) "Home" else vm.place ?: if (vm.location != null) "Car located" else null
    if (w == null && place == null) return
    val weather = w?.let { listOf(vm.units.temp(it.tempC), it.summary).filter { s -> s.isNotBlank() }.joinToString(" ") }
    Row(
        Modifier.padding(top = 4.dp).clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (place != null) Icons.Rounded.Place else Icons.Rounded.Thermostat, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            listOfNotNull(place, weather?.let { if (vm.weatherNearPhone && place == null) "$it near you" else it }).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/** At-a-glance tiles, two to a row; Settings chooses which. */
@Composable
private fun HomeTiles(vm: MainViewModel, st: CarStatus?, open: (Route) -> Unit) {
    val app = AppTheme.colors
    val zone = java.time.ZoneId.systemDefault()
    val plain = MaterialTheme.colorScheme.onSurface
    val orange = androidx.compose.ui.graphics.Color(0xFFFFA24C)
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
                StatTile(t.label, t.value, Modifier.weight(1f), t.color, t.icon, t.outline) { open(t.route) }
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
