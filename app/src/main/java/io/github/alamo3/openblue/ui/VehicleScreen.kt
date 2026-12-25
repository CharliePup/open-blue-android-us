package io.github.alamo3.openblue.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.api.SeatLevel

@Composable
fun VehicleScreen(vm: MainViewModel, onBack: () -> Unit) {
    val st = vm.status?.let { CarStatus.from(it, vm.tempTable) }
    val app = AppTheme.colors
    val caps = vm.caps
    val v = vm.vehicle

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vehicle", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp)) {
            if (st == null) {
                Text("No status yet. Pull down on the home screen to load it.", style = MaterialTheme.typography.bodyLarge)
                return@Column
            }
            fun state(open: Boolean) = if (open) "Open" else "Closed"

            Freshness(st.updatedAt)
            CarFromAbove(st, vm.carBody, vm.carPaint)

            SectionTitle("Doors and windows")
            DetailRow("Locks", when (st.locked) { true -> "Locked"; false -> "Unlocked"; null -> "Unknown" },
                if (st.locked == false) app.alert else MaterialTheme.colorScheme.onSurface)
            DetailRow("Doors", if (st.openDoors.isEmpty()) "Closed" else "Open: ${st.openDoors.joinToString()}",
                if (st.openDoors.isEmpty()) MaterialTheme.colorScheme.onSurface else app.alert)
            DetailRow("Windows", if (st.openWindows.isEmpty()) "Closed" else "Open: ${st.openWindows.joinToString()}",
                if (st.openWindows.isEmpty()) MaterialTheme.colorScheme.onSurface else app.alert)
            DetailRow("Trunk", state(st.trunkOpen), if (st.trunkOpen) app.alert else MaterialTheme.colorScheme.onSurface)
            DetailRow("Frunk", state(st.frunkOpen), if (st.frunkOpen) app.alert else MaterialTheme.colorScheme.onSurface)

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Battery and charging")
            DetailRow("Battery", st.battery?.let { "$it%" } ?: "Unknown")
            DetailRow("Range", st.range?.let { vm.units.distanceText(it.toDouble(), st.rangeUnit) } ?: "Unknown")
            DetailRow("Charging", chargingLine(st), if (st.charging) app.charge else MaterialTheme.colorScheme.onSurface)
            st.chargeKw?.let { DetailRow("Charging speed", powerText(it), app.charge) }
            if (st.chargeLimitAc != null) DetailRow("Charge limit, AC", "${st.chargeLimitAc}%")
            if (st.chargeLimitDc != null) DetailRow("Charge limit, DC fast", "${st.chargeLimitDc}%")
            DetailRow("Battery pre-conditioning", when (st.preconditioning) { true -> "On"; false -> "Off"; null -> "Not reported" })
            st.battery12v?.let { DetailRow("12V battery", twelveVolt(it), if (it < 50) app.alert else MaterialTheme.colorScheme.onSurface) }

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Cabin")
            DetailRow("Climate", if (st.climateOn) "On" else "Off")
            DetailRow("Heated wheel", if (st.wheelHeat) "On" else "Off")
            listOf("Driver seat", "Passenger seat", "Rear left seat", "Rear right seat").forEachIndexed { i, name ->
                DetailRow(name, SeatLevel.statusLabel(st.seats.getOrNull(i)))
            }

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Defrosters")
            DetailRow("Front defroster", if (st.defrost) "On" else "Off")
            DetailRow("Rear & side mirrors", if (st.rearHeat) "On" else "Off")

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Lights")
            listOf("Headlights" to st.headlightFault, "Tail lights" to st.tailLightFault, "Turn signal lights" to st.turnSignalFault).forEach { (name, fault) ->
                DetailRow(name, when (fault) { true -> "Check"; false -> "Working"; null -> "Not reported" },
                    if (fault == true) app.alert else MaterialTheme.colorScheme.onSurface)
            }

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Car")
            DetailRow("Tire pressure", if (st.tireWarning) "Check tires" else "OK", if (st.tireWarning) app.alert else MaterialTheme.colorScheme.onSurface)
            (st.odometer ?: caps.odometer)?.let { DetailRow("Odometer", vm.units.distanceText(it, if (caps.odometerUnit == 3) "mi" else "km")) }
            DetailRow("Washer fluid", if (st.washerLow) "Low" else "OK", if (st.washerLow) app.alert else MaterialTheme.colorScheme.onSurface)
            DetailRow("Brake fluid", if (st.brakeFluidLow) "Check" else "OK", if (st.brakeFluidLow) app.alert else MaterialTheme.colorScheme.onSurface)
            DetailRow("Key fob battery", if (st.keyBatteryLow) "Low" else "OK", if (st.keyBatteryLow) app.alert else MaterialTheme.colorScheme.onSurface)
            if (v != null) DetailRow("Model", listOfNotNull(v.year, v.model.ifBlank { null }, caps.trim).joinToString(" "))
            if (v != null) CopyRow("VIN", v.vin)

            Spacer(Modifier.height(16.dp))
            Text(
                "Last reported by the car ${relativeTime(st.updatedAt)}. To ask the car directly, wake it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { vm.wakeCar() }, enabled = vm.canAct, modifier = Modifier.padding(top = 12.dp)) {
                Text("Wake car for live status")
            }
        }
    }
}

/** The car seen from above: each tire's pressure at its corner, anything open marked in red. */
@Composable
private fun CarFromAbove(st: CarStatus, body: CarBody, paint: CarPaint) {
    val app = AppTheme.colors
    Box(Modifier.fillMaxWidth().height(400.dp).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(150.dp, 324.dp)) {
            Image(painterResource(body.topIn(paint)), "Your car from above", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                fun mark(x: Float, y: Float, length: Float) = drawRoundRect(
                    app.alert, Offset(w * x - 4.dp.toPx(), h * y), Size(8.dp.toPx(), h * length), CornerRadius(4.dp.toPx()),
                )
                // Doors down each side: front from 38%, rear from 57%.
                val doors = listOf("front left" to (0.08f to 0.38f), "front right" to (0.92f to 0.38f), "rear left" to (0.08f to 0.57f), "rear right" to (0.92f to 0.57f))
                doors.forEach { (name, at) ->
                    if (name in st.openDoors) mark(at.first, at.second, 0.17f)
                    if (name in st.openWindows) mark(if (at.first < 0.5f) at.first + 0.11f else at.first - 0.11f, at.second + 0.04f, 0.09f)
                }
                fun lid(y: Float) = drawRoundRect(app.alert, Offset(w * 0.2f, h * y), Size(w * 0.6f, 8.dp.toPx()), CornerRadius(4.dp.toPx()))
                if (st.frunkOpen) lid(0.03f)
                if (st.trunkOpen) lid(0.95f)
            }
            // What's where: the 12 V battery under the hood, the big battery in the floor, the port at the right rear.
            @Composable
            fun Tag(text: String, alert: Boolean, modifier: Modifier) = Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                color = if (alert) app.alert else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = modifier
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f), MaterialTheme.shapes.small)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            st.battery12v?.let { Tag("12V ${twelveVolt(it)}", it < 50, Modifier.align(Alignment.TopCenter).padding(top = 52.dp)) }
            Tag(
                when (st.locked) { true -> "Locked"; false -> "Unlocked"; null -> "Lock unknown" },
                st.locked == false, Modifier.align(Alignment.Center).padding(bottom = 24.dp),
            )
            st.battery?.let { Tag("Battery $it%", it <= 20, Modifier.align(Alignment.Center).padding(top = 48.dp)) }
        }
        Text(
            when { st.charging -> "Port · Charging"; st.pluggedIn -> "Port · Plugged in"; st.chargePortOpen == true -> "Port · Open"; else -> "Port" },
            style = MaterialTheme.typography.labelLarge,
            color = if (st.charging) app.charge else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.BottomEnd)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart, Alignment.BottomEnd).forEachIndexed { i, corner ->
            val low = st.tireLow.getOrNull(i) == true
            Column(
                Modifier.align(corner).padding(vertical = 60.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    st.tirePsi.getOrNull(i)?.toString() ?: if (low) "Low" else "–",
                    style = MaterialTheme.typography.headlineSmall, color = if (low) app.alert else MaterialTheme.colorScheme.onSurface,
                )
                Text("psi", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
