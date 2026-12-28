package io.github.alamo3.openblue.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.api.LiveTrip
import io.github.alamo3.openblue.api.TripMath
import io.github.alamo3.openblue.work.LiveTripData
import io.github.alamo3.openblue.work.LiveTripState
import kotlin.math.roundToInt

/** The trip as it's driven: the next stop, the battery against the plan, changes to the plan, and the warm-up reminder. */
@Composable
internal fun TripDriveScreen(vm: MainViewModel, t: LiveTripData) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val plan = t.plan
    val miles = vm.units.miles
    fun far(mi: Double) = if (miles) "${mi.roundToInt()} mi" else "${(mi * 1.609344).roundToInt()} km"
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
    val now = System.currentTimeMillis()

    // Without the background service (no location permission for it), follow the phone while this screen is open.
    LaunchedEffect(t.tracking) {
        if (!t.tracking && Finder.allowed(context)) Finder.location(context).collect { LiveTripState.position(it.latitude, it.longitude) }
    }

    val nextIndex = LiveTrip.nextStop(plan, t.mile)
    val next = nextIndex?.let { plan.stops[it] }
    val target = next?.charger?.mile ?: plan.road.miles
    val arrive = LiveTrip.arriveAt(plan, t.mile, t.soc, target)
    val planned = next?.arrive?.toDouble() ?: plan.arrive.toDouble()
    val minutes = (target - t.mile) / plan.road.miles * plan.minutes
    val diff = (arrive - planned).roundToInt()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("On the way to ${t.destination}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Text(
                if (t.arrived) "You've arrived" else "Next: " + (next?.charger?.station?.name ?: t.destination),
                style = MaterialTheme.typography.headlineSmall,
            )
        }

        Panel {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("In", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Text(far(target - t.mile), style = MaterialTheme.typography.displaySmall)
                    Text("about ${time.format(java.util.Date(now + (minutes * 60_000).toLong()))}", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    Text("Arrive with", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Text("${arrive.roundToInt()}%", style = MaterialTheme.typography.displaySmall, color = if (arrive >= 10) app.charge else app.alert)
                    Text(
                        when {
                            diff > 0 -> "$diff% better than planned"
                            diff < 0 -> "${-diff}% below the plan"
                            else -> "as planned"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = if (diff >= 0) app.charge else app.warn,
                    )
                }
            }
            Text(
                listOfNotNull(
                    t.carSoc?.let { soc -> t.carAt?.let { "From the car ${relativeTime(java.util.Date(it))}: $soc% at ${time.format(java.util.Date(it))}." } }
                        ?: "The car hasn't reported since you left, so this follows the plan from where your phone is.",
                    t.nextCheck?.let { "Next check ${time.format(java.util.Date(it))}." },
                    if (!t.tracking) "Keep this screen open: without location access the trip isn't followed in the background." else null,
                    if (t.offRoute > 3) "You're about ${far(t.offRoute)} off the planned route." else null,
                ).joinToString(" "),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )
        }

        t.suggestion?.let { s ->
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(app.warn.copy(alpha = 0.14f)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(s.text, style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { BigButton(s.accept, scheme.onSurface, scheme.surface) { LiveTripState.accept() } }
                    Box(Modifier.weight(1f)) { BigButton(s.keep, scheme.surfaceContainerHigh, scheme.onSurface) { LiveTripState.dismiss() } }
                }
            }
        }

        Panel {
            Text("Battery so far · dashed line is the plan", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            SoFarGraph(t)
            Text("The plan is worked out again when the car is ${LiveTrip.REPLAN_PCT}% off it, or the next stop's plugs change.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }

        if (t.warmNow != null && next != null && t.warmNow == next.charger.station.id) {
            Panel {
                Text("Warm the battery now", style = MaterialTheme.typography.titleMedium)
                Text(
                    "About ${minutes.roundToInt()} min to ${next.charger.station.name}. Set it as the car's navigation destination, or turn on Battery Conditioning in the car's EV settings.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }
        }

        if (t.tracking) Text(
            "Your lock screen shows the next stop and the arrival time. Google Maps keeps the turn-by-turn.",
            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp),
        )
        BigButton("Open in Google Maps", scheme.surfaceContainerHigh, scheme.onSurface) {
            val rest = LiveTrip.stopsAfter(plan, t.mile).map { it.charger.station.lat to it.charger.station.lon }
            val end = plan.road.points.last()
            val url = TripMath.mapsLink(null, end, rest)
            val maps = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage("com.google.android.apps.maps")
            runCatching { context.startActivity(maps) }.onFailure { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }
        }
        BigButton("End trip", scheme.surfaceContainerHigh, app.alert) { LiveTripState.end(context) }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/** The plan as a dashed line, and the battery so far over it. */
@Composable
private fun SoFarGraph(t: LiveTripData) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val plan = t.plan
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).semantics {
            contentDescription = "Battery ${t.soc.roundToInt()}% now against ${LiveTrip.plannedAt(plan, t.mile).roundToInt()}% planned at this point"
        },
    ) {
        val left = 4.dp.toPx()
        val right = size.width - 4.dp.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 8.dp.toPx()
        val total = plan.road.miles.coerceAtLeast(0.1)
        fun x(m: Double) = left + (m / total).toFloat() * (right - left)
        fun y(p: Double) = bottom - (p.coerceIn(0.0, 100.0) / 100).toFloat() * (bottom - top)
        drawLine(app.hairline, Offset(left, bottom), Offset(right, bottom), 1.dp.toPx())
        val dashed = Path()
        plan.battery.forEachIndexed { i, l ->
            val prev = plan.battery.getOrNull(i - 1)
            if (prev == null || (l.soc - prev.soc > 3 && l.mile - prev.mile < 0.01)) dashed.moveTo(x(l.mile), y(l.soc)) else dashed.lineTo(x(l.mile), y(l.soc))
        }
        drawPath(dashed, scheme.onSurfaceVariant, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        val points = t.trail + io.github.alamo3.openblue.api.Level(t.mile, t.soc)
        val line = Path()
        points.forEachIndexed { i, l -> if (i == 0) line.moveTo(x(l.mile), y(l.soc)) else line.lineTo(x(l.mile), y(l.soc)) }
        drawPath(line, app.charge, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(app.charge, 5.dp.toPx(), Offset(x(t.mile), y(t.soc)))
    }
}
