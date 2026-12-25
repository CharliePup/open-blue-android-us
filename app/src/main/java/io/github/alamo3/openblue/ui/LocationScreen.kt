package io.github.alamo3.openblue.ui

import android.Manifest
import android.content.Intent
import android.location.Location
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.location.Geocoder
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

/** Where the car is, on a map, with walking directions in Google Maps. */
@Composable
fun LocationScreen(vm: MainViewModel, onBack: () -> Unit, find: Boolean = false) {
    val loc = vm.location
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    // Ask the car once when there's nothing to show yet.
    LaunchedEffect(Unit) { if (vm.location == null) vm.locate() }

    val address by produceState<String?>(null, loc?.lat, loc?.lon) {
        value = if (loc == null || !Geocoder.isPresent()) null else withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                Geocoder(context, Locale.getDefault()).getFromLocation(loc.lat, loc.lon, 1)?.firstOrNull()?.let { a ->
                    listOfNotNull(
                        listOfNotNull(a.subThoroughfare, a.thoroughfare).joinToString(" ").takeIf { it.isNotBlank() },
                        a.locality,
                    ).joinToString(", ").takeIf { it.isNotBlank() }
                }
            }.getOrNull()
        }
    }

    var finding by rememberSaveable { mutableStateOf(find) }
    if (finding && loc != null) {
        FindCarLive(loc.lat, loc.lon, vm.units.miles, onClose = { if (find) onBack() else finding = false })
        return
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Location", onBack)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            CarMap(loc?.let { MapCar(it.lat, it.lon, it.heading) }, Modifier.fillMaxSize(), fitKey = loc?.fetchedAt)
            if (loc == null) {
                Text(
                    if (vm.progress != null) "Asking the car where it is…" else "Location unknown",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        Column(Modifier.fillMaxWidth().padding(20.dp).padding(bottom = 96.dp)) {
            Text(address ?: loc?.let { "%.5f, %.5f".format(Locale.US, it.lat, it.lon) } ?: "–", style = MaterialTheme.typography.titleLarge)
            Text(
                loc?.let { (if (it.fetchedAt == vm.parkedAt) "Parking spot saved by your phone " else "Located ") + relativeTime(Date(it.fetchedAt)) } ?: "Not located yet",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            if (loc != null) {
                androidx.compose.material3.TextButton(
                    onClick = { vm.changeHome(vm.carAtHome != true) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                ) {
                    Text(
                        when {
                            vm.carAtHome == true -> "This is Home · Remove"
                            vm.home != null -> "Move Home here"
                            else -> "Save as Home"
                        },
                    )
                }
                androidx.compose.material3.TextButton(
                    onClick = { vm.changeWork(vm.carAtWork != true) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                ) {
                    Text(
                        when {
                            vm.carAtWork == true -> "This is Work · Remove"
                            vm.work != null -> "Move Work here"
                            else -> "Save as Work"
                        },
                    )
                }
            } else Spacer(Modifier.height(16.dp))
            BigButton(Icons.Rounded.MyLocation, "Find my car", primary = true, enabled = loc != null, modifier = Modifier.fillMaxWidth()) { finding = true }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton(Icons.Rounded.Directions, "Google Maps", primary = false, enabled = loc != null, modifier = Modifier.weight(1f)) {
                    loc ?: return@BigButton
                    // Google Maps if it's installed (walking), otherwise any maps app.
                    val gmaps = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${loc.lat},${loc.lon}&travelmode=walking"),
                    ).setPackage("com.google.android.apps.maps")
                    val any = Intent(Intent.ACTION_VIEW, Uri.parse("geo:${loc.lat},${loc.lon}?q=${loc.lat},${loc.lon}(Car)"))
                    runCatching { context.startActivity(gmaps) }.onFailure { runCatching { context.startActivity(any) } }
                }
                BigButton(Icons.Rounded.MyLocation, if (loc == null) "Locate" else "Locate again", primary = false, enabled = vm.canAct, modifier = Modifier.weight(1f)) {
                    vm.locate()
                }
            }
        }
    }
}

@Composable
private fun BigButton(icon: ImageVector, label: String, primary: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (primary) scheme.primary else scheme.surfaceContainerHigh
    val fg = if (primary) scheme.onPrimary else scheme.onSurface
    Row(
        modifier
            .clip(CircleShape)
            .background(if (enabled) bg else bg.copy(alpha = 0.4f))
            .pressable(enabled, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg)
    }
}

/** Follows the phone's position and compass and points the way to the car. */
@Composable
private fun FindCarLive(lat: Double, lon: Double, miles: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(Finder.allowed(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { allowed = Finder.allowed(context) }
    LaunchedEffect(Unit) {
        if (!allowed) ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    val here by produceState<Location?>(null, allowed) { if (allowed) Finder.location(context).collect { value = it } }
    val heading by produceState<Float?>(null) { Finder.heading(context).collect { value = it } }
    // The screen stays on while you walk.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(onBack = onClose)
    val me = here
    FindCarView(
        metres = me?.let { Finder.metres(it, lat, lon) },
        arrow = me?.let { m -> heading?.let { Finder.arrow(m, lat, lon, it) } },
        accuracy = me?.accuracy,
        miles = miles,
        allowed = allowed,
        onClose = onClose,
    )
}

@Composable
internal fun FindCarView(metres: Float?, arrow: Float?, accuracy: Float?, miles: Boolean, allowed: Boolean, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // Within the phone's own margin of error, the arrow means nothing.
    val there = metres != null && metres < 8f
    val tint = if (there) AppTheme.colors.charge else scheme.primary
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Find my car", onClose)
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(bottom = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(240.dp).clip(CircleShape).background(scheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                Icon(
                    if (there) Icons.Rounded.DirectionsCar else Icons.Rounded.Navigation, contentDescription = "Direction to the car",
                    tint = if (arrow == null && !there) tint.copy(alpha = 0.3f) else tint,
                    modifier = Modifier.size(160.dp).rotate(if (there) 0f else arrow ?: 0f),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(metres?.let { findDistance(it, miles) } ?: "–", style = MaterialTheme.typography.displayLarge)
            Text(
                when {
                    !allowed -> "Allow location for the app to guide you"
                    metres == null -> "Finding your position…"
                    there -> "You're at the car"
                    else -> "Hold the phone flat and follow the arrow"
                },
                style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            accuracy?.let {
                Text("Your position is accurate to about ${findDistance(it, miles)}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
