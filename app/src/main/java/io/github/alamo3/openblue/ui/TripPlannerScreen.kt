package io.github.alamo3.openblue.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachMoney
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Terrain
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.TripModel
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.TripMath
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The US trip planner: start and destination, the charge to keep, which chargers to use, then
 * the route with its battery graph and a button that hands it to Google Maps.
 */
@Composable
fun TripPlannerScreen(vm: MainViewModel, onBack: () -> Unit, onChargers: () -> Unit) {
    val trip = vm.planner
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var finding by remember { mutableStateOf<Job?>(null) }

    fun findMe() {
        finding?.cancel()
        finding = scope.launch {
            val fix = if (Finder.allowed(context)) withTimeoutOrNull(12_000) { Finder.location(context).first() } else null
            if (fix != null) {
                trip.here = fix.latitude to fix.longitude
                trip.hereIsCar = false
            } else {
                vm.location?.let { trip.here = it.lat to it.lon; trip.hereIsCar = true }
            }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { findMe() }
    LaunchedEffect(Unit) {
        vm.clearPlaces()
        if (Finder.allowed(context)) findMe()
        else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    // The car's position stands in until the phone has one.
    LaunchedEffect(vm.location) {
        if (trip.here == null) vm.location?.let { trip.here = it.lat to it.lon; trip.hereIsCar = true }
    }

    val plan = trip.plan
    val live by io.github.alamo3.openblue.work.LiveTripState.trip.collectAsState()
    fun goBack() {
        when {
            trip.editingFavorites -> trip.editingFavorites = false
            plan != null -> trip.edit()
            trip.choosing -> { trip.edit(); trip.choosing = false }
            else -> onBack()
        }
    }
    androidx.activity.compose.BackHandler(enabled = live == null && (plan != null || trip.choosing || trip.editingFavorites)) { goBack() }
    val step = if (live != null) 4 else if (trip.editingFavorites) 3 else if (plan != null) 2 else if (trip.choosing) 1 else 0

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(listOf("Plan a trip", "All options", "Your trip", "Favorite food", "On the road")[step], onBack = { if (live != null) onBack() else goBack() })
        Column(
            Modifier.fillMaxSize().verticalScroll(androidx.compose.runtime.key(step) { rememberScrollState() }).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 120.dp),
        ) {
            val driving = live
            when {
                driving != null -> TripDriveScreen(vm, driving)
                trip.editingFavorites -> Favorites(trip)
                plan != null -> TripResult(vm, trip, plan, onChargers)
                trip.choosing -> TripOptions(vm, trip)
                else -> TripForm(vm, trip, ::findMe)
            }
        }
    }
}

@Composable
private fun TripCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        content = content,
    )
}

@Composable
private fun Small(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines: Int = Int.MAX_VALUE) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color, maxLines = maxLines)
}

@Composable
private fun Marker(start: Boolean, color: Color = MaterialTheme.colorScheme.onSurface) {
    Box(Modifier.size(11.dp).clip(if (start) CircleShape else RoundedCornerShape(3.dp)).background(color))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripForm(vm: MainViewModel, trip: TripModel, findMe: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val app = AppTheme.colors
    val focus = LocalFocusManager.current
    /** Which place is being searched for: 0 none, 1 start, 2 destination, 9 a new stop on the way, 10 and up a stop on the way. */
    var editing by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }

    fun pick(p: MainViewModel.Place) {
        if (editing >= 9) trip.chooseVia(p, if (editing == 9) trip.via.size else editing - 10)
        else trip.choose(p, isStart = editing == 1)
        editing = 0
        query = ""
        vm.clearPlaces()
        trip.suggest("")
    }
    fun open(end: Int) {
        editing = if (editing == end) 0 else end
        query = ""
        vm.clearPlaces()
        trip.suggest("")
    }

    val here = when {
        trip.here == null -> "Finding you…"
        trip.hereIsCar -> "Where the car is"
        else -> "Current location"
    }
    TripCard {
        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                listOf(1, 0, 2).forEach { end ->
                    if (end == 0) {
                        trip.via.forEachIndexed { i, v ->
                            Row(Modifier.fillMaxWidth().clickable { open(10 + i) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(18.dp).clip(CircleShape).background(app.cool), contentAlignment = Alignment.Center) {
                                    Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0B0D0F))
                                }
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Small(if (v.overnight) "Stop on the way \u00b7 night here, charging to ${v.chargeTo}%" else "Stop on the way")
                                    Text(v.place.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                }
                                OptionPill("Night", v.overnight, { trip.setOvernight(i, !v.overnight) })
                                IconButton(onClick = { trip.removeVia(i); if (editing >= 10) editing = 0 }) { Icon(Icons.Rounded.Close, "Remove ${v.place.name}") }
                            }
                        }
                        if (trip.via.size < 8) {
                            Row(Modifier.fillMaxWidth().clickable { open(9) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Add, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                Text("Add a stop on the way", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                        return@forEach
                    }
                    Row(Modifier.fillMaxWidth().clickable { open(end) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Marker(end == 1)
                        Column(Modifier.padding(start = 14.dp)) {
                            Small(if (end == 1) "Start" else "Destination")
                            Text(
                                if (end == 1) trip.start?.name ?: here else trip.destination?.name ?: "Where to?",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (end == 2 && trip.destination == null) scheme.onSurfaceVariant else scheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Column {
                IconButton(onClick = { trip.start = null; editing = 0; findMe() }) {
                    Icon(Icons.Rounded.MyLocation, "Start from where I am", tint = if (trip.start == null) app.charge else scheme.onSurface)
                }
                IconButton(onClick = { trip.swap() }) { Icon(Icons.Rounded.SwapVert, "Swap start and destination") }
            }
        }
    }

    if (editing != 0) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it; vm.clearPlaces(); trip.suggest(it) },
            label = { Text(if (editing == 1) "Starting from" else if (editing >= 9) "Stop on the way" else "Where to?") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (vm.placeSearching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // With a Google key the suggestions are the search; otherwise the phone's own lookup helps out.
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); if (!trip.usingGoogle) { trip.suggest(""); vm.searchPlaces(query) } }),
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
        trip.suggestionError?.let { Small(it, Modifier.padding(top = 8.dp), color = app.warn) }
        if (trip.usingGoogle && trip.suggestionError == null && trip.suggestions.isNotEmpty()) {
            Text("Google Maps", Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        // Suggestions as you type; the keyboard's Search button asks the phone's own lookup instead.
        vm.placeResults.ifEmpty { trip.suggestions }.forEach { p ->
            Column(Modifier.fillMaxWidth().clickable { pick(p) }.padding(vertical = 10.dp, horizontal = 4.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleSmall)
                p.detail?.let { Small(it) }
            }
        }
    }

    // The map, straight under the two places. It's squeezed away rather than removed while typing,
    // since each new Google map counts against the key.
    LaunchedEffect(trip.previewKey) { trip.showPreview() }
    val searching = editing != 0 && (query.isNotBlank() || WindowInsets.isImeVisible)
    TripMap(trip, Modifier.fillMaxWidth().padding(top = if (searching) 0.dp else 10.dp).height(if (searching) 0.dp else 300.dp).clip(MaterialTheme.shapes.extraLarge))
    if (!searching) {
        trip.preview?.let { road ->
            val distance = if (vm.units.miles) "${road.miles.roundToInt()} mi" else "${(road.miles * 1.609344).roundToInt()} km"
            Small("$distance · ${driveTime(road.minutes)} driving", Modifier.padding(top = 8.dp, start = 6.dp))
        }
        trip.previewError?.let { Small(it, Modifier.padding(top = 8.dp, start = 6.dp), color = app.alert) }
    }
    if (!searching) {
        SectionTitle("When")
        LeaveAt(trip)
        BatteryCard(vm, trip)
        ConditionsCard(trip)
        ChargingChips(trip)
    }
    trip.error?.let { Small(it, Modifier.padding(top = 12.dp), color = app.alert) }
    Spacer(Modifier.height(16.dp))
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val soc = trip.startSoc ?: st?.battery ?: 80
    BigButton(
        if (trip.loading) "Planning…" else "Plan route",
        scheme.primary, scheme.onPrimary,
        enabled = !trip.loading && trip.destination != null,
    ) { focus.clearFocus(); editing = 0; trip.make(soc, vm.chargePrices.packKwh, vm.drivingEfficiency()) }

    Small(
        if (trip.usingGoogle) "What you type, and your start and destination, go to Google. Open-Meteo gets points along the route for hills and weather."
        else "What you type, and your start and destination, go to free OpenStreetMap, Open-Meteo and US charger services. Address data © OpenStreetMap contributors.",
        Modifier.padding(top = 10.dp, start = 6.dp),
    )
    GoogleKeyCard(trip)
}

/** The second step: how much charge to keep and which chargers to use. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripOptions(vm: MainViewModel, trip: TripModel) {
    val scheme = MaterialTheme.colorScheme
    val app = AppTheme.colors
    Small("To ${trip.destination?.name.orEmpty()}", Modifier.padding(start = 6.dp))

    val choices = trip.choices
    SectionTitle("Charging stops")
    TripCard {
        Text("Charge at each stop up to", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionPill("Just enough", !choices.to80, { trip.change(choices.copy(to80 = false)) }, Modifier.weight(1f))
            OptionPill("80%", choices.to80, { trip.change(choices.copy(to80 = true)) }, Modifier.weight(1f))
        }
        Small("Just enough lets the planner pick each stop's level; past about 65% the car charges slowly.", Modifier.padding(bottom = 8.dp))
    }

    // Chargers
    SectionTitle("Chargers")
    TripCard {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Reliable sites first", style = MaterialTheme.typography.bodyLarge)
                Small("Lean toward chargers graded A or B, from plugs out of service and your own charges there.")
            }
            androidx.compose.material3.Switch(choices.reliableFirst, { trip.change(choices.copy(reliableFirst = it)) })
        }
        Text("Slowest charger (kW)", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Any", 100 to "100+", 150 to "150+", 250 to "250+").forEach { (kw, label) ->
                OptionPill(label, choices.minKw == kw, { trip.change(choices.copy(minKw = kw)) }, Modifier.weight(1f))
            }
        }
        Text("Networks", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
        Small("Tap to switch: use, backup, skip.")
        val networks = (TripMath.COMMON_NETWORKS + trip.seenNetworks).distinctBy { TripMath.networkKey(it) }
            .map { TripMath.networkKey(it) to TripMath.networkLabel(it) } + (TripMath.INDEPENDENT to "Independent")
        FlowRow(
            Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            networks.forEach { (key, label) ->
                val skipped = key in choices.skip
                val backup = !skipped && key in choices.backup
                NetworkChip(label, !skipped, backup) {
                    trip.change(
                        when {
                            skipped -> choices.copy(skip = choices.skip - key, backup = choices.backup - key)
                            backup -> choices.copy(skip = choices.skip + key, backup = choices.backup - key)
                            else -> choices.copy(backup = choices.backup + key)
                        },
                    )
                }
            }
        }
        if (choices.backup.any { it !in choices.skip }) {
            Text("Use a backup when each stop saves", style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 20, 30).forEach { min ->
                    OptionPill("$min min", choices.backupSaves == min, { trip.change(choices.copy(backupSaves = min)) }, Modifier.weight(1f))
                }
            }
            Small("Backups are also used when nothing else gets you there.", Modifier.padding(bottom = 8.dp))
        }
    }

    FoodOptions(trip)

    trip.error?.let { Small(it, Modifier.padding(top = 12.dp), color = app.alert) }
    Spacer(Modifier.height(16.dp))
    BigButton("Done", scheme.primary, scheme.onPrimary) { trip.choosing = false }
}

/** The charge to leave with, and the least to arrive with. */
@Composable
private fun BatteryCard(vm: MainViewModel, trip: TripModel) {
    val app = AppTheme.colors
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val soc = trip.startSoc ?: st?.battery ?: 80
    val choices = trip.choices
    SectionTitle("Battery")
    TripCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Leave with", style = MaterialTheme.typography.bodyLarge)
                Small(
                    when {
                        trip.startSoc != null -> "Set by you"
                        st?.battery == null -> "The car hasn't reported yet"
                        st.updatedAt != null -> "From your car, ${relativeTime(st.updatedAt)}"
                        else -> "From your car"
                    },
                )
            }
            IconButton(onClick = { trip.startSoc = (soc - 5).coerceAtLeast(5) }) { Icon(Icons.Rounded.Remove, "Less") }
            Text("$soc%", style = MaterialTheme.typography.headlineSmall, color = app.charge)
            IconButton(onClick = { trip.startSoc = (soc + 5).coerceAtMost(100) }) { Icon(Icons.Rounded.Add, "More") }
        }
        Text("Arrive with at least", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(10, 20, 30, 40).forEach { OptionPill("$it%", choices.reserve == it, { trip.change(choices.copy(reserve = it)) }, Modifier.weight(1f)) }
        }
        Small("Stops never go below 10%.", Modifier.padding(bottom = 8.dp))
    }
}

/** Speed and what the car carries. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConditionsCard(trip: TripModel) {
    val choices = trip.choices
    SectionTitle("Conditions")
    TripCard {
        Text("Highway speed", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "At the limit", 5 to "+5 mph", 10 to "+10 mph").forEach { (over, label) ->
                OptionPill(label, choices.speedOver == over, { trip.change(choices.copy(speedOver = over)) }, Modifier.weight(1f))
            }
        }
        Small("The plan uses the forecast temperature and wind for when you'll be on each part of the road.")
        Text("Carrying", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
        FlowRow(
            Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            io.github.alamo3.openblue.api.TripLoad.entries.forEach { load ->
                OptionPill(load.label, choices.load == load, { trip.change(choices.copy(load = load)) })
            }
        }
        Small(choices.load.detail + if (choices.load.pct > 0) " · about +${choices.load.pct}% energy" else "", Modifier.padding(bottom = 8.dp))
    }
}

/** One-tap charging choices; All options opens the rest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargingChips(trip: TripModel) {
    val choices = trip.choices
    SectionTitle("Charging")
    val used = (TripMath.COMMON_NETWORKS + trip.seenNetworks).map { TripMath.networkKey(it) }.distinct().filter { it !in choices.skip }
    val backups = used.count { it in choices.backup }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OptionPill("${used.size} networks" + if (backups > 0) " · $backups backup" else "", false, { trip.choosing = true })
        val next = mapOf(0 to 100, 100 to 150, 150 to 250, 250 to 0)
        OptionPill(if (choices.minKw == 0) "Any speed" else "${choices.minKw} kW and up", choices.minKw > 0, { trip.change(choices.copy(minKw = next[choices.minKw] ?: 0)) })
        OptionPill("Reliable sites first", choices.reliableFirst, { trip.change(choices.copy(reliableFirst = !choices.reliableFirst)) })
        OptionPill("Food nearby", choices.foodFirst, { trip.change(choices.copy(foodFirst = !choices.foodFirst)) })
        OptionPill("Charger at destination", choices.chargeAtEnd, { trip.change(choices.copy(chargeAtEnd = !choices.chargeAtEnd)) })
        OptionPill("All options", false, { trip.choosing = true })
    }
}

/** Google's map with a Google key, the free one without, showing the places and the route between them. */
@Composable
private fun TripMap(trip: TripModel, modifier: Modifier) {
    val a = trip.origin
    val b = trip.destination
    val road = trip.preview.takeIf { b != null }
    val line = remember(road) {
        road?.points?.let { points ->
            val every = maxOf(1, points.size / 800)
            points.filterIndexed { i, _ -> i % every == 0 || i == points.lastIndex }
        }.orEmpty()
    }
    val pins = listOfNotNull(
        a?.let { MapPin("start", it.first, it.second, 2) },
        b?.let { MapPin("end", it.lat, it.lon, 3) },
    ) + trip.via.mapIndexed { i, v -> MapPin("via$i", v.place.lat, v.place.lon, 1) }
    val fit = Triple(trip.previewKey, road != null, a != null)
    val key = trip.googleKey
    Box(modifier) {
        if (key != null) GoogleMapView(key, Modifier.fillMaxSize(), pins = pins, line = line, fitKey = fit)
        else CarMap(car = null, modifier = Modifier.fillMaxSize(), pins = pins, fitKey = fit, line = if (line.isEmpty()) emptyList() else listOf(1 to line))
    }
}

/** Where the driver puts their own Google key; without one the free services are used. */
@Composable
private fun GoogleKeyCard(trip: TripModel) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    fun visit(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    SectionTitle("Google")
    TripCard {
        if (trip.hasGoogleKey) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Use Google", style = MaterialTheme.typography.titleSmall)
                    Small(if (trip.useGoogle) "Google's map, traffic, chargers and food" else "Free map and services; your key stays saved")
                }
                androidx.compose.material3.Switch(trip.useGoogle, { trip.changeUseGoogle(it) })
            }
        }
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (trip.hasGoogleKey) "Your Google key is saved" else "Add your Google key", style = MaterialTheme.typography.titleSmall)
                Small(if (trip.hasGoogleKey) "Tap to change or remove it" else "For Google's routes, traffic and chargers")
            }
            Text(if (open) "Close" else if (trip.hasGoogleKey) "Change" else "Add", style = MaterialTheme.typography.labelLarge)
        }
        if (open) {
            Small(
                "In Google Cloud, turn on Places API (New), Routes API and Maps JavaScript API, limit the key to those three, " +
                    "and set a daily limit for each. Leave application restrictions set to None: the map here can't use them.",
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text("API key") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OptionPill("Save", key.isNotBlank(), { if (key.isNotBlank()) { trip.saveGoogleKey(key); key = ""; open = false } })
                if (trip.hasGoogleKey) OptionPill("Remove", false, { trip.saveGoogleKey(null); open = false })
                OptionPill("Open Google Cloud", false, { visit("https://console.cloud.google.com/google/maps-apis/credentials") })
            }
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Small("Google terms", Modifier.clickable { visit("https://cloud.google.com/maps-platform/terms") })
                Small("Google privacy", Modifier.clickable { visit("https://policies.google.com/privacy") })
                Small("This app's privacy note", Modifier.clickable { visit("https://github.com/CharliePup/open-blue-android-us/blob/main/docs/PRIVACY.md") })
            }
        }
    }
}

/** A network the planner may use (filled) or skips (outlined and struck). */
@Composable
private fun NetworkChip(label: String, used: Boolean, backup: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val filled = used && !backup
    Text(
        if (backup) "$label · backup" else label,
        Modifier
            .clip(CircleShape)
            .background(if (filled) scheme.primary else Color.Transparent)
            .border(1.dp, if (used) scheme.primary else scheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = MaterialTheme.typography.labelLarge.copy(
            textDecoration = if (used) null else androidx.compose.ui.text.style.TextDecoration.LineThrough,
        ),
        color = if (filled) scheme.onPrimary else if (used) scheme.primary else scheme.onSurfaceVariant,
    )
}

/** The time of day, with the weekday when it isn't the day the trip starts. */
private fun clock(at: Long, from: Long): String {
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at))
    val day = java.text.SimpleDateFormat("yyyyDDD", java.util.Locale.US)
    return if (day.format(java.util.Date(at)) == day.format(java.util.Date(from))) time
    else "${java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(java.util.Date(at))} $time"
}

/** Leave now, at a time picked here, or arrive by one (tomorrow's, if that time has passed today). */
@Composable
private fun LeaveAt(trip: TripModel) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val leave = trip.departAt?.takeIf { it > now }
    val arrive = trip.arriveBy?.takeIf { it > now }
    fun pick(start: Long?, done: (Long) -> Unit) {
        val c = java.util.Calendar.getInstance().apply { start?.let { timeInMillis = it } }
        android.app.TimePickerDialog(
            context,
            { _, hour, minute ->
                val t = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, hour)
                    set(java.util.Calendar.MINUTE, minute)
                    set(java.util.Calendar.SECOND, 0)
                    if (timeInMillis < System.currentTimeMillis() - 60_000) add(java.util.Calendar.DAY_OF_YEAR, 1)
                }
                done(t.timeInMillis)
            },
            c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context),
        ).show()
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionPill("Leave now", leave == null && arrive == null, { trip.departAt = null; trip.arriveBy = null }, Modifier.weight(1f))
        OptionPill(leave?.let { "Leave " + clock(it, now) } ?: "Leave at…", leave != null, { pick(leave) { trip.departAt = it; trip.arriveBy = null } }, Modifier.weight(1f))
        OptionPill(arrive?.let { "By " + clock(it, now) } ?: "Arrive by…", arrive != null, { pick(arrive) { trip.arriveBy = it; trip.departAt = null } }, Modifier.weight(1f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoodOptions(trip: TripModel) {
    val scheme = MaterialTheme.colorScheme
    val choices = trip.choices
    SectionTitle("Food")
    TripCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Prefer food nearby", style = MaterialTheme.typography.bodyLarge)
                Small("Choose chargers with fast food within a quarter mile.")
            }
            androidx.compose.material3.Switch(choices.foodFirst, { trip.change(choices.copy(foodFirst = it)) })
        }
        if (choices.foodFirst) {
            Text("If it adds no more than", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 20, 30).forEach { min ->
                    OptionPill("$min min", choices.foodExtra == min, { trip.change(choices.copy(foodExtra = min)) }, Modifier.weight(1f))
                }
            }
        }
        if (trip.favorites.isNotEmpty()) {
            Text("Your favorites", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            FlowRow(
                Modifier.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                trip.favorites.forEach {
                    Text(
                        "\u2605 $it",
                        Modifier.clip(CircleShape).background(scheme.primary).padding(horizontal = 14.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge, color = scheme.onPrimary,
                    )
                }
            }
        }
        Text(
            "Edit favorites",
            Modifier.fillMaxWidth().clickable { trip.editingFavorites = true }.padding(vertical = 12.dp),
            style = MaterialTheme.typography.titleSmall,
        )
        if (choices.foodFirst && trip.favorites.isNotEmpty()) {
            Small("A charger near a favorite is picked first, if it fits your time limit.", Modifier.padding(bottom = 8.dp))
        }
    }
}

/** The restaurants to charge near when possible. */
@Composable
private fun Favorites(trip: TripModel) {
    var name by remember { mutableStateOf("") }
    fun add(pick: String = name) {
        trip.addFavorite(pick)
        name = ""
        trip.suggestFavorite("")
    }
    // A half-typed name's suggestions don't outlast the screen.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { trip.suggestFavorite("") } }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it; trip.suggestFavorite(it) },
        label = { Text("Add a restaurant") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        modifier = Modifier.fillMaxWidth(),
    )
    if (trip.favoriteSuggestions.isNotEmpty()) {
        TripCard(Modifier.padding(top = 8.dp)) {
            trip.favoriteSuggestions.forEach {
                Text(it, Modifier.fillMaxWidth().clickable { add(it) }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
            if (trip.favoriteFromGoogle) {
                Text("Google Maps", Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    BigButton("Add", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, enabled = name.isNotBlank()) { add() }
    SectionTitle("Your favorites")
    TripCard {
        if (trip.favorites.isEmpty()) Small("None yet.", Modifier.padding(vertical = 10.dp))
        trip.favorites.forEach {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("\u2605 $it", Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
                IconButton(onClick = { trip.removeFavorite(it) }) { Icon(Icons.Rounded.Close, "Remove $it") }
            }
        }
    }
    Small("All favorites count equally. Your list stays on this phone and in your backups.", Modifier.padding(top = 10.dp, start = 6.dp))
}

private fun driveTime(minutes: Double): String {
    val m = minutes.roundToInt()
    return if (m < 60) "$m min" else "${m / 60} h ${"%02d".format(m % 60)}"
}

/** A rounded, tinted square with an icon in it, as on CharlieEV's tiles. */
@Composable
private fun Badge(icon: ImageVector, tint: Color, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(tint.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size * 0.55f), tint = tint) }
}

/** One figure of the trip: an icon, its name, the value and an optional note. */
@Composable
private fun Stat(
    icon: ImageVector, label: String, value: String, modifier: Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, note: String? = null,
) {
    Row(
        modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(icon, tint)
        Column(Modifier.padding(start = 12.dp)) {
            Small(label, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleLarge, color = color, maxLines = 1)
            note?.let { Small(it, maxLines = 2) }
        }
    }
}

/** A heading inside a card, with its icon. */
@Composable
private fun CardHeading(icon: ImageVector, tint: Color, title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Badge(icon, tint, 36.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            subtitle?.let { Small(it) }
        }
    }
}

@Composable
private fun TripResult(vm: MainViewModel, trip: TripModel, plan: RoutePlan, onChargers: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val app = AppTheme.colors
    val context = LocalContext.current
    val miles = vm.units.miles
    val to = trip.destination ?: return
    fun distance(mi: Double) = if (miles) "${mi.roundToInt()} mi" else "${(mi * 1.609344).roundToInt()} km"

    PlanChoices(trip)

    // Google's terms only allow its routes and places on a Google map.
    val googleKey = trip.googleKey
    if (!trip.fromGoogle || googleKey != null) {
        val points = plan.road.points
        val every = maxOf(1, points.size / 800)
        val line = points.filterIndexed { i, _ -> i % every == 0 || i == points.lastIndex }
        val pins = remember(plan) {
            listOf(MapPin("start", points.first().first, points.first().second, 2), MapPin("end", points.last().first, points.last().second, 3)) +
                plan.stops.map { MapPin(it.charger.station.id, it.charger.station.lat, it.charger.station.lon, 0) } +
                trip.via.mapIndexed { i, v -> MapPin("via$i", v.place.lat, v.place.lon, 1) }
        }
        Box(Modifier.fillMaxWidth().height(210.dp).clip(MaterialTheme.shapes.extraLarge)) {
            if (trip.fromGoogle && googleKey != null) {
                GoogleMapView(googleKey, Modifier.fillMaxSize(), pins = pins, fitKey = plan.road, line = line)
            } else {
                CarMap(car = null, modifier = Modifier.fillMaxSize(), pins = pins, fitKey = plan.road, line = listOf(1 to line))
            }
        }
    }

    plan.backupNote?.let { Small(it, Modifier.padding(top = 10.dp, start = 6.dp)) }
    plan.problem?.let {
        Text(
            it,
            Modifier.fillMaxWidth().padding(top = 10.dp).clip(MaterialTheme.shapes.large).background(app.alert.copy(alpha = 0.16f)).padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    val charging = plan.stops.sumOf { it.minutes }
    val driving = plan.minutes + plan.stops.sumOf { TripMath.detourMinutes(it) }
    val events = remember(plan, trip.departs) { trip.timeline(plan) }
    val total = remember(plan, trip.departs) { trip.totalMinutes(plan) }
    fun at(minutes: Double) = clock(trip.departs + (minutes * 60_000).toLong(), trip.departs)
    val cost = remember(plan) {
        io.github.alamo3.openblue.api.TripCost.of(plan, vm.chargePrices.packKwh, trip.priceOf)
    }
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        add { m ->
            Stat(
                Icons.Rounded.Schedule, if (plan.overnights.isEmpty()) "Total time" else "Arrive",
                if (plan.overnights.isEmpty()) driveTime(driving + charging) else at(total), m,
                note = if (plan.overnights.isEmpty()) null else "${plan.overnights.size} ${if (plan.overnights.size == 1) "night" else "nights"} on the way",
            )
        }
        add { m -> Stat(Icons.Rounded.DirectionsCar, "Driving", driveTime(driving), m, tint = app.cool) }
        add { m ->
            Stat(
                Icons.Rounded.Bolt, "Charging", if (plan.stops.isEmpty()) "None" else driveTime(charging.toDouble()), m,
                if (plan.stops.isEmpty()) scheme.onSurface else app.heat, tint = app.heat,
            )
        }
        add { m -> Stat(Icons.Rounded.Route, "Distance", distance(plan.road.miles), m) }
        add { m ->
            val good = plan.arrive >= trip.choices.reserve
            Stat(
                Icons.Rounded.BatteryStd, "Arrive with", "${plan.arrive}%", m, if (good) app.charge else app.alert, if (good) app.charge else app.alert,
                note = if (plan.arriveHigh > plan.arriveLow) "Likely ${plan.arriveLow} to ${plan.arriveHigh}%" else null,
            )
        }
        cost?.let { c ->
            add { m ->
                Stat(
                    Icons.Rounded.AttachMoney, "Cost", "\u2248 " + java.text.NumberFormat.getCurrencyInstance().apply { maximumFractionDigits = 0 }.format(c.total), m,
                    note = c.kwhText + ", estimated per stop",
                )
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }

    TripCard {
        CardHeading(
            Icons.Rounded.BatteryChargingFull, app.charge, "Battery along the way", "Shaded band is the likely range",
            Modifier.padding(top = 8.dp, bottom = 6.dp),
        )
        BatteryGraph(plan, trip.choices.reserve, miles)
        if (plan.elevation.size > 1) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp).height(1.dp).background(app.hairline))
            CardHeading(Icons.Rounded.Terrain, app.cool, "Elevation", modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            ElevationGraph(plan, miles)
        }
        Spacer(Modifier.height(8.dp))
    }

    fun openMaps() {
        val through = events.mapNotNull { e ->
            e.stop?.let { plan.stops[it].charger.station.let { st -> st.lat to st.lon } }
                ?: e.night?.let { n -> trip.via.getOrNull(plan.road.waypointMiles.indexOfFirst { kotlin.math.abs(it - plan.overnights[n].stay.mile) < 0.01 })?.place?.let { it.lat to it.lon } }
                ?: e.via?.let { trip.via.getOrNull(it)?.place?.let { p -> p.lat to p.lon } }
        }
        val url = TripMath.mapsLink(trip.from, to.lat to to.lon, through)
        val gmaps = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.google.android.apps.maps")
        runCatching { context.startActivity(gmaps) }.onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
    }
    @Composable
    fun mapsButton() {
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp).clip(CircleShape).background(scheme.primary).pressable { openMaps() }.padding(vertical = 15.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Navigation, null, tint = scheme.onPrimary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Open in Google Maps", style = MaterialTheme.typography.labelLarge, color = scheme.onPrimary)
        }
    }
    if (vm.isUs) {
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp).clip(CircleShape).background(scheme.onSurface).pressable { trip.startTrip(context) }.padding(vertical = 15.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Start trip", style = MaterialTheme.typography.labelLarge, color = scheme.surface)
        }
        Small("Follows the trip as you drive, plans again if the battery or a stop changes, and shows the next stop on your lock screen.", Modifier.padding(top = 6.dp, start = 6.dp))
    }
    mapsButton()

    if (plan.swapped.isNotEmpty()) {
        val n = plan.swapped.size
        Text(
            "$n ${if (n == 1) "stop" else "stops"} changed so you can eat there \u00b7 " +
                if (plan.foodAdds > 0) "adds about ${plan.foodAdds} min" else "no extra time",
            Modifier.fillMaxWidth().padding(top = 10.dp).clip(MaterialTheme.shapes.large).background(app.charge.copy(alpha = 0.16f)).padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    trip.foodError?.let { Small(it, Modifier.padding(top = 10.dp, start = 6.dp), color = app.warn) }

    var opened by remember(plan.road) { mutableStateOf<Int?>(null) }
    opened?.let { i -> TripStopSheet(trip, plan, i, miles, vm.chargePrices.packKwh) { opened = null } }
    SectionTitle("Stops")
    if (plan.stops.isNotEmpty()) Small("Tap a stop for its grade, plugs, charging curve and warm-up reminder.", Modifier.padding(start = 6.dp, bottom = 6.dp))
    TripCard {
        if (trip.fromGoogle) {
            // Google's attribution, as its policy words it.
            Text(
                "Google Maps",
                Modifier.fillMaxWidth().padding(top = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
        StopRow({ Marker(true) }, trip.start?.name ?: if (trip.hereIsCar) "Where the car is" else "Current location", "Leave with ${plan.battery.firstOrNull()?.soc?.roundToInt() ?: 0}%", "Leave ${at(0.0)}")
        events.forEach { e ->
            e.night?.let { n ->
                val o = plan.overnights[n]
                StopRow(
                    { Icon(Icons.Rounded.Bolt, null, tint = app.cool, modifier = Modifier.size(18.dp)) },
                    o.stay.name,
                    "${distance(o.stay.mile)} in \u00b7 arrive ${o.arrive}%, charge overnight to ${o.leave}%",
                    "Arrive ${at(e.arrive)} \u00b7 leave ${at(e.leave)}",
                )
                return@forEach
            }
            e.via?.let { v ->
                StopRow(
                    { Marker(true, app.cool) },
                    trip.via.getOrNull(v)?.place?.name ?: "Stop on the way",
                    "${distance(e.mile)} in",
                    "Pass ${at(e.arrive)}",
                )
                return@forEach
            }
            val index = e.stop ?: return@forEach
            val s = plan.stops[index]
            val st = s.charger.station
            val arrives = e.arrive
            StopRow(
                { s.charger.grade?.let { GradeBadge(it) } ?: Icon(Icons.Rounded.Bolt, null, tint = app.heat, modifier = Modifier.size(18.dp)) },
                st.name,
                listOfNotNull(
                    "${distance(s.charger.mile)} in · arrive ${s.arrive}%, charge to ${s.leave}%",
                    listOfNotNull(
                        "About ${s.minutes} min" + (s.peakKw?.let { " at up to ${it.roundToInt()} kW" } ?: ""),
                        st.network?.let { TripMath.networkLabel(it) },
                        st.maxKw?.let { "${it.roundToInt()} kW charger" },
                    ).joinToString(" · "),
                    st.address,
                    st.available?.let { free -> st.total?.let { "$free of $it plugs free when planned" } },
                    "Check that this Tesla site takes other cars.".takeIf { TripMath.networkKey(st.network) == "tesla" },
                ).joinToString("\n"),
                "Arrive ${at(arrives)} \u00b7 leave ${at(arrives + s.minutes)}",
                onClick = { opened = index },
            ) {
                s.charger.grade?.let { g ->
                    Column(Modifier.padding(top = 4.dp)) {
                        g.reasons.take(3).forEach { r -> Small("${if (r.good) "\u25CF" else "\u25CB"} ${r.text}", color = if (r.good) app.charge else app.warn) }
                    }
                }
                s.backup?.let { b ->
                    val way = b.mile - s.charger.mile
                    val where = when {
                        kotlin.math.abs(way) < 1 -> "nearby"
                        way > 0 -> "${distance(way)} on"
                        else -> "${distance(-way)} back"
                    }
                    val name = b.station.network?.let { TripMath.networkLabel(it) } ?: b.station.name
                    Small(
                        "If it's busy or broken: $name, $where" + (b.grade?.let { " · grade ${it.letter}" } ?: "") +
                            (b.backupArriveText(s)) + (s.backupMinutes?.let { m -> if (m > 0) " · about +$m min" else " · no extra time" } ?: ""),
                        Modifier.padding(top = 4.dp),
                    )
                }
                plan.swapped[st.id]?.let { Small("Instead of $it") }
                plan.food[st.id]?.let { StopFood(it, miles) }
            }
        }
        StopRow({ Marker(false) }, to.name, "Arrive with ${plan.arrive}%", "Arrive ${at(total)}")
        if (!trip.choices.chargeAtEnd && plan.overnights.isEmpty()) {
            Small("Staying the night? Turn on Charger at destination and the planner can leave you lower on the last leg.", Modifier.padding(start = 32.dp, bottom = 8.dp))
        }
        if (!trip.fromGoogle && plan.food.values.any { it.isNotEmpty() }) Small("Food \u00a9 OpenStreetMap contributors", Modifier.padding(bottom = 6.dp))
    }

    if (trip.noKey) {
        Small(
            "Charging stops need your free charger list key. Tap here to add it, then plan again.",
            Modifier.fillMaxWidth().clickable(onClick = onChargers).padding(horizontal = 6.dp, vertical = 10.dp),
            color = app.warn,
        )
    }

    SectionTitle("What affects range")
    TripCard {
        val per = if (miles) "%.1f mi/kWh".format(plan.milesPerKwh) else "%.1f km/kWh".format(plan.milesPerKwh * 1.609344)
        Factor("Your recent driving", null, per)
        val speedLabel = if (plan.mph > 0) "About ${if (miles) "${plan.mph} mph" else "${(plan.mph * 1.609344).roundToInt()} km/h"} average" else null
        if (plan.highwayPct > 0) Factor("Highway speed", speedLabel, "+${plan.highwayPct}%", app.heat)
        val feet = if (miles) "%,d ft up, %,d ft down".format(plan.climbFt, plan.dropFt)
        else "%,d m up, %,d m down".format((plan.climbFt * 0.3048).roundToInt(), (plan.dropFt * 0.3048).roundToInt())
        if (plan.elevation.size > 1) Factor("Hills", feet, "${if (plan.climbPct >= 0) "+" else ""}${plan.climbPct}%", if (plan.climbPct > 0) app.heat else app.charge)
        fun temp(f: Double) = if (vm.units.fahrenheit) "${f.roundToInt()}°F" else "${((f - 32) / 1.8).roundToInt()}°C"
        val forecast = plan.forecast
        if (forecast.isNotEmpty()) {
            val first = forecast.first()
            val last = forecast.last()
            val hour = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
            val detail = if ((last.tempF - first.tempF).roundToInt() == 0) "${temp(first.tempF)} forecast along the way"
            else "${temp(first.tempF)} at ${hour.format(java.util.Date(first.at))}, ${if (last.tempF > first.tempF) "rising" else "falling"} to ${temp(last.tempF)}"
            val f = forecast.map { it.tempF }.average()
            Factor(if (f < 65) "Cold weather" else if (f > 85) "Heat" else "Mild weather", detail, "${if (plan.weatherPct >= 0) "+" else ""}${plan.weatherPct}%", if (plan.weatherPct > 0) app.heat else app.charge)
            val wind = forecast.maxBy { it.windMph }
            if (wind.windMph >= 5 || plan.windPct != 0) {
                Factor(
                    "Wind from the ${io.github.alamo3.openblue.api.TripWeather.compass(wind.windFrom)}",
                    "Up to ${if (miles) "${wind.windMph.roundToInt()} mph" else "${(wind.windMph * 1.609344).roundToInt()} km/h"}, with cold air denser to push through",
                    "${if (plan.windPct >= 0) "+" else ""}${plan.windPct}%",
                    if (plan.windPct > 0) app.heat else app.charge,
                )
            }
            if (plan.rainPct > 0) Factor("Rain or snow", "Wet roads", "+${plan.rainPct}%", app.heat)
        } else plan.tempF?.let { f ->
            Factor(if (f < 65) "Cold weather" else if (f > 85) "Heat" else "Mild weather", "${temp(f)} along the route now", "+${plan.weatherPct}%", if (plan.weatherPct > 0) app.heat else app.charge)
        }
        if (plan.loadPct > 0) Factor("What you carry", trip.choices.load.label, "+${plan.loadPct}%", app.heat)
        Factor("Energy for the trip", null, "${plan.energyKwh.roundToInt()} kWh")
    }

    mapsButton()
    BigButton("Change trip", scheme.surfaceContainer, scheme.onSurface) { trip.edit() }
    Small(
        if (trip.fromGoogle) "Estimates, not a guarantee. Drive time uses traffic when planned and leaves out waits at chargers. Route and chargers from Google Maps, forecast and elevation by Open-Meteo."
        else "Estimates, not a guarantee. Times leave out traffic and any wait at a charger. Check a charger is working before you rely on it. Route © OpenStreetMap contributors, weather and elevation by Open-Meteo, chargers from the US Department of Energy.",
        Modifier.padding(top = 10.dp, start = 6.dp, end = 6.dp),
    )
}

/** "Arrive with 18%" for a backup, from the plan. */
private fun io.github.alamo3.openblue.api.RouteCharger.backupArriveText(stop: io.github.alamo3.openblue.api.PlannedStop): String =
    stop.backupArrive?.let { " · arrive $it%" } ?: ""

/** A charger's grade, A to F, coloured from good to bad. */
@Composable
private fun GradeBadge(grade: io.github.alamo3.openblue.api.ChargerGrade, size: androidx.compose.ui.unit.Dp = 20.dp) {
    val app = AppTheme.colors
    val color = when (grade.letter) {
        'A' -> app.charge
        'B' -> app.cool
        'C' -> app.warn
        'D' -> app.heat
        else -> app.alert
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(color), contentAlignment = Alignment.Center) {
        Text(grade.letter.toString(), style = MaterialTheme.typography.labelMedium, color = Color(0xFF0B0D0F))
    }
}

/** The plans side by side: fastest, fewer stops, one network. */
@Composable
private fun PlanChoices(trip: TripModel) {
    val options = trip.options
    if (options.size < 2) return
    val scheme = MaterialTheme.colorScheme
    val accent = AppTheme.colors.cool
    val onAccent = if (accent.luminance() > 0.35f) Color(0xFF0B1620) else Color.White
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainer).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val fastest = trip.totalMinutes(options.first().plan)
        options.forEachIndexed { i, o ->
            val on = i == trip.chosen
            val p = o.plan
            val minutes = trip.totalMinutes(p)
            val detail = when {
                p.stops.isEmpty() -> "No stops"
                o.choices.fewerStops && p.stops.size == 1 -> "1 stop to ${p.stops.single().leave}%"
                else -> "${p.stops.size} ${if (p.stops.size == 1) "stop" else "stops"}" + if (i > 0 && minutes > fastest + 1) ", +${(minutes - fastest).roundToInt()} min" else ""
            } + (o.saves?.let { ", saves \u2248 " + java.text.NumberFormat.getCurrencyInstance().apply { maximumFractionDigits = 0 }.format(it) } ?: "")
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .background(if (on) accent else Color.Transparent)
                    .clickable { trip.choose(i) }.padding(10.dp),
            ) {
                val ink = if (on) onAccent else scheme.onSurface
                val soft = if (on) onAccent else scheme.onSurfaceVariant
                Text(o.label, style = MaterialTheme.typography.labelMedium, color = soft, maxLines = 2)
                Text(driveTime(minutes), style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = soft, maxLines = 2)
            }
        }
    }
}

@Composable
private fun StopRow(
    mark: @Composable () -> Unit, title: String, detail: String, times: String, onClick: (() -> Unit)? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp)) {
        Box(Modifier.width(20.dp).padding(top = 3.dp), contentAlignment = Alignment.TopCenter) { mark() }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Small(detail)
            Text(times, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            extra()
        }
    }
}

/** What's in walking distance of a stop; a tap opens the place in Google Maps. */
@Composable
private fun StopFood(food: List<io.github.alamo3.openblue.api.Food>, miles: Boolean) {
    val context = LocalContext.current
    if (food.isEmpty()) {
        Small("No fast food within ${if (miles) "0.25 mi" else "400 m"}", Modifier.padding(top = 4.dp))
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        food.take(3).forEach { f ->
            val far = if (miles) "%.2f mi".format(f.miles) else "${(f.miles * 1609.344).roundToInt()} m"
            Row(
                Modifier.fillMaxWidth().clickable {
                    // A search link, so it works with or without a Google key.
                    val url = if (f.placeId.isNotEmpty()) "https://www.google.com/maps/search/?api=1&query=${Uri.encode(f.name)}&query_place_id=${f.placeId}"
                    else "https://www.google.com/maps/search/${Uri.encode(f.name)}/@${f.lat},${f.lon},18z"
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (f.favorite) "${f.name} \u2605" else f.name, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Small("$far \u00b7 ${f.walkMinutes} min walk", color = AppTheme.colors.charge)
            }
        }
    }
}

@Composable
private fun Factor(label: String, detail: String?, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Small(it) }
        }
        Text(value, style = MaterialTheme.typography.titleSmall, color = color)
    }
}

/** Battery percentage against distance, with charging stops as upward steps and the minimum marked. */
@Composable
private fun BatteryGraph(plan: RoutePlan, reserve: Int, miles: Boolean) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val measure = rememberTextMeasurer()
    val axis = TextStyle(color = scheme.onSurfaceVariant, fontSize = 10.sp)
    val value = TextStyle(color = scheme.onSurface, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        val left = 32.dp.toPx()
        val right = size.width - 4.dp.toPx()
        val top = 14.dp.toPx()
        val bottom = size.height - 18.dp.toPx()
        val total = plan.road.miles.coerceAtLeast(0.1)
        fun x(m: Double) = left + (m / total).toFloat() * (right - left)
        fun y(p: Double) = bottom - (p.coerceIn(0.0, 100.0) / 100).toFloat() * (bottom - top)
        fun label(text: String, at: Offset, style: TextStyle, alignX: Float) {
            val t = measure.measure(text, style)
            drawText(t, topLeft = Offset((at.x - t.size.width * alignX).coerceIn(0f, size.width - t.size.width), at.y))
        }
        for (p in listOf(0, 25, 50, 75, 100)) {
            drawLine(app.hairline, Offset(left, y(p.toDouble())), Offset(right, y(p.toDouble())), 1.dp.toPx())
            label("$p%", Offset(left - 5.dp.toPx(), y(p.toDouble()) - 7.dp.toPx()), axis, 1f)
        }
        drawLine(
            app.alert, Offset(right - (right - left) * 0.25f, y(reserve.toDouble())), Offset(right, y(reserve.toDouble())), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
        label("Arrive with $reserve%+", Offset(right, y(reserve.toDouble()) + 1.dp.toPx()), axis.copy(color = app.alert), 1f)

        // The likely range: one shaded band per leg between stops.
        val legs = mutableListOf<MutableList<io.github.alamo3.openblue.api.Level>>(mutableListOf())
        plan.battery.forEachIndexed { i, l ->
            val prev = plan.battery.getOrNull(i - 1)
            if (prev != null && l.soc - prev.soc > 3 && l.mile - prev.mile < 0.01) legs += mutableListOf<io.github.alamo3.openblue.api.Level>()
            legs.last() += l
        }
        legs.filter { it.size > 1 }.forEach { leg ->
            val band = Path()
            band.moveTo(x(leg.first().mile), y(leg.first().high))
            leg.forEach { band.lineTo(x(it.mile), y(it.high)) }
            leg.asReversed().forEach { band.lineTo(x(it.mile), y(it.low)) }
            band.close()
            drawPath(band, app.charge.copy(alpha = 0.18f))
        }
        val path = Path()
        plan.battery.forEachIndexed { i, l ->
            val prev = plan.battery.getOrNull(i - 1)
            // The same milepost twice with more charge is a stop.
            if (prev == null) path.moveTo(x(l.mile), y(l.soc))
            else if (l.soc - prev.soc > 3 && l.mile - prev.mile < 0.01) path.moveTo(x(l.mile), y(l.soc))
            else path.lineTo(x(l.mile), y(l.soc))
        }
        drawPath(path, app.charge, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        fun dot(mile: Double, soc: Double) = drawCircle(scheme.onSurface, 4.dp.toPx(), Offset(x(mile), y(soc)))
        fun tag(mile: Double, soc: Double, alignX: Float, below: Boolean) =
            label("${soc.roundToInt()}%", Offset(x(mile), y(soc) + if (below) 4.dp.toPx() else -18.dp.toPx()), value, alignX)
        plan.battery.firstOrNull()?.let { dot(it.mile, it.soc); tag(it.mile, it.soc, 0f, false) }
        // With many stops, labelling each would pile the figures on top of one another.
        val few = plan.stops.size <= 3
        plan.stops.forEach { s ->
            val m = s.charger.mile
            drawLine(app.heat, Offset(x(m), y(s.arrive.toDouble())), Offset(x(m), y(s.leave.toDouble())), 3.dp.toPx())
            dot(m, s.arrive.toDouble())
            dot(m, s.leave.toDouble())
            if (few) {
                tag(m, s.arrive.toDouble(), 1f, true)
                tag(m, s.leave.toDouble(), 0f, false)
            }
        }
        plan.battery.lastOrNull()?.let { end ->
            dot(end.mile, end.soc)
            // A last stop close to the end would sit where the figure goes, so put it underneath.
            val crowded = plan.stops.lastOrNull()?.let { x(end.mile) - x(it.charger.mile) < 34.dp.toPx() } == true
            tag(end.mile, end.soc, 1f, crowded)
        }

        val unit = if (miles) "mi" else "km"
        val scale = if (miles) 1.0 else 1.609344
        listOf(0.0 to 0f, total / 2 to 0.5f, total to 1f).forEach { (m, a) ->
            label("${(m * scale).roundToInt()} $unit", Offset(x(m), bottom + 4.dp.toPx()), axis, a)
        }
    }
}

@Composable
private fun ElevationGraph(plan: RoutePlan, miles: Boolean) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val measure = rememberTextMeasurer()
    val axis = TextStyle(color = scheme.onSurfaceVariant, fontSize = 10.sp)
    Canvas(Modifier.fillMaxWidth().height(70.dp)) {
        val left = 32.dp.toPx()
        val right = size.width - 4.dp.toPx()
        val top = 7.dp.toPx()
        val bottom = size.height - 4.dp.toPx()
        val heights = plan.elevation.map { it.second * if (miles) 1.0 else 0.3048 }
        // At least this much range, so flat country looks flat.
        val step = if (miles) 500.0 else 150.0
        val low = floor(heights.min() / step) * step
        val high = maxOf(ceil(heights.max() / step) * step, low + step * 2)
        fun x(m: Double) = left + (m / plan.road.miles).toFloat() * (right - left)
        fun y(h: Double) = bottom - ((h - low) / (high - low)).toFloat() * (bottom - top)
        for (h in listOf(low, high)) {
            drawLine(app.hairline, Offset(left, y(h)), Offset(right, y(h)), 1.dp.toPx())
            val text = if (h >= 1000) "${"%.1f".format(h / 1000).removeSuffix(".0")}k" else "${h.roundToInt()}"
            val t = measure.measure("$text ${if (miles) "ft" else "m"}", axis)
            drawText(t, topLeft = Offset((left - 5.dp.toPx() - t.size.width).coerceAtLeast(0f), y(h) - t.size.height / 2))
        }
        val line = Path()
        plan.elevation.forEachIndexed { i, (m, _) -> if (i == 0) line.moveTo(x(m), y(heights[i])) else line.lineTo(x(m), y(heights[i])) }
        val fill = Path().apply {
            addPath(line)
            lineTo(x(plan.elevation.last().first), bottom)
            lineTo(x(plan.elevation.first().first), bottom)
            close()
        }
        drawPath(fill, app.cool.copy(alpha = 0.22f))
        drawPath(line, app.cool, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        plan.stops.forEach { s ->
            drawLine(app.heat, Offset(x(s.charger.mile), top), Offset(x(s.charger.mile), bottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
    }
}
