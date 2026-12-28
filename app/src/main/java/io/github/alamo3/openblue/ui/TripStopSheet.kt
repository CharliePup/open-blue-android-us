package io.github.alamo3.openblue.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.TripModel
import io.github.alamo3.openblue.api.ChargeCurve
import io.github.alamo3.openblue.api.ChargerGrade
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.TripMath
import io.github.alamo3.openblue.api.TripWeather
import kotlin.math.roundToInt

/** A charging stop in full: its grade, plugs, this charge on the car's curve, the warm-up reminder and its backup. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripStopSheet(trip: TripModel, plan: RoutePlan, index: Int, miles: Boolean, packKwh: Double, onDismiss: () -> Unit) {
    val stop = plan.stops.getOrNull(index) ?: return
    val st = stop.charger.station
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    fun distance(mi: Double) = if (miles) "%.1f mi".format(mi) else "%.1f km".format(mi * 1.609344)
    val arriveAt = trip.departs + (trip.minutesTo(plan, index) * 60_000).toLong()
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = app.sheet) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text("Stop ${index + 1} of ${plan.stops.size} · arrive ${time.format(java.util.Date(arriveAt))}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Text(st.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    listOfNotNull(st.address, if (stop.charger.offMiles < 0.2) "on the route" else "${distance(stop.charger.offMiles)} off the route").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }

            stop.charger.grade?.let { g -> GradeCard(g) }

            Section("Plugs")
            Card {
                st.chargers.forEach { c ->
                    val kw = c.connectors.mapNotNull { it.kw }.maxOrNull()
                    Text((c.reference ?: c.connectors.flatMap { it.types }.distinct().joinToString(", ")) + (kw?.let { " · ${it.roundToInt()} kW" } ?: ""), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp))
                }
                st.availability?.let { Text("$it when planned", style = MaterialTheme.typography.bodySmall, color = app.charge) }
                if (st.outOfService > 0) Text("${st.outOfService} out of service", style = MaterialTheme.typography.bodySmall, color = app.warn)
                if (TripMath.networkKey(st.network) == "tesla") Text("Check that this Tesla site takes other cars.", style = MaterialTheme.typography.bodySmall, color = app.warn)
            }

            Section("This charge")
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${stop.arrive}%", style = MaterialTheme.typography.headlineSmall, color = app.heat)
                    Text("  to  ", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    Text("${stop.leave}%", style = MaterialTheme.typography.headlineSmall, color = app.charge, modifier = Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${stop.minutes} min", style = MaterialTheme.typography.titleLarge)
                        Text("adds ${((stop.leave - stop.arrive) / 100.0 * packKwh).roundToInt()} kWh", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
                CurveChart(stop.arrive, stop.leave, st.maxKw ?: 50.0, st.network, packKwh)
                val price = trip.priceOf(st)
                val money = java.text.NumberFormat.getCurrencyInstance()
                val added = (stop.leave - stop.arrive).coerceAtLeast(0) / 100.0 * packKwh
                Text(
                    "About ${money.format(price.perKwh)} per kWh, so \u2248 ${money.apply { maximumFractionDigits = 0 }.format(price.cost(added))} for this charge" +
                        (if (price.sessionFee > 0) ", with a ${java.text.NumberFormat.getCurrencyInstance().format(price.sessionFee)} session fee" else "") + ".",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Estimated from ${price.from.text}. Prices change with the time of day and memberships.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Charge to", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { trip.chargeTo(index, (stop.leave - 5).coerceAtLeast(stop.arrive + 1)) }) { Icon(Icons.Rounded.Remove, "Less") }
                    Text("${stop.leave}%", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { trip.chargeTo(index, (stop.leave + 5).coerceAtMost(100)) }) { Icon(Icons.Rounded.Add, "More") }
                }
                val next = plan.stops.getOrNull(index + 1)
                Text(
                    listOfNotNull(
                        if (next != null) "Enough to reach ${next.charger.station.name} with ${next.arrive}%." else "Enough to arrive with ${plan.arrive}%.",
                        plan.problem,
                        (stop.leave > 70).takeIf { it }?.let { "Past 70% this car slows to about ${ChargeCurve.kw(72.0, st.maxKw ?: 50.0, st.network, packKwh).roundToInt()} kW." },
                        if (trip.leaves.containsKey(index)) "Set by you." else null,
                    ).joinToString(" "),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }

            Section("Arrive ready")
            Card {
                val on = st.id in trip.reminders
                val cold = TripWeather.at(plan.forecast, stop.charger.mile)?.tempF ?: plan.tempF
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Warm the battery on the way", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Reminder at ${time.format(java.util.Date(arriveAt - 30 * 60_000))}, 30 min out",
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                        )
                    }
                    Switch(on, { trip.remind(context, index, it) })
                }
                Text(
                    "Your car warms the battery itself when this charger is its navigation destination or a waypoint. The reminder says to set it there, " +
                        "or to turn on Battery Conditioning in the car's EV settings. The app can't start it from here on US accounts." +
                        (cold?.takeIf { it < 50 }?.let { " It's forecast to be ${if (it < 32) "below freezing" else "cold"} here, so a cold battery would charge slowly." } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }

            stop.backup?.let { b ->
                Section("If it's busy")
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        b.grade?.let { GradeTile(it, 26) }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            val way = b.mile - stop.charger.mile
                            Text("${b.station.name}, ${if (kotlin.math.abs(way) < 1) "nearby" else if (way > 0) "${distance(way)} on" else "${distance(-way)} back"}", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                listOfNotNull(
                                    b.station.maxKw?.let { "${it.roundToInt()} kW charger" },
                                    if (TripMath.networkKey(b.station.network) == "tesla") "tops out near ${ChargeCurve.TESLA_KW.roundToInt()} kW on this car" else null,
                                    stop.backupArrive?.let { "arrive $it%" },
                                    stop.backupMinutes?.let { if (it > 0) "+$it min" else "no extra time" },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    BigButton("Navigate here", scheme.primary, scheme.onPrimary) {
                        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${st.lat},${st.lon}")).setPackage("com.google.android.apps.maps")
                        runCatching { context.startActivity(nav) }.onFailure {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${st.lat},${st.lon}&travelmode=driving"))) }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    BigButton("Food nearby", scheme.surfaceContainerHigh, scheme.onSurface) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/food/@${st.lat},${st.lon},17z"))) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
internal fun gradeColor(letter: Char): Color {
    val app = AppTheme.colors
    return when (letter) {
        'A' -> app.charge
        'B' -> app.cool
        'C' -> app.warn
        'D' -> app.heat
        else -> app.alert
    }
}

@Composable
internal fun GradeTile(grade: ChargerGrade, size: Int) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp)).background(gradeColor(grade.letter)).semantics { contentDescription = "Grade ${grade.letter}" },
        contentAlignment = Alignment.Center,
    ) {
        Text(grade.letter.toString(), style = if (size > 32) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.labelLarge, color = Color(0xFF0B0D0F))
    }
}

@Composable
private fun GradeCard(g: ChargerGrade) {
    val app = AppTheme.colors
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GradeTile(g, 48)
            Column(Modifier.padding(start = 12.dp)) {
                Text(
                    when (g.letter) {
                        'A' -> "Reliable site"
                        'B' -> "Should be fine"
                        'C' -> "Worth a backup"
                        else -> "Check before relying on it"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text("How the grade is worked out", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        g.reasons.forEach { r ->
            Row {
                Text(if (r.good) "\u25CF" else "\u25CB", color = if (r.good) app.charge else app.warn, modifier = Modifier.padding(end = 8.dp))
                Text(r.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The car's charging speed by battery level at this charger, with this stop's part shaded and the old 3-step guess dashed. */
@Composable
private fun CurveChart(from: Int, to: Int, stationKw: Double, network: String?, packKwh: Double) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val peak = ChargeCurve.peakKw(from, to, stationKw, network, packKwh).roundToInt()
    Canvas(
        Modifier.fillMaxWidth().height(130.dp).semantics {
            contentDescription = "Charging speed by battery level. This stop charges from $from to $to percent, at up to $peak kilowatts."
        },
    ) {
        val left = 4.dp.toPx()
        val right = size.width - 4.dp.toPx()
        val top = 6.dp.toPx()
        val bottom = size.height - 6.dp.toPx()
        val maxKw = 270.0
        fun x(soc: Double) = left + (soc / 100).toFloat() * (right - left)
        fun y(kw: Double) = bottom - (kw / maxKw).toFloat().coerceIn(0f, 1f) * (bottom - top)
        drawLine(app.hairline, Offset(left, bottom), Offset(right, bottom), 1.dp.toPx())
        val shade = Path().apply {
            moveTo(x(from.toDouble()), bottom)
            for (s in from..to) lineTo(x(s.toDouble()), y(ChargeCurve.kw(s.toDouble(), stationKw, network, packKwh)))
            lineTo(x(to.toDouble()), bottom)
            close()
        }
        drawPath(shade, app.charge.copy(alpha = 0.22f))
        val line = Path()
        for (s in 0..100) {
            val p = Offset(x(s.toDouble()), y(ChargeCurve.kw(s.toDouble(), stationKw, network, packKwh)))
            if (s == 0) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
        }
        drawPath(line, app.charge, style = Stroke(2.5.dp.toPx()))
        // The planner's old guess, for comparison.
        val old = Path()
        for (s in 0..100) {
            val kw = minOf(if (s < 50) 230.0 else if (s < 80) 160.0 else 55.0, stationKw * 0.92)
            val p = Offset(x(s.toDouble()), y(kw))
            if (s == 0) old.moveTo(p.x, p.y) else old.lineTo(p.x, p.y)
        }
        drawPath(old, scheme.onSurfaceVariant, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("\u2501 This car's measured curve", style = MaterialTheme.typography.bodySmall, color = app.charge)
        Text("\u2505 The old 3-step guess", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(2.dp))
}
