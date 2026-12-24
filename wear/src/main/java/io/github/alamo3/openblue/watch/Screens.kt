package io.github.alamo3.openblue.watch

import android.location.Location
import androidx.annotation.DrawableRes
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import io.github.alamo3.openblue.shared.CarSnapshot
import io.github.alamo3.openblue.shared.WatchLink

private val Green = Color(0xFF34C77B)
private val Orange = Color(0xFFFF8A4C)
private val Red = Color(0xFFFF5A52)
private val Blue = Color(0xFF5B9BEA)
private val Muted = Color(0xFFA3ABB3)
private val Panel = Color(0xFF262B31)

val WatchColors = Colors(primary = Blue, onPrimary = Color.Black, surface = Panel, onSurface = Color.White, onSurfaceVariant = Muted, error = Red)

/** The first page fills the screen: battery ring, range, status, and the way to the car. The rest is below. */
@Composable
fun CarScreen(
    car: CarSnapshot?, reachable: Boolean, here: Location?,
    onFind: () -> Unit, onUnlock: () -> Unit, onSend: (String) -> Unit, onUpdate: () -> Unit = {},
) {
    val scroll = rememberScrollState()
    if (car == null || !car.signedIn) {
        Message(if (car == null) "Open the My IONIQ 5 app on your phone once to connect." else "Sign in to My IONIQ 5 on your phone.")
        return
    }
    Scaffold(positionIndicator = { PositionIndicator(scroll) }) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Summary(car, here, onFind)
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!reachable) Text("Phone not connected", color = Orange, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Round(R.drawable.ic_w_lock, "Lock", if (car.locked == true) Green else Color.White) { onSend(WatchLink.LOCK) }
                        if (car.canUnlock) Round(R.drawable.ic_w_lock_open, "Unlock", if (car.locked == false) Red else Color.White, onUnlock)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Round(R.drawable.ic_w_air, if (car.climateOn) "Stop" else "Climate", if (car.climateOn) Orange else Color.White) {
                            onSend(if (car.climateOn) WatchLink.CLIMATE_STOP else WatchLink.CLIMATE_START)
                        }
                        if (car.canCharge) Round(R.drawable.ic_w_bolt, if (car.charging) "Stop" else "Charge", if (car.charging) Green else Color.White) {
                            onSend(if (car.charging) WatchLink.CHARGE_STOP else WatchLink.CHARGE_START)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    car.power?.let { Line("Charging at", it, Green) }
                    car.limit?.let { Line("Charge limit", "$it%") }
                    car.battery12v?.let { Line("12V battery", twelveVolt(it), if (it < 40) Red else Color.White) }
                    car.outside?.let { Line("Outside", it) }
                    car.odometer?.let { Line("Odometer", it) }
                    Spacer(Modifier.height(8.dp))
                    Chip(
                        onClick = { onSend(WatchLink.REFRESH) },
                        label = { Text("Refresh") },
                        secondaryLabel = car.updatedAt?.let { t -> { Text("Updated ${ago(t)}") } },
                        icon = { Icon(painterResource(R.drawable.ic_w_refresh), null, Modifier.size(20.dp)) },
                        colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Chip(
                        onClick = onUpdate, label = { Text("App update") },
                        colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(44.dp))
                }
            }
        }
    }
}

@Composable
private fun Summary(car: CarSnapshot, here: Location?, onFind: () -> Unit) {
    val screen = androidx.compose.ui.platform.LocalConfiguration.current
    Box(Modifier.size(screen.screenWidthDp.dp, screen.screenHeightDp.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = (car.battery ?: 0) / 100f, modifier = Modifier.fillMaxSize().padding(3.dp), startAngle = 120f, endAngle = 60f, strokeWidth = 7.dp,
            indicatorColor = when { car.charging -> Green; (car.battery ?: 100) <= 15 -> Red; else -> Blue }, trackColor = Panel,
        )
        Column(Modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(car.place, color = Muted, fontSize = 13.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(car.battery?.let { "$it%" } ?: "–", fontSize = 40.sp, fontWeight = FontWeight.Medium)
                if (car.charging) Icon(painterResource(R.drawable.ic_w_bolt), "Charging", Modifier.size(22.dp), tint = Green)
            }
            car.range?.let { Text(it, fontSize = 18.sp) }
            Text(
                car.pending ?: car.note?.takeUnless { car.noteOk } ?: car.alert ?: car.note
                    ?: if (car.charging) car.line else when (car.locked) { true -> "Locked"; false -> "Unlocked"; null -> "" },
                color = when {
                    car.pending != null -> Blue
                    car.note != null && !car.noteOk || car.alert != null -> Red
                    car.note != null || car.charging -> Green
                    else -> Muted
                },
                fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            if (car.lat != null && car.lon != null) {
                val far = here?.let { distanceText(Finder.metres(it, car.lat, car.lon), car.miles) }
                Chip(
                    onClick = onFind,
                    label = { Text(far ?: "Find car", maxLines = 1) },
                    icon = { Icon(painterResource(R.drawable.ic_w_place), "Find car", Modifier.size(20.dp)) },
                    modifier = Modifier.height(40.dp),
                )
            } else {
                Chip(onClick = onFind, label = { Text("Find car") }, modifier = Modifier.height(40.dp), colors = ChipDefaults.secondaryChipColors())
            }
        }
    }
}

/** Points to the car and says how far it is, with directions, the hazard lights and a fresh fix one tap away. */
@Composable
fun FindScreen(
    car: CarSnapshot?, here: Location?, heading: Float?, allowed: Boolean,
    onAllow: () -> Unit, onDirections: () -> Unit, onSend: (String) -> Unit,
) {
    val scroll = rememberScrollState()
    val screen = androidx.compose.ui.platform.LocalConfiguration.current
    val lat = car?.lat
    val lon = car?.lon
    Scaffold(positionIndicator = { PositionIndicator(scroll) }) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(screen.screenWidthDp.dp, screen.screenHeightDp.dp), contentAlignment = Alignment.Center) {
                Column(Modifier.padding(horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (lat == null || lon == null) {
                        Text("The car's location isn't known yet", textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Chip(onClick = { onSend(WatchLink.LOCATE) }, label = { Text("Ask the car") })
                        car?.pending?.let { Text(it, color = Blue, fontSize = 12.sp) }
                    } else {
                        if (here != null && heading != null) {
                            Icon(
                                painterResource(R.drawable.ic_w_arrow), "Direction to the car",
                                Modifier.size(76.dp).rotate(Finder.arrow(here, lat, lon, heading)), tint = Blue,
                            )
                        } else {
                            Icon(painterResource(R.drawable.ic_w_place), null, Modifier.size(52.dp), tint = Blue)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            here?.let { distanceText(Finder.metres(it, lat, lon), car.miles) } ?: if (allowed) "Finding you…" else "Location is off",
                            fontSize = if (here != null) 30.sp else 18.sp, fontWeight = FontWeight.Medium,
                        )
                        Text(
                            car.pending ?: listOfNotNull(
                                "Home".takeIf { car.place.endsWith("Home") },
                                car.locatedAt?.let { if (car.place.endsWith("Home")) ago(it) else "${if (car.parked) "Parked spot," else "Located"} ${ago(it)}" },
                            ).joinToString(" · ").replaceFirstChar { it.uppercase() },
                            color = if (car.pending != null) Blue else Muted, fontSize = 12.sp, textAlign = TextAlign.Center,
                        )
                        if (!allowed) Chip(onClick = onAllow, label = { Text("Allow location") }, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            if (lat != null) Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(onClick = onDirections, label = { Text("Walking directions") }, modifier = Modifier.fillMaxWidth())
                Chip(
                    onClick = { onSend(WatchLink.LIGHTS) }, label = { Text("Flash the lights") },
                    colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth(),
                )
                Chip(
                    onClick = { onSend(WatchLink.LOCATE) }, label = { Text("Update location") },
                    colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth(),
                )
                car?.note?.let { Text(it, color = if (car.noteOk) Green else Red, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally)) }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
fun UnlockScreen(name: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text("Unlock $name?", textAlign = TextAlign.Center, fontSize = 18.sp)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Round(null, "Cancel", Color.White, onCancel)
            Round(R.drawable.ic_w_lock_open, "Unlock", Red, onConfirm)
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
private fun Round(@DrawableRes icon: Int?, label: String, tint: Color, onClick: () -> Unit) {
    Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = onClick, colors = ButtonDefaults.secondaryButtonColors()) {
            if (icon != null) Icon(painterResource(icon), label, Modifier.size(24.dp), tint = tint) else Text("✕")
        }
        Text(label, fontSize = 12.sp, color = Muted, maxLines = 1)
    }
}

@Composable
private fun Line(label: String, value: String, color: Color = Color.White) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 6.dp)) {
        Text(label, color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = color, fontSize = 14.sp)
    }
}
