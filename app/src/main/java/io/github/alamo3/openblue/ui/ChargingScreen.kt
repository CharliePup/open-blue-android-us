package io.github.alamo3.openblue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import io.github.alamo3.openblue.MainViewModel
import kotlin.math.roundToInt

/**
 * Charging: battery and charge state, the charge port door, AC and DC charge limits, and battery
 * preconditioning for faster DC fast charging.
 */
@Composable
fun ChargingScreen(vm: MainViewModel, onBack: () -> Unit, open: (Route) -> Unit = {}) {
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme

    // Charge limits, held here so the Save bar can float over the whole screen.
    val savedAc = st?.chargeLimitAc ?: 80
    val savedDc = st?.chargeLimitDc ?: 80
    var ac by remember { mutableIntStateOf(savedAc) }
    var dc by remember { mutableIntStateOf(savedDc) }
    // Follow the car when its limits change (after saving, or set in the car).
    LaunchedEffect(savedAc, savedDc) {
        ac = savedAc
        dc = savedDc
    }
    val changed = ac != savedAc || dc != savedDc

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Charging", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp),
        ) {
            Freshness(st?.updatedAt, Modifier.padding(bottom = 8.dp))
            vm.session?.let { SessionCard(vm, it) }
            // Level, state and the start button in one card.
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(scheme.surfaceContainer).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val range = st?.range?.let { vm.units.distanceText(it.toDouble(), st.rangeUnit) }
                ChargeGauge(st, range)
                if (st?.charging == true) ThisCharge(vm, st)
                // Start and stop: only the US API has these for ordinary (not paid in-app) charging.
                if (vm.isUs) {
                    val on = st?.charging == true
                    Spacer(Modifier.height(16.dp))
                    BigButton(
                        if (on) "Stop Charging" else "Start Charging",
                        if (on) app.alert else scheme.primary,
                        if (on) Color.Black else scheme.onPrimary,
                        enabled = vm.canAct,
                    ) { vm.carCharging(!on) }
                }
            }

            Column(Modifier.fillMaxWidth().padding(top = 14.dp).clip(MaterialTheme.shapes.extraLarge).background(scheme.surfaceContainer).padding(16.dp)) {
                Text("Charge limits", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Charging stops at these levels. A lower everyday AC limit is easier on the battery; " +
                        "set it to 100% before a long trip.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                LimitSlider("AC (home and public Level 2)", ac) { ac = it }
                LimitSlider("DC fast charging", dc) { dc = it }
            }

            LinkRow(Icons.Rounded.ReceiptLong, "Charging log", "Energy and estimated cost of each charge", Modifier.padding(top = 14.dp)) { open(Route.ChargeLog) }
            // US accounts have no in-app charging from Hyundai; chargers come from the government's list.
            if (vm.isUs) LinkRow(Icons.Rounded.Map, "Find a charger", "Nearby stations on a map, with directions", Modifier.padding(top = 10.dp)) { open(Route.Chargers) }

            // Charge port — hidden for Hyundai USA (no such control on the US API yet).
            if (!vm.isUs) {
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 20.dp))
            SectionTitle("Charge port")
            val portOpen = st?.chargePortOpen
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when (portOpen) { true -> "Open"; false -> "Closed"; null -> "State unknown" },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (st?.pluggedIn == true) "A cable is plugged in" else "Rear right, behind the wheel",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                if (portOpen == null) {
                    // The car doesn't say which way it is, so offer both.
                    ActionPill("Close", enabled = vm.canAct, primary = false) { vm.chargePort(open = false) }
                    Spacer(Modifier.width(8.dp))
                    ActionPill("Open", enabled = vm.canAct) { vm.chargePort(open = true) }
                } else {
                    ActionPill(if (portOpen) "Close" else "Open", enabled = vm.canAct) { vm.chargePort(open = !portOpen) }
                }
            }
            }

            // Preconditioning — hidden for Hyundai USA (not on the US API yet).
            if (!vm.isUs) {
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 20.dp))
            SectionTitle("Battery preconditioning")
            val pre = st?.preconditioning
            SettingSwitch(
                "Precondition battery",
                "Brings the battery to the right temperature so DC fast charging is quicker, " +
                    "especially in the cold. Uses some energy; best started about 30 minutes before you plug in." +
                    if (pre == null) " The car doesn't report whether it's on." else "",
                pre == true,
            ) { on -> if (vm.canAct) vm.batteryPreconditioning(on) }
            }

            // Hyundai's charging service (read-only for now); Kia has no in-app charging.
            if (vm.brand.hasInAppCharging) {
                HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
                SectionTitle("Public charging")
                PublicCharging(vm, open)
            }
        }
    }

    // Save appears only once a limit has changed. It stays a button rather than saving on release,
    // because the US service allows only a few requests a day.
    androidx.compose.animation.AnimatedVisibility(
        visible = changed,
        enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(scheme.primary).padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("AC $ac% · DC $dc%", style = MaterialTheme.typography.titleSmall, color = scheme.onPrimary, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = { ac = savedAc; dc = savedDc }) { Text("Undo", color = scheme.onPrimary.copy(alpha = 0.8f)) }
            androidx.compose.material3.TextButton(onClick = { vm.setChargeLimits(ac, dc) }, enabled = vm.canAct) {
                Text("Save limits", color = scheme.onPrimary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    }
}

@Composable
private fun PublicCharging(vm: MainViewModel, open: (Route) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { vm.loadChargeService() }
    val service = vm.chargeService
    val error = vm.chargeServiceError
    when {
        service != null -> {
            val plan = service.plans.firstOrNull()
            DetailRow(
                "Plan",
                plan?.let { p -> listOfNotNull(p.name, p.end?.let { "until ${shortDate(it)}" }).joinToString(", ") }
                    ?: if (service.inAppCharging) "Pay as you go" else "Not set up",
            )
            DetailRow(
                "Payment",
                when {
                    service.cards.isNotEmpty() -> service.cards.joinToString { it.label }
                    service.cardRegistered -> "Card on file"
                    else -> "No card yet"
                },
            )
            if (!service.inAppCharging) {
                Text(
                    "Hyundai's in-app charging isn't turned on for this account. Set it up in the official app " +
                        "(payment card and plan); it then shows up here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
        error != null -> {
            var details by remember { mutableStateOf(false) }
            Text(
                "Couldn't load Hyundai's charging service: $error. Tap for details.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.clickable { details = true },
            )
            if (details) {
                val text = vm.chargeServiceDetails ?: "No request was recorded."
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { details = false },
                    title = { Text("Charging service details") },
                    text = {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(
                                text,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                            )
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { Text("Copy") }
                    },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { details = false }) { Text("Close") } },
                )
            }
        }
        else -> Text("Loading…", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
    NavRow(Icons.Rounded.Map, "Find chargers", "Nearby stations with live availability and prices", onClick = { open(Route.Chargers) })
    NavRow(Icons.Rounded.Route, "Plan a trip", if (vm.isUs) "Range, charging stops and Google Maps" else "Route with charging stops, from Hyundai's EV route planner", onClick = { open(Route.Trip) })
    NavRow(Icons.Rounded.ReceiptLong, "Charging history", "Sessions paid through the app, with receipts", onClick = { open(Route.ChargeHistory) })
}

/** yyyyMMdd (or yyyy-MM-dd…) to "Mar 4, 2027"; anything else as is. */
private fun shortDate(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    if (digits.length < 8) return raw
    return runCatching {
        java.time.LocalDate.parse(digits.take(8), java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"))
            .format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.getDefault()))
    }.getOrDefault(raw)
}

@Composable
private fun LimitSlider(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.EvStation, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("$value%", style = MaterialTheme.typography.titleMedium)
    }
    // 50 to 100 in steps of 10, as the car allows.
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(((it / 10f).roundToInt() * 10).coerceIn(50, 100)) },
        valueRange = 50f..100f,
        steps = 4,
        colors = SliderDefaults.colors(
            thumbColor = MaterialTheme.colorScheme.primary,
            activeTrackColor = AppTheme.colors.charge,
            inactiveTrackColor = AppTheme.colors.hairline,
            activeTickColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.6f),
            inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        ),
    )
}

@Composable
internal fun ActionPill(label: String, enabled: Boolean = true, primary: Boolean = true, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (primary) scheme.primary else scheme.surfaceContainerHigh
    val fg = if (primary) scheme.onPrimary else scheme.onSurface
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (enabled) bg else bg.copy(alpha = 0.4f))
            .pressable(enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (enabled) fg else fg.copy(alpha = 0.6f))
    }
}

/** A paid charge started from the app: live energy, power and cost, and a stop button. */
@Composable
private fun SessionCard(vm: MainViewModel, session: io.github.alamo3.openblue.api.ActiveSession) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    var confirmStop by remember { mutableStateOf(false) }
    // Poll while the screen is open.
    LaunchedEffect(session.paymentId) {
        vm.refreshSession(refresh = true)
        while (true) {
            kotlinx.coroutines.delay(20_000)
            vm.refreshSession()
        }
    }
    val st = vm.sessionStatus
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp)
            .clip(MaterialTheme.shapes.large)
            .background(app.charge.copy(alpha = 0.12f))
            .padding(16.dp),
    ) {
        Text("Charging at ${session.stationName}", style = MaterialTheme.typography.titleMedium)
        Text(
            listOfNotNull(session.charger, "started ${relativeTime(java.util.Date(session.startedAt))}").joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SessionFigure("Energy", st?.kwh?.let { "%.1f kWh".format(it) } ?: "–", Modifier.weight(1f))
            SessionFigure("Power", st?.powerKw?.let { "${it.roundToInt()} kW" } ?: "–", Modifier.weight(1f))
            SessionFigure("Cost", st?.cost?.let { "$%.2f".format(it) } ?: "–", Modifier.weight(1f))
        }
        st?.minutesLeft?.let {
            Text("About ${formatMinutes(it)} to the limit", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.End) {
            ActionPill("Done", enabled = true, primary = false) { vm.dismissSession() }
            if (session.stopAllowed) {
                Spacer(Modifier.width(8.dp))
                ActionPill(if (vm.sessionBusy) "Stopping…" else "Stop charging", enabled = !vm.sessionBusy) { confirmStop = true }
            }
        }
        if (!session.stopAllowed) {
            Text(
                "This charger can't be stopped from the app; stop it on the charger or by unlocking the car.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    if (confirmStop) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop charging?") },
            text = { Text("The session at ${session.stationName} ends and you're billed for what's been used.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmStop = false; vm.stopCharge() }) { Text("Stop", color = app.alert) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmStop = false }) { Text("Keep charging") } },
        )
    }
}

@Composable
private fun SessionFigure(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * The battery as a 270° arc: filled to the level, lightly filled on to the limit, with a tick at
 * the limit. Green while charging, with the power and the time it reaches the limit in the middle.
 */
@Composable
internal fun ChargeGauge(st: CarStatus?, range: String?) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val charging = st?.charging == true
    // The car doesn't say AC or DC; over 25 kW can only be DC fast charging (as the charging log judges it).
    val dcNow = charging && (st?.chargeKw ?: 0.0) > 25
    val limit = (if (dcNow) st?.chargeLimitDc else st?.chargeLimitAc) ?: st?.chargeLimitDc
    val level by androidx.compose.animation.core.animateFloatAsState((st?.battery ?: 0) / 100f, FILL, label = "gauge")
    val fill = if (charging) app.charge else if ((st?.battery ?: 100) <= 15) app.alert else scheme.primary
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.matchParentSize().padding(14.dp)) {
                val w = 16.dp.toPx()
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val start = 135f
                val sweep = 270f
                drawArc(app.hairline, start, sweep, false, style = stroke)
                if (limit != null) drawArc(fill.copy(alpha = 0.22f), start, sweep * limit / 100f, false, style = stroke)
                drawArc(fill, start, sweep * level, false, style = stroke)
                if (limit != null) {
                    val a = Math.toRadians((start + sweep * limit / 100f).toDouble())
                    val r = size.minDimension / 2
                    val c = center
                    drawLine(
                        scheme.onSurface,
                        androidx.compose.ui.geometry.Offset(c.x + ((r - w) * kotlin.math.cos(a)).toFloat(), c.y + ((r - w) * kotlin.math.sin(a)).toFloat()),
                        androidx.compose.ui.geometry.Offset(c.x + ((r + w / 2) * kotlin.math.cos(a)).toFloat(), c.y + ((r + w / 2) * kotlin.math.sin(a)).toFloat()),
                        strokeWidth = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(st?.battery?.let { "$it%" } ?: "–", style = MaterialTheme.typography.displayMedium)
                if (charging) {
                    st?.chargeKw?.let { Text(powerText(it), style = MaterialTheme.typography.titleLarge, color = app.charge) }
                    val done = st?.let { finishTime(it) }
                    if (done != null) Text(
                        (limit?.let { "$it% by " } ?: "Done by ") + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(done),
                        style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                    )
                } else if (range != null) {
                    Text(range, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
        if (charging) {
            if (range != null) Text("$range of range", style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
        } else if (st != null) {
            Text(
                chargingLine(st) + (limit?.let { " · limit $it%" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * This charge so far, from the charging log: energy added, how far the level has come, and the
 * cost at your price; then the power the car reported while charging, when there are enough readings.
 */
@Composable
private fun ThisCharge(vm: MainViewModel, st: CarStatus) {
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val now = System.currentTimeMillis()
    val session = vm.chargeLog.lastOrNull()?.takeIf { now - it.end < 6 * 3600_000L && it.to > it.from }
    if (session != null) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChargeFigure("Added", "%.1f kWh".format(session.kwh), Modifier.weight(1f))
            ChargeFigure("Level", "${session.from}% → ${session.to}%", Modifier.weight(1f))
            ChargeFigure("Cost", session.cost?.let { java.text.NumberFormat.getCurrencyInstance().format(it) } ?: "–", Modifier.weight(1f))
        }
    }
    val since = session?.after ?: (now - 12 * 3600_000L)
    val points = vm.history.filter { it.at >= since && it.charging && it.kw != null }.map { it.at to it.kw!! }
    if (points.size >= 3) {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(MaterialTheme.shapes.medium).background(scheme.surfaceContainerHigh).padding(12.dp)) {
            Text("Power this charge", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            val hi = (points.maxOf { it.second }).coerceAtLeast(1.0)
            val t0 = points.first().first
            val t1 = points.last().first.coerceAtLeast(t0 + 1)
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(56.dp).padding(top = 6.dp)) {
                fun x(t: Long) = (t - t0).toFloat() / (t1 - t0) * size.width
                fun y(k: Double) = size.height - (k / hi).toFloat() * size.height
                val line = androidx.compose.ui.graphics.Path().apply {
                    points.forEachIndexed { i, (t, k) -> if (i == 0) moveTo(x(t), y(k)) else lineTo(x(t), y(k)) }
                }
                val area = androidx.compose.ui.graphics.Path().apply {
                    addPath(line)
                    lineTo(x(points.last().first), size.height)
                    lineTo(x(points.first().first), size.height)
                    close()
                }
                drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(app.charge.copy(alpha = 0.35f), androidx.compose.ui.graphics.Color.Transparent)))
                drawPath(line, app.charge, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            Text("Up to ${powerText(hi)}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChargeFigure(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}
