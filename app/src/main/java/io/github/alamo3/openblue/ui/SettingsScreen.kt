package io.github.alamo3.openblue.ui

import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.BuildConfig
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.api.ClimateFormat
import io.github.alamo3.openblue.work.AlertKind
import io.github.alamo3.openblue.work.Notifier
import android.Manifest
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, open: (Route) -> Unit = {}, startPage: SettingsPage? = null) {
    val app = AppTheme.colors
    var page by remember { mutableStateOf(startPage) }
    if (!LocalInspectionMode.current) androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
    var editingPin by remember { mutableStateOf(false) }
    var editingWorldKey by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.changeCarPhoto(uri)
    }
    fun pickPhoto() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(page?.title ?: "Settings", { if (page == null) onBack() else page = null })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 48.dp)) {
            if (page == null) {
                SettingsPage.entries.forEach { p -> ClickRow(p.title, p.detail) { page = p } }
            }
            if (page == SettingsPage.CAR) {
            ParkingSettings(vm)
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Your car in 3D")
            CarModelPicker(vm)
            Text(
                "The IONIQ 5 and Kia EV6 have their own models. Other cars get a stand-in of their body type, with doors, frunk, tailgate and the charging cable all working.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Paint", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                CarPaint.choices(vm.carBody).forEach { p ->
                    val sel = vm.carPaint == p
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(34.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(androidx.compose.ui.graphics.Color(p.swatch))
                            .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else app.hairline, androidx.compose.foundation.shape.CircleShape)
                            .clickable { vm.changeCarPaint(p) }
                            .semantics { contentDescription = p.label },
                    )
                }
            }

            Text(
                vm.carPaint.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 16.dp))
            SectionTitle("Security")
            SettingSwitch(
                "Confirm before unlocking",
                "Ask for your fingerprint or screen lock before unlocking the car, in the app and from the widget",
                vm.confirmUnlock,
            ) { vm.changeConfirmUnlock(it) }
            SettingSwitch(
                "Unlock from the watch",
                "Lets the watch app unlock the car. The watch asks you to confirm, but not for a fingerprint.",
                vm.watchUnlock,
            ) { vm.changeWatchUnlock(it) }
            if (!vm.isKia) ClickRow("Bluelink PIN", "Used for remote commands. Change it here if you change it on Bluelink.") { editingPin = true }
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Climate")
            Picker(
                label = "Request format",
                options = ClimateFormat.entries.toList(),
                selected = vm.climateFormat,
                optionLabel = { it.label },
                onSelect = { vm.setFormat(it) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Automatic matches the official app: \"remoteControl\" for Gen3 cars, \"hvacInfo\" for older ones. " +
                    "Your car reports ${vm.caps.genHeader?.takeIf { it.isNotEmpty() } ?: vm.caps.genType ?: "an unknown generation"}, so climate starts use \"${vm.climateKey}\".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            }
            if (page == SettingsPage.NOTIFICATIONS) {
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            NotificationSettings(vm)
            }
            if (page == SettingsPage.APPEARANCE) {
            AppearanceSettings(vm)
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 16.dp))
            SectionTitle("Units")
            Picker(
                label = "Temperature",
                options = TempUnit.entries.toList(),
                selected = vm.tempUnit,
                optionLabel = { it.label },
                onSelect = { vm.changeTempUnit(it) },
                modifier = Modifier.fillMaxWidth(),
            )
            Picker(
                label = "Distance",
                options = DistanceUnit.entries.toList(),
                selected = vm.distanceUnit,
                optionLabel = { it.label },
                onSelect = { vm.changeDistanceUnit(it) },
                modifier = Modifier.fillMaxWidth(),
            )
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Home-screen widget")
            SettingSwitch(
                "Choose climate settings each time",
                "Off: the Climate button starts your last settings straight away. On: it asks which preset to use.",
                vm.widgetAskClimate,
            ) { vm.changeWidgetAskClimate(it) }
            }
            if (page == SettingsPage.ACCOUNT) {
            SectionTitle("Account")
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val photo = vm.localPhoto?.let { Uri.fromFile(it).toString() } ?: vm.caps.photoUrl
                Avatar(photo, vm.vehicle?.nickname.orEmpty(), onClick = { pickPhoto() }, size = 56.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(vm.username ?: "Unknown", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { pickPhoto() }, enabled = vm.busy == null, contentPadding = PaddingValues(0.dp)) {
                        Text("Change car photo")
                    }
                    if (vm.localPhoto != null) {
                        TextButton(onClick = { vm.removeCarPhoto() }, contentPadding = PaddingValues(0.dp)) {
                            Text("Remove photo")
                        }
                    }
                }
            }
            vm.vehicle?.let { DetailRow("Vehicle", it.nickname) }
            ClickRow("Change vehicle", "Pick another car on this account", enabled = vm.busy == null) { vm.changeVehicle() }
            CarModelPicker(vm)
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("App updates")
            SettingSwitch(
                "Update automatically",
                "Every few hours on Wi-Fi, installs the newest build from GitHub while you're not using the app (never during the engine sound). Android asks you to confirm the first one.",
                vm.updates.autoUpdate,
            ) { vm.updates.changeAutoUpdate(it) }
            val u = vm.updates.update
            val r = u.release
            // Android's "install unknown apps" permission for Open Blue: ask before downloading,
            // then carry on with the install the user was after.
            val ctx = LocalContext.current
            fun canInstall() = runCatching { io.github.alamo3.openblue.update.Updater.allowedToInstall(ctx) }.getOrDefault(true)
            var allowed by remember { mutableStateOf(canInstall()) }
            var installAfterAllow by remember { mutableStateOf(false) }
            val askInstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                allowed = canInstall()
                if (allowed && installAfterAllow) vm.updates.installUpdate()
                installAfterAllow = false
            }
            fun requestInstallPermission(thenInstall: Boolean) {
                installAfterAllow = thenInstall
                runCatching {
                    askInstall.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${ctx.packageName}")))
                }
            }
            if (!allowed) {
                ClickRow(
                    "Allow the app to install updates",
                    "Android needs this once (\"Install unknown apps\"). Turn it on, then come back.",
                ) { requestInstallPermission(thenInstall = false) }
            }
            when {
                u.downloading != null -> ClickRow("Downloading ${(u.downloading * 100).toInt()}%", "The app closes for a moment while Android installs it", enabled = false) {}
                r != null -> ClickRow("Install ${r.versionName} now", r.message.ifBlank { null }) {
                    if (canInstall()) vm.updates.installUpdate() else requestInstallPermission(thenInstall = true)
                }
                u.checking -> ClickRow("Checking…", null, enabled = false) {}
                else -> ClickRow("Check for updates", if (u.upToDate) "You have the newest build (${BuildConfig.VERSION_NAME})" else "This is ${BuildConfig.VERSION_NAME}") { vm.updates.checkForUpdate() }
            }
            (u.error ?: io.github.alamo3.openblue.update.UpdateState.lastError)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = app.alert)
            }
            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 8.dp))
            SectionTitle("Help")
            ClickRow("Show raw vehicle data", "What ${vm.brand.serviceName} reports for your car, for troubleshooting", enabled = vm.busy == null) { vm.loadDiagnostics() }
            if (vm.isKia) KiaReportButton()
            Spacer(Modifier.height(8.dp))
            Text(
                "${io.github.alamo3.openblue.ui.AppIcon.name(androidx.compose.ui.platform.LocalContext.current)} ${BuildConfig.VERSION_NAME}, based on Open Blue. An unofficial app, not affiliated with Hyundai or Kia. " +
                    "Set in Barlow, licensed under the SIL Open Font License. " +
                    "3D car based on \"2024 Hyundai Ioniq 5 N\" by Ddiaz Design (sketchfab.com/ddiaz-design), " +
                    "licensed under CC BY-NC 4.0 and modified (doors, frunk and tailgate separated, repainted, simplified, shadow and charging cable added). " +
                    "EV6: \"Kia EV6 GT\" by Nieve5677 (sketchfab.com/niev), licensed under CC BY 4.0 and modified " +
                    "(doors, hood and tailgate separated, simplified, shadow and charging cable added).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 16.dp))
            SectionTitle("Experiments")
            ClickRow(
                "World Labs API key",
                if (vm.surround3d.worldLabsKeySet) "Saved. The 3D view can have World Labs generate a full 3D world from your photos (billed to your key)."
                else "Add your own key to have World Labs generate full 3D worlds from the 3D view's photos",
            ) { editingWorldKey = true }

            HorizontalDivider(color = app.hairline, modifier = Modifier.padding(top = 16.dp))
            SectionTitle("Developer")
            SettingSwitch(
                "Developer mode",
                "Shows a floating panel on every screen for simulating the car's state and testing commands without the car",
                vm.developerMode,
            ) { vm.changeDeveloperMode(it) }
            if (vm.developerMode) {
                ClickRow("Endpoint probe", "Look for Bluelink endpoints the official app doesn't use") { open(Route.Probe) }
            }
            Spacer(Modifier.height(24.dp))
            TextButton(onClick = { confirmSignOut = true }) {
                Text("Sign out", color = app.alert, style = MaterialTheme.typography.labelLarge)
            }
            }
        }
    }

    if (editingPin) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editingPin = false },
            title = { Text("Bluelink PIN") },
            text = {
                OutlinedTextField(
                    value = pin, onValueChange = { pin = it.filter(Char::isDigit).take(4) },
                    label = { Text("4-digit PIN") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            },
            confirmButton = { TextButton(onClick = { vm.updatePin(pin); editingPin = false }, enabled = pin.length == 4) { Text("Save PIN") } },
            dismissButton = { TextButton(onClick = { editingPin = false }) { Text("Cancel") } },
        )
    }

    if (editingWorldKey) {
        var key by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editingWorldKey = false },
            title = { Text("World Labs API key") },
            text = {
                Column {
                    Text(
                        "From platform.worldlabs.ai. Kept encrypted on this phone and sent only to World Labs, when you ask for a world.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = key, onValueChange = { key = it.trim() },
                        label = { Text("API key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.surround3d.changeWorldLabsKey(key); editingWorldKey = false }, enabled = key.isNotBlank()) { Text("Save") } },
            dismissButton = {
                if (vm.surround3d.worldLabsKeySet) TextButton(onClick = { vm.surround3d.changeWorldLabsKey(null); editingWorldKey = false }) { Text("Remove key", color = app.alert) }
                else TextButton(onClick = { editingWorldKey = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("Your email, password and PIN are removed from this phone. Your charging log, history and settings stay for when you sign in with the same account. Signing in with a different account erases them.") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; vm.signOut() }) { Text("Sign out", color = app.alert) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }

    vm.diagnostics?.let { text ->
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { vm.diagnostics = null },
            title = { Text("Raw vehicle data") },
            text = {
                Column {
                    Text(
                        "IDs, the VIN's serial number, names, contact details and the car's location are removed, so this is safe to share for help.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    SelectionContainer {
                        Text(
                            text,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text("Copy") } },
            dismissButton = { TextButton(onClick = { vm.diagnostics = null }) { Text("Close") } },
        )
    }
}

@Composable
internal fun ClickRow(title: String, subtitle: String?, enabled: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NotificationSettings(vm: MainViewModel) {
    val context = LocalContext.current
    val inspecting = LocalInspectionMode.current
    var allowed by remember { mutableStateOf(inspecting || runCatching { Notifier.allowed(context) }.getOrDefault(true)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted || runCatching { Notifier.allowed(context) }.getOrDefault(false)
    }
    fun ensureAllowed() {
        if (allowed) return
        if (Build.VERSION.SDK_INT >= 33) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
    }

    SectionTitle("Notifications")
    SettingSwitch("Charging notification", "Stays while the car charges, with level, speed and finish time", vm.chargingNotice) {
        vm.changeChargingNotice(it)
        if (it) ensureAllowed()
    }
    if (!allowed && (vm.notifyCommands || vm.watchEnabled)) {
        ClickRow("Allow notifications", "Android is blocking them for this app, so nothing below will show") { ensureAllowed() }
    }
    SettingSwitch(
        "Command results",
        "When a lock, climate or other command finishes after you've left the app",
        vm.notifyCommands,
    ) {
        vm.changeNotifyCommands(it)
        if (it) ensureAllowed()
    }
    SettingSwitch(
        "Check the car in the background",
        "Reads the status ${vm.brand.serviceName} already has, the same as pulling to refresh, so the car isn't woken",
        vm.watchEnabled,
    ) {
        vm.changeWatch(it)
        if (it) ensureAllowed()
    }
    if (vm.watchEnabled) {
        Picker(
            label = "How often",
            options = if (vm.isUs) io.github.alamo3.openblue.work.StatusWatchWorker.US_MINUTES else listOf(15, 30, 60),
            selected = if (vm.isUs) vm.watchMinutes.coerceAtLeast(io.github.alamo3.openblue.work.StatusWatchWorker.US_MINUTES.first()) else vm.watchMinutes,
            optionLabel = { if (it < 60) "Every $it minutes" else if (it == 60) "Every hour" else "Every ${it / 60} hours" },
            onSelect = { vm.changeWatchMinutes(it) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        AlertKind.entries.forEach { kind ->
            SettingSwitch(kind.label, kind.detail, vm.alertsOn[kind] != false) { vm.changeAlert(kind, it) }
        }
        Text(
            (if (vm.isUs) "${vm.brand.company} limits how often apps can ask, so checks are a few hours apart. " else "") +
                "Android decides the exact timing and may wait longer when the phone is idle or saving battery. " +
                "Alerts are only as fresh as what the car last sent ${vm.brand.serviceName}.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** The pages Settings is split into. */
enum class SettingsPage(val title: String, val detail: String) {
    CAR("Car", "Look in 3D, unlocking, PIN and climate"),
    NOTIFICATIONS("Notifications", "Alerts and background checks"),
    APPEARANCE("Appearance", "Theme, units, home screen and widget"),
    ACCOUNT("Account", "Vehicle, updates and help"),
}

/** Theme and accent, and which tiles and buttons the home screen and widget show, in what order. */
@Composable
private fun CarModelPicker(vm: MainViewModel) {
    val auto = CarBody.forModel(vm.vehicle?.model)
    Picker(
        label = "Model",
        options = listOf<CarBody?>(null) + CarBody.entries,
        selected = vm.carBodyOverride,
        optionLabel = { b ->
            when {
                b == null && (auto == CarBody.IONIQ5 || auto == CarBody.EV6) -> "Automatic (${auto.label})"
                b == null -> "Automatic (${auto.label.lowercase()} stand-in)"
                b == CarBody.IONIQ5 || b == CarBody.EV6 -> b.label
                else -> "${b.label} stand-in"
            }
        },
        onSelect = { vm.changeCarBody(it) },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AppearanceSettings(vm: MainViewModel) {
    SectionTitle("Theme")
    Picker(
        label = "Light or dark", options = ThemeMode.entries.toList(), selected = vm.themeMode,
        optionLabel = { it.label }, onSelect = { vm.changeThemeMode(it) }, modifier = Modifier.fillMaxWidth(),
    )
    SettingSwitch("Accent matches the paint", "Buttons and highlights take your car's color", vm.accentFromPaint) { vm.changeAccentFromPaint(it) }
    if (!vm.isKia || vm.carBody == CarBody.EV6) SettingSwitch(if (vm.carBody == CarBody.EV6) "Kia badge on the app icon" else "Hyundai emblem on the app icon", "Your home screen may move the icon when this changes", vm.iconEmblem) { vm.changeIconEmblem(it) }
    OrderedChoice("Home buttons", HomeButton.entries, vm.homeButtons, { it.label }) { vm.changeHomeButtons(it) }
    OrderedChoice("Home tiles", HomeTile.entries, vm.homeTiles, { it.label }) { vm.changeHomeTiles(it) }
    OrderedChoice("Widget buttons", WidgetButton.entries, vm.widgetButtons, { it.label }) { vm.changeWidgetButtons(it) }
}

/** A switch for each item; the ones that are on can be moved up. */
@Composable
private fun <T> OrderedChoice(title: String, all: List<T>, chosen: List<T>, label: (T) -> String, onChange: (List<T>) -> Unit) {
    SectionTitle(title)
    (chosen + all.filter { it !in chosen }).forEach { item ->
        val i = chosen.indexOf(item)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label(item), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            if (i > 0) androidx.compose.material3.IconButton(onClick = { onChange(chosen.toMutableList().apply { add(i - 1, removeAt(i)) }) }) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.KeyboardArrowUp, "Move ${label(item)} up")
            }
            androidx.compose.material3.Switch(checked = i >= 0, onCheckedChange = { on -> onChange(if (on) chosen + item else chosen - item) })
        }
    }
}

/** Which Bluetooth device is the car, so the phone can save the parking spot when it drops off. */
@Composable
private fun ParkingSettings(vm: MainViewModel) {
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    fun has(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var tick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    SectionTitle("Parking spot")
    ClickRow(
        vm.parkCarName?.let { "Car's Bluetooth: $it" } ?: "Pick your car's Bluetooth",
        "When your phone disconnects from it, that place is saved as where the car is",
    ) {
        if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_CONNECT) || !has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            ask.launch(
                listOfNotNull(
                    Manifest.permission.BLUETOOTH_CONNECT.takeIf { Build.VERSION.SDK_INT >= 31 },
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                ).toTypedArray(),
            )
        } else picking = true
    }
    if (tick >= 0 && vm.parkCarName != null) {
        if (Build.VERSION.SDK_INT >= 29 && !LocalInspectionMode.current && !has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            ClickRow("Allow location all the time", "Needed because the app is closed when you park. Choose \"Allow all the time\".") {
                askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        }
        ClickRow("Stop saving the parking spot", null) { vm.setParkCar(null, null) }
    }
    if (picking) {
        val paired = remember { pairedDevices(context) }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Which is your car?") },
            text = {
                if (paired.isEmpty()) Text("No paired Bluetooth devices found. Pair the phone with the car first.")
                else Column(Modifier.verticalScroll(rememberScrollState())) {
                    paired.forEach { (address, name) -> ClickRow(name, address) { vm.setParkCar(address, name); picking = false } }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        )
    }
}
