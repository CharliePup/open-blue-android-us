package io.github.alamo3.openblue

import android.app.Application
import android.content.SharedPreferences
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import io.github.alamo3.openblue.ui.CarCamera
import io.github.alamo3.openblue.ui.ChargingScreen
import io.github.alamo3.openblue.ui.ChargersScreen
import io.github.alamo3.openblue.ui.ChargeHistoryScreen
import io.github.alamo3.openblue.ui.CarEffects
import io.github.alamo3.openblue.ui.ClimateFx
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.NightMode
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.VehicleCaps
import io.github.alamo3.openblue.api.VehicleInfo
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.CameraScreen
import io.github.alamo3.openblue.ui.ClimateScreen
import io.github.alamo3.openblue.ui.CommandStrip
import io.github.alamo3.openblue.ui.DebugOverlay
import io.github.alamo3.openblue.ui.HomeScreen
import io.github.alamo3.openblue.ui.LocationScreen
import io.github.alamo3.openblue.ui.LoginScreen
import io.github.alamo3.openblue.ui.OpenBlueTheme
import io.github.alamo3.openblue.ui.SettingsScreen
import io.github.alamo3.openblue.ui.TripScreen
import io.github.alamo3.openblue.ui.VehicleScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Renders every screen from made-up demo data (no real account or vehicle details),
 * in light and dark. CI publishes the PNGs to the `screenshots` branch for review.
 */
@RunWith(Parameterized::class)
class ScreenshotTest(private val night: Boolean) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun modes() = listOf(arrayOf<Any>(false), arrayOf<Any>(true))
    }

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT),
        theme = "android:Theme.Material.NoActionBar",
        maxPercentDifference = 1.0,
    )

    private fun demoVm(signedIn: Boolean = true): MainViewModel {
        val store = SecureStore(MemoryPrefs())
        if (signedIn) {
            store.username = "driver@example.com"
            store.password = "x"
            store.pin = "0000"
            store.vehicle = VehicleInfo("demo", "My IONIQ 5", "IONIQ 5 EV", "2027", "KM8DEMO0000000000", "E")
            store.caps = VehicleCaps(
                genType = "G3", hvacTempType = 1, strgWhlHeatingOption = 2,
                seatOptions = listOf(6, 6, 1, 1), trim = "Ultimate", odometer = 1234.0, odometerUnit = 1, hasSvm = true,
            )
            store.cachedStatus = DEMO_STATUS
            store.lastClimate = ClimateSettings(tempC = 22.0, driverSeat = 8, passengerSeat = 3, heating = 1, durationMin = 15)
            store.localPresets = listOf(
                ClimateSettings(name = "Winter morning", tempC = 24.0, defrost = true, heating = 1, driverSeat = 8, durationMin = 20),
                ClimateSettings(name = "Summer", tempC = 19.0, driverSeat = 5, passengerSeat = 5, durationMin = 10),
            )
        }
        return MainViewModel(Application(), store, online = false)
    }

    private fun shot(content: @Composable () -> Unit) = paparazzi.snapshot {
        OpenBlueTheme {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides NoopRegistryOwner) {
                Surface(color = MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test fun home() = demoVm().let { vm -> vm.showDemoWeather(8.0); shot { HomeScreen(vm, open = {}, onUnlock = {}) } }
    /** Another car: the crossover stand-in, with climate on. */
    @Test fun homeStandIn() = demoVm().let { vm ->
        vm.showDemoWeather(8.0)
        vm.showDemoLook(io.github.alamo3.openblue.ui.CarBody.CROSSOVER, io.github.alamo3.openblue.ui.CarPaint.WHITE)
        shot { HomeScreen(vm, open = {}, onUnlock = {}) }
    }
    /** A Kia EV6 in Yacht Blue. */
    private fun ev6(): MainViewModel = demoVm().also {
        it.showDemoLook(io.github.alamo3.openblue.ui.CarBody.EV6, io.github.alamo3.openblue.ui.CarPaint.YACHT_BLUE)
    }
    @Test fun ev6Home() = ev6().let { vm -> vm.showDemoWeather(8.0); shot { HomeScreen(vm, open = {}, onUnlock = {}) } }
    @Test fun ev6Climate() = ev6().let { vm -> vm.showDemoWeather(8.0); shot { ClimateScreen(vm, onBack = {}) } }
    @Test fun ev6Vehicle() = ev6().let { vm -> shot { VehicleScreen(vm, onBack = {}) } }
    @Test fun ev6Settings() {
        tall()
        val vm = ev6()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.CAR) }
    }
    @Test fun climate() = demoVm().let { vm -> vm.showDemoWeather(8.0); shot { ClimateScreen(vm, onBack = {}) } }
    /** The pictures from above follow the paint picked in Settings. */
    @Test fun climatePainted() = demoVm().let { vm -> vm.showDemoWeather(8.0); painted(vm); shot { ClimateScreen(vm, onBack = {}) } }
    @Test fun vehiclePainted() = demoVm().let { vm -> painted(vm); shot { VehicleScreen(vm, onBack = {}) } }
    private fun painted(vm: MainViewModel) =
        vm.showDemoLook(io.github.alamo3.openblue.ui.CarBody.IONIQ5, io.github.alamo3.openblue.ui.CarPaint.LUCID_BLUE)
    /** Heated seats on a warm day: the climate screen points it out. */
    @Test fun climateSeatWarning() = demoVm().let { vm ->
        vm.showDemoWeather(27.0, code = 0)
        vm.updateEditor { it.withSeat(0, io.github.alamo3.openblue.api.SeatLevel.HEAT_HIGH.code) }
        shot { ClimateScreen(vm, onBack = {}) }
    }

    /** Whole climate screen, including the presets below the fold. */
    @Test fun climateTall() {
        paparazzi.unsafeUpdateConfig(
            deviceConfig = DeviceConfig.PIXEL_5.copy(
                screenHeight = 4200,
                nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT,
            ),
        )
        val vm = demoVm()
        shot { ClimateScreen(vm, onBack = {}) }
    }
    @Test fun location() = demoVm().let { vm -> shot { LocationScreen(vm, onBack = {}) } }
    @Test fun charging() = demoVm().let { vm -> vm.showDemoCharging(); vm.showDemoSession(); shot { ChargingScreen(vm, onBack = {}) } }
    @Test fun chargingTall() {
        paparazzi.unsafeUpdateConfig(
            deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 3400, nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT),
        )
        val vm = demoVm().apply { showDemoCharging() }
        shot { ChargingScreen(vm, onBack = {}) }
    }
    @Test fun chargers() = demoVm().let { vm -> vm.showDemoCharging(); shot { ChargersScreen(vm, onBack = {}) } }
    @Test fun trip() = demoVm().let { vm -> vm.showDemoTrip(); shot { TripScreen(vm, onBack = {}) } }
    @Test fun tripOptions() = demoVm().let { vm ->
        vm.changeDeveloperMode(true)
        vm.tripDestination = MainViewModel.Place("Demo destination", "About 450 km away", 44.4, -83.9)
        vm.planTrip(15, 30, listOf(22, 0, 1))
        shot { TripScreen(vm, onBack = {}) }
    }
    private fun plannerVm(result: Boolean) = demoVm().apply {
        val to = MainViewModel.Place("Glenwood Springs", "Colorado", 39.55, -107.32)
        if (result) planner.show(TripDemo.plan(), to, 39.74 to -104.99) else {
            planner.destination = to
            planner.here = 39.74 to -104.99
            planner.startSoc = 72
        }
    }
    @Test fun tripForm() {
        tall(3200)
        val vm = plannerVm(false)
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun tripChargingOptions() {
        tall(3200)
        val vm = plannerVm(false)
        vm.planner.choosing = true
        vm.planner.change(vm.planner.choices.copy(backup = setOf("tesla")))
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun tripResult() {
        tall(4200)
        val vm = plannerVm(true)
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun tripGoogle() {
        tall(4200)
        val vm = demoVm()
        vm.planner.show(TripDemo.withFood(), MainViewModel.Place("Glenwood Springs", "Colorado", 39.55, -107.32), 39.74 to -104.99, google = true, leaving = 1_798_383_600_000)
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun tripFavorites() {
        val vm = plannerVm(false)
        listOf("Culver's", "Chick-fil-A", "Cook Out").forEach(vm.planner::addFavorite)
        vm.planner.editingFavorites = true
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun tripFavoriteTyping() {
        val vm = plannerVm(false)
        vm.planner.suggestFavorite("Cu")
        vm.planner.editingFavorites = true
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun tripFoodOptions() {
        tall(3600)
        val vm = plannerVm(false)
        vm.planner.saveGoogleKey("demo-key")
        listOf("Culver's", "Chick-fil-A").forEach(vm.planner::addFavorite)
        vm.planner.change(vm.planner.choices.copy(foodFirst = true))
        vm.planner.choosing = true
        shot { io.github.alamo3.openblue.ui.TripPlannerScreen(vm, onBack = {}, onChargers = {}) }
    }
    @Test fun chargeHistory() = demoVm().let { vm -> vm.showDemoCharging(); shot { ChargeHistoryScreen(vm, onBack = {}) } }
    /** Bluelink Store when the token comes back without an address (the case Hyundai hides the store for). */
    @Test fun storeWithoutAddress() = demoVm().let { vm -> vm.showDemoStoreWithoutAddress(); shot { io.github.alamo3.openblue.ui.StoreScreen(vm, onBack = {}) } }
    @Test fun vehicleTall() {
        paparazzi.unsafeUpdateConfig(
            deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 5200, nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT),
        )
        val vm = demoVm()
        shot { VehicleScreen(vm, onBack = {}) }
    }
    @Test fun vehicle() = demoVm().let { vm -> shot { VehicleScreen(vm, onBack = {}) } }
    private fun tall(height: Int = 3000) = paparazzi.unsafeUpdateConfig(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = height, nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT),
    )
    @Test fun data() = demoVm().let { vm -> shot { io.github.alamo3.openblue.ui.DataScreen(vm, onBack = {}, open = {}) } }
    @Test fun batteries() { tall(); val vm = demoVm().apply { showDemoHistory() }; shot { io.github.alamo3.openblue.ui.BatteryScreen(vm, onBack = {}) } }
    @Test fun tires() = demoVm().let { vm -> vm.showDemoHistory(); shot { io.github.alamo3.openblue.ui.TiresScreen(vm, onBack = {}) } }
    @Test fun report() = demoVm().let { vm -> vm.showDemoHistory(); vm.changeGas(3.10, 28.0); shot { io.github.alamo3.openblue.ui.ReportScreen(vm, onBack = {}) } }
    @Test fun chargeGraph() = demoVm().let { vm -> vm.showDemoHistory(); shot { io.github.alamo3.openblue.ui.ChargeLogScreen(vm, onBack = {}) } }
    @Test fun leaveByWeather() {
        tall()
        val vm = demoVm()
        vm.saveDeparture(io.github.alamo3.openblue.work.Departure(id = 1, belowC = 0.0, aboveC = 29.0, ask = true))
        shot { io.github.alamo3.openblue.ui.LeaveByScreen(vm, onBack = {}) }
    }
    @Test fun homeTall() { tall(); val vm = demoVm().apply { showDemoHistory() }; shot { HomeScreen(vm, open = {}, onUnlock = {}) } }
    @Test fun settingsAppearance() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.APPEARANCE) }
    }
    @Test fun settingsAccount() {
        tall()
        val vm = demoVm()
        vm.updates.showDemoUpdate()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.ACCOUNT) }
    }
    @Test fun pageCarLook() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.CAR_LOOK) }
    }
    @Test fun pageSecurity() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.SECURITY) }
    }
    @Test fun pageBackground() {
        tall()
        val vm = demoVm().apply { changeWatch(true) }
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.BACKGROUND) }
    }
    @Test fun pageTheme() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.THEME) }
    }
    @Test fun pageWidget() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.WIDGET) }
    }
    @Test fun pageUpdates() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.UPDATES) }
    }
    @Test fun pageHelp() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.HELP) }
    }
    @Test fun pageBackup() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.BACKUP) }
    }
    @Test fun pageNotifications() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.NOTIFICATIONS) }
    }
    @Test fun settingsCar() {
        tall()
        val vm = demoVm()
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.CAR) }
    }
    @Test fun settings() = demoVm().let { vm ->
        shot {
            // The photo picker needs an activity-result registry, which the renderer doesn't provide.
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides NoopRegistryOwner) {
                SettingsScreen(vm, onBack = {})
            }
        }
    }
    /** Whole settings screen, with background checks on so every notification option shows. */
    @Test fun settingsTall() {
        paparazzi.unsafeUpdateConfig(
            deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 3600, nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT),
        )
        val vm = demoVm().apply { changeWatch(true) }
        shot { SettingsScreen(vm, onBack = {}, startPage = io.github.alamo3.openblue.ui.SettingsPage.NOTIFICATIONS) }
    }
    @Test fun sound() = demoVm().let { vm ->
        vm.sound.showDemoSound()
        shot {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides NoopRegistryOwner) {
                io.github.alamo3.openblue.ui.SoundScreen(vm, onBack = {})
            }
        }
    }
    /** The whole sound screen, including the car auto-start settings. */
    @Test fun soundTall() {
        paparazzi.unsafeUpdateConfig(
            deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 4200, nightMode = if (night) NightMode.NIGHT else NightMode.NOTNIGHT),
        )
        val vm = demoVm().apply { sound.showDemoSound() }
        shot {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides NoopRegistryOwner) {
                io.github.alamo3.openblue.ui.SoundScreen(vm, onBack = {})
            }
        }
    }
    @Test fun surround3dDownload() = demoVm().let { vm ->
        vm.surround3d.showDemoSurround(null)
        shot { io.github.alamo3.openblue.ui.Surround3DScreen(vm, onBack = {}) }
    }
    @Test fun surround3dBuilding() = demoVm().let { vm ->
        vm.surround3d.showDemoSurround("Estimating depth (5 of 12)")
        shot { io.github.alamo3.openblue.ui.Surround3DScreen(vm, onBack = {}) }
    }
    @Test fun camera() = demoVm().let { vm -> shot { CameraScreen(vm, onBack = {}) } }
    @Test fun leaveBy() = demoVm().let { vm ->
        vm.saveDeparture(io.github.alamo3.openblue.work.Departure(1))
        shot { io.github.alamo3.openblue.ui.LeaveByScreen(vm, onBack = {}) }
    }
    @Test fun chargeLog() = demoVm().let { vm ->
        vm.showDemoChargeLog()
        shot { io.github.alamo3.openblue.ui.ChargeLogScreen(vm, onBack = {}) }
    }
    @Test fun login() = demoVm(signedIn = false).let { vm -> shot { LoginScreen(vm) } }

    /** Home screen driven by the developer panel's simulated car, with the panel open. */
    @Test fun debugPanel() {
        val vm = demoVm()
        vm.changeDeveloperMode(true)
        vm.updateDebug { it.copy(simulate = true, frunk = true, climateOn = true, tempC = 18.5, defrost = true, seats = listOf(8, 3, 6, 2)).withDoor(0, true) }
        shot {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                HomeScreen(vm, open = {}, onUnlock = {})
                DebugOverlay(vm, initiallyOpen = true)
            }
        }
    }

    /**
     * Effects over a still of the car from the charge-port side (rendered from the same model and
     * camera by tools/model/appview.py), to check they line up: cooling airflow with defrost, and
     * current running down the cable.
     */
    @Test fun carEffects() {
        val still = javaClass.getResourceAsStream("/car_still_port.webp")!!.use { BitmapFactory.decodeStream(it) }.asImageBitmap()
        val camera = CarCamera().apply { azimuth = CarCamera.PORT_AZIMUTH }
        shot {
            Box(Modifier.fillMaxWidth().aspectRatio(still.width.toFloat() / still.height)) {
                Image(still, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                CarEffects(camera, ClimateFx.COOL, defrost = true, charging = true, cablePlugged = { 1f }, Modifier.fillMaxSize(), ownsCamera = true)
            }
        }
    }

    @Test fun commandStrip() = shot {
        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
            CommandStrip(
                CommandProgress(CommandProgress.Action.CLIMATE_START, CommandProgress.Stage.WAITING),
                onDismiss = {},
            )
        }
    }
}

private const val DEMO_STATUS = """
{"lastStatusDate":"20261027202614","airCtrlOn":true,"doorLock":true,
 "doorOpen":{"frontLeft":0,"frontRight":0,"backLeft":0,"backRight":0},
 "windowOpen":{"frontLeft":0,"frontRight":0,"backLeft":0,"backRight":0},
 "lampWireStatus":{"headLamp":{"headLampStatus":false},"turnSignalLamp":{"turnSignalLampStatus":false}},"tailLampStatus":0,"trunkOpen":false,"hoodOpen":false,"defrost":false,"airTemp":{"value":"10H","unit":0},
 "evStatus":{"batteryCharge":true,"realTimePower":7.5,"batteryPrecondition":false,"batteryStatus":62,"batteryPlugin":1,
   "remainTime2":{"atc":{"value":95,"unit":1}},
   "drvDistance":[{"rangeByFuel":{"totalAvailableRange":{"value":309.0,"unit":1},"evModeRange":{"value":309.0,"unit":1}},"type":2}],
   "reservChargeInfos":{"targetSOClist":[{"plugType":0,"targetSOClevel":90},{"plugType":1,"targetSOClevel":80}]}},
 "steerWheelHeat":1,"sideBackWindowHeat":1,
 "battery":{"batSoc":89},"odometer":1234,"tirePressure":{"tirePressureFrontLeft":37,"tirePressureFrontRight":37,"tirePressureRearLeft":36,"tirePressureRearRight":37},"tirePressureLamp":{"tirePressureLampAll":0},
 "seatHeaterVentInfo":{"drvSeatHeatState":8,"astSeatHeatState":3,"rlSeatHeatState":2,"rrSeatHeatState":2}}
"""

/** Minimal in-memory SharedPreferences for tests. */
private class MemoryPrefs : SharedPreferences {
    private val map = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = map
    override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = map[key] as? MutableSet<String> ?: defValues
    override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
    override fun contains(key: String) = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { pending[key] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clear) map.clear()
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}

private object NoopRegistryOwner : ActivityResultRegistryOwner {
    override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {}
    }
}
