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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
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
    var confirmSignOut by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.changeCarPhoto(uri)
    }
    fun pickPhoto() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(page?.title ?: "Settings", { if (page == null) onBack() else page = page?.parent })
        // Each page starts at its top.
        val scroll = remember(page) { androidx.compose.foundation.ScrollState(0) }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp).padding(bottom = 48.dp)) {
            @Composable fun link(p: SettingsPage, now: String? = null) = NavCard(p.icon, p.title, now ?: p.detail) { page = p }
            when (page) {
                null -> SettingsPage.entries.filter { it.parent == null }.forEach { link(it) }

                SettingsPage.CAR -> {
                    link(SettingsPage.CAR_LOOK, "${vm.carBody.label} · ${vm.carPaint.label}")
                    link(SettingsPage.SECURITY)
                    link(SettingsPage.PARKING, vm.parkCarName?.let { "Saved when you leave $it" })
                    link(SettingsPage.CLIMATE)
                }
                SettingsPage.CAR_LOOK -> {
                    Group("Model") {
                        CarModelPicker(vm)
                        Note("The IONIQ 5 and Kia EV6 have their own models. Other cars get a stand-in of their body type, with doors, frunk, tailgate and the charging cable all working.")
                    }
                    Group("Paint") { PaintChoice(vm) }
                }
                SettingsPage.SECURITY -> {
                    Group("Unlocking") {
                        SettingSwitch(
                            "Confirm before unlocking",
                            "Ask for your fingerprint or screen lock, in the app and from the widget",
                            vm.confirmUnlock,
                        ) { vm.changeConfirmUnlock(it) }
                        SettingSwitch(
                            "Unlock from the watch",
                            "The watch asks you to confirm, but not for a fingerprint",
                            vm.watchUnlock,
                        ) { vm.changeWatchUnlock(it) }
                    }
                    if (!vm.isKia) Group("PIN") {
                        ClickRow("Bluelink PIN", "Used for remote commands. Change it here if you change it on Bluelink.") { editingPin = true }
                    }
                }
                SettingsPage.PARKING -> Group("Parking spot") { ParkingSettings(vm) }
                SettingsPage.CLIMATE -> Group("Climate") {
                    Picker(
                        label = "Request format",
                        options = ClimateFormat.entries.toList(),
                        selected = vm.climateFormat,
                        optionLabel = { it.label },
                        onSelect = { vm.setFormat(it) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Note(
                        "Automatic matches the official app: \"remoteControl\" for Gen3 cars, \"hvacInfo\" for older ones. " +
                            "Your car reports ${vm.caps.genHeader?.takeIf { it.isNotEmpty() } ?: vm.caps.genType ?: "an unknown generation"}, so climate starts use \"${vm.climateKey}\".",
                    )
                }

                SettingsPage.NOTIFICATIONS -> NotificationSettings(vm) { link(SettingsPage.BACKGROUND, it) }
                SettingsPage.BACKGROUND -> BackgroundSettings(vm)

                SettingsPage.APPEARANCE -> {
                    link(SettingsPage.THEME)
                    link(SettingsPage.HOME)
                    link(SettingsPage.WIDGET)
                }
                SettingsPage.THEME -> ThemeSettings(vm)
                SettingsPage.HOME -> {
                    OrderedChoice("Home buttons", HomeButton.entries, vm.homeButtons, { it.label }) { vm.changeHomeButtons(it) }
                    OrderedChoice("Home tiles", HomeTile.entries, vm.homeTiles, { it.label }) { vm.changeHomeTiles(it) }
                }
                SettingsPage.WIDGET -> WidgetSettings(vm)

                SettingsPage.ACCOUNT -> {
                    Group(null) {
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
                    }
                    Group("Vehicle") {
                        vm.vehicle?.let { DetailRow("Name", it.nickname) }
                        ClickRow("Change vehicle", "Pick another car on this account", enabled = vm.busy == null) { vm.changeVehicle() }
                        CarModelPicker(vm)
                    }
                    Spacer(Modifier.height(8.dp))
                    link(SettingsPage.BACKUP)
                    link(SettingsPage.UPDATES, vm.updates.update.release?.let { "${it.versionName} is ready to install" })
                    link(SettingsPage.HELP)
                    Spacer(Modifier.height(16.dp))
                    BigButton("Sign out", MaterialTheme.colorScheme.surfaceContainer, app.alert) { confirmSignOut = true }
                }
                SettingsPage.BACKUP -> Group(null) { BackupSettings() }
                SettingsPage.UPDATES -> Group(null) { UpdateSettings(vm) }
                SettingsPage.HELP -> {
                    Group("Troubleshooting") {
                        ClickRow("Show raw vehicle data", "What ${vm.brand.serviceName} reports for your car", enabled = vm.busy == null) { vm.loadDiagnostics() }
                        if (vm.isKia) KiaReportButton()
                    }
                    Group("Developer") {
                        SettingSwitch(
                            "Developer mode",
                            "A floating panel for simulating the car's state and testing commands without the car",
                            vm.developerMode,
                        ) { vm.changeDeveloperMode(it) }
                        if (vm.developerMode) {
                            ClickRow("Endpoint probe", "Look for Bluelink endpoints the official app doesn't use") { open(Route.Probe) }
                        }
                    }
                    Group("About") {
                        Note(
                            "${io.github.alamo3.openblue.ui.AppIcon.name(LocalContext.current)} ${BuildConfig.VERSION_NAME}, based on Open Blue. An unofficial app, not affiliated with Hyundai or Kia. " +
                                "Set in Barlow, licensed under the SIL Open Font License. " +
                                "3D car based on \"2024 Hyundai Ioniq 5 N\" by Ddiaz Design (sketchfab.com/ddiaz-design), " +
                                "licensed under CC BY-NC 4.0 and modified (doors, frunk and tailgate separated, repainted, simplified, shadow and charging cable added). " +
                                "EV6: \"Kia EV6 GT\" by Nieve5677 (sketchfab.com/niev), licensed under CC BY 4.0 and modified " +
                                "(doors, hood and tailgate separated, simplified, shadow and charging cable added).",
                        )
                    }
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

/** A rounded card of related settings, with an optional heading above it. */
@Composable
private fun Group(title: String?, content: @Composable () -> Unit) {
    if (title != null) SectionTitle(title, Modifier.padding(start = 4.dp))
    else Spacer(Modifier.height(8.dp))
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 6.dp),
    ) { content() }
}

/** A card that opens a settings page. */
@Composable
private fun NavCard(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 2.dp),
    ) { NavRow(icon, title, subtitle, onClick) }
}

@Composable
private fun Note(text: String) = Text(
    text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(vertical = 8.dp),
)

@Composable
private fun NotificationSettings(vm: MainViewModel, background: @Composable (String) -> Unit) {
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

    if (!allowed && (vm.notifyCommands || vm.watchEnabled || vm.chargingNotice)) Group(null) {
        ClickRow("Allow notifications", "Android is blocking them for this app, so nothing here will show") { ensureAllowed() }
    }
    Group("While you use the car") {
        SettingSwitch("Charging notification", "Stays while the car charges, with level, speed and finish time", vm.chargingNotice) {
            vm.changeChargingNotice(it)
            if (it) ensureAllowed()
        }
        SettingSwitch("Command results", "When a command finishes after you've left the app", vm.notifyCommands) {
            vm.changeNotifyCommands(it)
            if (it) ensureAllowed()
        }
    }
    background(if (vm.watchEnabled) "On · ${everyText(vm.shownWatchMinutes).lowercase()}" else "Off")
}

private fun everyText(minutes: Int) =
    if (minutes < 60) "Every $minutes minutes" else if (minutes == 60) "Every hour" else "Every ${minutes / 60} hours"

private val MainViewModel.shownWatchMinutes: Int
    get() = if (isUs) watchMinutes.coerceAtLeast(io.github.alamo3.openblue.work.StatusWatchWorker.US_MINUTES.first()) else watchMinutes

@Composable
private fun BackgroundSettings(vm: MainViewModel) {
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
    Group(null) {
        SettingSwitch(
            "Check the car in the background",
            "Reads what ${vm.brand.serviceName} already has, so the car isn't woken",
            vm.watchEnabled,
        ) {
            vm.changeWatch(it)
            if (it) ensureAllowed()
        }
        if (vm.watchEnabled) {
            Picker(
                label = "How often",
                options = if (vm.isUs) io.github.alamo3.openblue.work.StatusWatchWorker.US_MINUTES else listOf(15, 30, 60),
                selected = vm.shownWatchMinutes,
                optionLabel = { everyText(it) },
                onSelect = { vm.changeWatchMinutes(it) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (vm.watchEnabled) {
        Group("Alert me about") {
            AlertKind.entries.forEach { kind ->
                SettingSwitch(kind.label, kind.detail, vm.alertsOn[kind] != false) { vm.changeAlert(kind, it) }
            }
        }
        Note(
            (if (vm.isUs) "${vm.brand.company} limits how often apps can ask, so checks are a few hours apart. " else "") +
                "Android may wait longer when the phone is idle or saving battery. " +
                "Alerts are only as fresh as what the car last sent ${vm.brand.serviceName}.",
        )
    }
}

@Composable
private fun PaintChoice(vm: MainViewModel) {
    val app = AppTheme.colors
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(top = 10.dp),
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
    Note(vm.carPaint.label)
}

@Composable
private fun UpdateSettings(vm: MainViewModel) {
    val app = AppTheme.colors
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
}

/** The pages Settings is split into; those with a [parent] are reached from it. */
enum class SettingsPage(val title: String, val detail: String, val icon: ImageVector, val parent: SettingsPage? = null) {
    CAR("Car", "Look, unlocking, parking and climate", Icons.Rounded.DirectionsCar),
    NOTIFICATIONS("Notifications", "Alerts and background checks", Icons.Rounded.Notifications),
    APPEARANCE("Appearance", "Theme, units, home screen and widget", Icons.Rounded.Palette),
    ACCOUNT("Account", "Vehicle, backup, updates and help", Icons.Rounded.Person),
    CAR_LOOK("Model and paint", "How your car is drawn", Icons.Rounded.ColorLens, CAR),
    SECURITY("Security", "Unlocking and PIN", Icons.Rounded.Lock, CAR),
    PARKING("Parking spot", "Save where you left the car", Icons.Rounded.LocalParking, CAR),
    CLIMATE("Climate", "How climate requests are sent", Icons.Rounded.Thermostat, CAR),
    BACKGROUND("Background checks", "Alerts about the car", Icons.Rounded.Sync, NOTIFICATIONS),
    THEME("Theme and units", "Colors, app icon, temperature and distance", Icons.Rounded.Contrast, APPEARANCE),
    HOME("Home screen", "Buttons and tiles, and their order", Icons.Rounded.Home, APPEARANCE),
    WIDGET("Widget", "Buttons, climate and weather", Icons.Rounded.Widgets, APPEARANCE),
    BACKUP("Backup and restore", "Keep your records safe", Icons.Rounded.Backup, ACCOUNT),
    UPDATES("App updates", "This is ${BuildConfig.VERSION_NAME}", Icons.Rounded.SystemUpdate, ACCOUNT),
    HELP("Help and about", "Troubleshooting, developer mode and credits", Icons.AutoMirrored.Rounded.HelpOutline, ACCOUNT),
}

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
private fun ThemeSettings(vm: MainViewModel) {
    Group("Theme") {
        Picker(
            label = "Light or dark", options = ThemeMode.entries.toList(), selected = vm.themeMode,
            optionLabel = { it.label }, onSelect = { vm.changeThemeMode(it) }, modifier = Modifier.fillMaxWidth(),
        )
        SettingSwitch("Accent matches the paint", "Buttons and highlights take your car's color", vm.accentFromPaint) { vm.changeAccentFromPaint(it) }
        if (!vm.isKia || vm.carBody == CarBody.EV6) SettingSwitch(if (vm.carBody == CarBody.EV6) "Kia badge on the app icon" else "Hyundai emblem on the app icon", "Your home screen may move the icon when this changes", vm.iconEmblem) { vm.changeIconEmblem(it) }
    }
    Group("Units") {
        Picker(
            label = "Temperature", options = TempUnit.entries.toList(), selected = vm.tempUnit,
            optionLabel = { it.label }, onSelect = { vm.changeTempUnit(it) }, modifier = Modifier.fillMaxWidth(),
        )
        Picker(
            label = "Distance", options = DistanceUnit.entries.toList(), selected = vm.distanceUnit,
            optionLabel = { it.label }, onSelect = { vm.changeDistanceUnit(it) }, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun WidgetSettings(vm: MainViewModel) {
    OrderedChoice("Buttons", WidgetButton.entries, vm.widgetButtons, { it.label }) { vm.changeWidgetButtons(it) }
    Group("Climate button") {
        SettingSwitch(
            "Choose settings each time",
            "Off: starts your last settings straight away. On: asks which preset to use.",
            vm.widgetAskClimate,
        ) { vm.changeWidgetAskClimate(it) }
    }
    Group("Weather") {
        SettingSwitch(
            "Weather animations",
            "Rain, snow or sleet on the large widget. Uses a little more battery.",
            vm.weatherAnimations,
        ) { vm.changeWeatherAnimations(it) }
        if (vm.weatherAnimations) {
            val effects = listOf<io.github.alamo3.openblue.widget.Precip?>(null) + io.github.alamo3.openblue.widget.Precip.entries
            Picker(
                label = "Preview on the widget", options = effects, selected = effects.firstOrNull { it?.name == vm.weatherPreview },
                optionLabel = { it?.label ?: "Off (real weather)" }, onSelect = { vm.changeWeatherPreview(it?.name) }, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A switch for each item; the ones that are on can be moved up. */
@Composable
private fun <T> OrderedChoice(title: String, all: List<T>, chosen: List<T>, label: (T) -> String, onChange: (List<T>) -> Unit) {
    Group(title) {
        (chosen + all.filter { it !in chosen }).forEach { item ->
            val i = chosen.indexOf(item)
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label(item), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (i > 0) androidx.compose.material3.IconButton(onClick = { onChange(chosen.toMutableList().apply { add(i - 1, removeAt(i)) }) }) {
                    androidx.compose.material3.Icon(Icons.Rounded.KeyboardArrowUp, "Move ${label(item)} up")
                }
                androidx.compose.material3.Switch(checked = i >= 0, onCheckedChange = { on -> onChange(if (on) chosen + item else chosen - item) })
            }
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
