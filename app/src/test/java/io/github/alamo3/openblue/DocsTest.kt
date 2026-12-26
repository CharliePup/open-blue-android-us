package io.github.alamo3.openblue

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import android.content.SharedPreferences
import android.widget.FrameLayout
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.NightMode
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.VehicleCaps
import io.github.alamo3.openblue.api.VehicleInfo
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.*
import io.github.alamo3.openblue.widget.Content
import io.github.alamo3.openblue.widget.Daylight
import io.github.alamo3.openblue.widget.Precip
import io.github.alamo3.openblue.widget.Detail
import io.github.alamo3.openblue.widget.WidgetData
import io.github.alamo3.openblue.work.detail
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

/** The pictures in docs/images: a made-up 2026 IONIQ 5 in US units and Lucid Blue. */
class DocsTest {
    init { Locale.setDefault(Locale.US) }

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(nightMode = NightMode.NIGHT),
        theme = "android:Theme.Material.NoActionBar",
        maxPercentDifference = 1.0,
        appCompatEnabled = false, // widgets are RemoteViews, which refuse AppCompat's stand-in views
    )

    private fun vm(charging: Boolean = true): MainViewModel {
        val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(System.currentTimeMillis() - 4 * 60_000))
        val store = SecureStore(DocsPrefs())
        store.brand = io.github.alamo3.openblue.api.Brand.HYUNDAI_USA
        store.tempUnit = TempUnit.F
        store.distanceUnit = DistanceUnit.MI
        store.username = "driver@example.com"
        store.password = "x"
        store.pin = "0000"
        store.vehicle = VehicleInfo("demo", "My IONIQ 5", "IONIQ 5", "2026", "KM8DEMO0000000000", "E")
        store.caps = VehicleCaps(genType = "3", hvacTempType = 1, seatOptions = listOf(6, 6, 1, 1), trim = "Limited", odometer = 8112.0, odometerUnit = 3)
        store.cachedStatus = """
            {"lastStatusDate":"$stamp","airCtrlOn":true,"doorLock":true,
             "doorOpen":{"frontLeft":0,"frontRight":0,"backLeft":0,"backRight":0},
             "windowOpen":{"frontLeft":0,"frontRight":0,"backLeft":0,"backRight":0},
             "lampWireStatus":{"headLamp":{"headLampStatus":false},"turnSignalLamp":{"turnSignalLampStatus":false}},"tailLampStatus":0,"trunkOpen":false,"hoodOpen":false,"defrost":false,"airTemp":{"value":"10H","unit":0},
             "evStatus":{"batteryCharge":true,"realTimePower":7.5,"batteryPrecondition":false,"batteryStatus":62,"batteryPlugin":1,
               "remainTime2":{"atc":{"value":95,"unit":1}},
               "drvDistance":[{"rangeByFuel":{"totalAvailableRange":{"value":192.0,"unit":3},"evModeRange":{"value":192.0,"unit":3}},"type":2}],
               "reservChargeInfos":{"targetSOClist":[{"plugType":0,"targetSOClevel":90},{"plugType":1,"targetSOClevel":80}]}},
             "steerWheelHeat":1,"sideBackWindowHeat":1,
             "battery":{"batSoc":89},"odometer":8112,"tirePressure":{"tirePressureFrontLeft":37,"tirePressureFrontRight":37,"tirePressureRearLeft":36,"tirePressureRearRight":37},"tirePressureLamp":{"tirePressureLampAll":0},
             "seatHeaterVentInfo":{"drvSeatHeatState":8,"astSeatHeatState":3,"rlSeatHeatState":2,"rrSeatHeatState":2}}
        """
        if (!charging) store.cachedStatus = store.cachedStatus!!.replace("\"batteryCharge\":true", "\"batteryCharge\":false")
        store.lastClimate = ClimateSettings(tempC = 22.0, driverSeat = 8, passengerSeat = 3, heating = 1, durationMin = 10)
        return MainViewModel(Application(), store, online = false).also { it.showDemoLook(CarBody.IONIQ5, CarPaint.LUCID_BLUE) }
    }

    private fun screen(height: Int = 2340, content: @Composable () -> Unit) {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = height, nightMode = NightMode.NIGHT))
        paparazzi.snapshot {
            OpenBlueTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides DocsRegistry) {
                    Surface(color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
    }

    @Test fun service() = screen { ServiceDemo() }
    @Test fun serviceLower() = screen {
        // The same page further down.
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.wrapContentHeight(androidx.compose.ui.Alignment.Top, unbounded = true)
                    .height(1600.dp).offset(y = (-749).dp),
            ) { ServiceDemo() }
        }
    }

    @Composable
    private fun ServiceDemo() {
        val today = java.time.LocalDate.now()
        val data = io.github.alamo3.openblue.work.ServiceData(
            delivered = today.minusMonths(11).toEpochDay(),
            records = listOf(
                io.github.alamo3.openblue.work.ServiceRecord(
                    "a", today.minusDays(12).toEpochDay(), 7950, listOf("ROTATE"), 39.95, "Example Hyundai", files = listOf("invoice-demo.pdf"),
                ),
            ),
        )
        io.github.alamo3.openblue.ui.ServiceContent(
            data = data, odometer = 8420, today = today, folder = java.io.File("/tmp"), attach = { null },
            onChange = {}, onBack = {}, onManual = {}, onExport = {}, onRestore = {},
        )
    }

    /** Made-up text: the real manual is never part of the project. */
    private fun sampleManual() = io.github.alamo3.openblue.data.Manual(
        "Sample manual",
        listOf("Seats", "Climate", "Charging", "Maintenance").map {
            io.github.alamo3.openblue.data.Section(
                it, it, 1,
                listOf(
                    io.github.alamo3.openblue.data.Block("sub", "Using this feature"),
                    io.github.alamo3.openblue.data.Block("p", "This is sample text standing in for a section of your own owner's manual."),
                    io.github.alamo3.openblue.data.Block("warning", items = listOf(io.github.alamo3.openblue.data.Block("p", "Warnings stand out in a box like this one."))),
                    io.github.alamo3.openblue.data.Block("li", "Lists keep their bullets."),
                    io.github.alamo3.openblue.data.Block("li", "Pictures and tables open full screen to zoom."),
                ),
            )
        },
    )

    @Test fun manual() = screen {
        io.github.alamo3.openblue.ui.ManualContent(sampleManual(), false, java.io.File("/tmp"), setOf("Charging/Charging"), {}, {}, {})
    }

    @Test fun parts() = screen { io.github.alamo3.openblue.ui.PartsScreen(onBack = {}) }

    @Test fun jacking() = screen { io.github.alamo3.openblue.ui.JackingScreen(onBack = {}) }

    @Test fun manualPage() = screen {
        io.github.alamo3.openblue.ui.ManualContent(sampleManual(), false, java.io.File("/tmp"), emptySet(), {}, {}, {}, startAt = 0)
    }

    @Test fun home() = vm().let { vm -> vm.showDemoHistory(); screen {
        // The still picture of the car: 3D can't run here.
        CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) { HomeScreen(vm, open = {}, onUnlock = {}) }
    } }
    @Test fun homeIdle() = vm(charging = false).let { vm -> vm.showDemoHistory(); screen {
        CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) { HomeScreen(vm, open = {}, onUnlock = {}) }
    } }
    @Test fun homeIdleLower() = vm(charging = false).let { vm -> vm.showDemoHistory(); screen {
        // The same page scrolled to the bottom.
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.wrapContentHeight(androidx.compose.ui.Alignment.Top, unbounded = true)
                    .height(1200.dp).offset(y = (-349).dp),
            ) { CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) { HomeScreen(vm, open = {}, onUnlock = {}) } }
        }
    } }
    @Test fun chargingIdle() = vm(charging = false).let { vm -> screen { ChargingScreen(vm, onBack = {}) } }
    @Test fun climate() = vm().let { vm -> screen { ClimateScreen(vm, onBack = {}) } }
    @Test fun charging() = vm().let { vm -> screen { ChargingScreen(vm, onBack = {}) } }
    @Test fun climateSeats() = vm().let { vm ->
        screen {
            io.github.alamo3.openblue.ui.SeatTemperatures(
                vm, vm.editor.copy(driverSeat = 8, passengerSeat = 4, rearLeftSeat = 7), {}, onDone = {}, initial = 0,
            )
        }
    }
    @Test fun climatePreset() = vm().let { vm -> screen { io.github.alamo3.openblue.ui.PresetEditor(vm, warm = true, onDone = {}) } }
    @Test fun vehicle() = vm().let { vm -> screen { VehicleScreen(vm, onBack = {}) } }
    @Test fun data() = vm().let { vm -> screen { DataScreen(vm, onBack = {}, open = {}) } }
    @Test fun batteries() = vm().let { vm -> vm.showDemoHistory(); screen { BatteryScreen(vm, onBack = {}) } }
    @Test fun tires() = vm().let { vm -> vm.showDemoHistory(); screen { TiresScreen(vm, onBack = {}) } }
    @Test fun chargelog() = vm().let { vm -> vm.showDemoHistory(); screen { ChargeLogScreen(vm, onBack = {}) } }
    @Test fun report() = demoMonth().let { vm -> screen { ReportScreen(vm, onBack = {}) } }
    private fun demoMonth() = vm().also { it.showDemoHistory(); it.showDemoMonthTrips(); it.changeGas(null, 28.0); it.showDemoGasPrice() }

    @Test fun reportGas() = demoMonth().let { vm -> screen {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.wrapContentHeight(androidx.compose.ui.Alignment.Top, unbounded = true)
                    .height(3400.dp).offset(y = (-2549).dp),
            ) { ReportScreen(vm, onBack = {}) }
        }
    } }

    @Test fun chargeEditor() = vm().let { vm -> vm.showDemoChargeLog(); screen {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(24.dp)) {
            io.github.alamo3.openblue.ui.ChargeEditor(vm.chargeLog.last(), "22.87", {}, {}, {})
        }
    } }

    @Test fun reportLower() = demoMonth().let { vm -> screen {
        // The same page further down.
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.wrapContentHeight(androidx.compose.ui.Alignment.Top, unbounded = true)
                    .height(1600.dp).offset(y = (-749).dp),
            ) { ReportScreen(vm, onBack = {}) }
        }
    } }

    private fun pdf(page: Int) {
        val vm = demoMonth()
        val month = java.time.YearMonth.now()
        val d = io.github.alamo3.openblue.work.Reports.detail(
            month, vm.history, vm.chargeLog, vm.trips, vm.chargePrices.packKwh, vm.gasPriceUsed, vm.gasMpg, java.time.ZoneId.systemDefault(),
        )
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 1080, screenHeight = 1398))
        paparazzi.snapshot {
            val context = androidx.compose.ui.platform.LocalContext.current
            val info = io.github.alamo3.openblue.ui.reportInfo(context, vm, month)
            androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize()) {
                drawContext.canvas.nativeCanvas.apply {
                    save()
                    scale(size.width / 612f, size.width / 612f)
                    io.github.alamo3.openblue.ui.ReportPdf.draw(this, page, d, info)
                    restore()
                }
            }
        }
    }

    @Test fun pdfFirst() = pdf(0)
    @Test fun pdfSecond() = pdf(1)

    @Test fun leaveby() = vm().let { vm ->
        vm.saveDeparture(io.github.alamo3.openblue.work.Departure(id = 1, belowC = 0.0, aboveC = (85 - 32) * 5.0 / 9.0, ask = true))
        screen { LeaveByScreen(vm, onBack = {}) }
    }
    @Test fun energy() = vm().let { vm -> vm.showDemoTrips(); screen { io.github.alamo3.openblue.ui.EnergyScreen(vm, onBack = {}, today = java.time.LocalDate.of(2026, 12, 23)) } }
    @Test fun energyday() = vm().let { vm -> vm.showDemoTrips(); screen { io.github.alamo3.openblue.ui.EnergyScreen(vm, onBack = {}, today = java.time.LocalDate.of(2026, 12, 22), startDay = true) } }
    @Test fun chargers() = vm().let { vm -> vm.saveStationKey("demo"); vm.showDemoCharging(); screen { io.github.alamo3.openblue.ui.ChargersScreen(vm, onBack = {}) } }
    @Test fun chargerskey() = vm().let { vm -> screen { io.github.alamo3.openblue.ui.ChargersScreen(vm, onBack = {}) } }
    @Test fun findcar() = screen { io.github.alamo3.openblue.ui.FindCarView(metres = 42f, arrow = 35f, accuracy = 4f, miles = true, allowed = true, onClose = {}) }
    @Test fun appearance() = vm().let { vm -> screen { SettingsScreen(vm, onBack = {}, startPage = SettingsPage.APPEARANCE) } }

    private val widgetData = WidgetData(
        signedIn = true, name = "My IONIQ 5", battery = 62, range = "192 mi", charging = true, line = "Charging 7.5 kW, 1 h 35 min left",
        locked = true, climateOn = false, tempOutside = "46°", pending = null, details = listOf(Detail("Locked · all closed"), Detail("Tires OK"), Detail("Limit AC 80% · DC 90%")),
        still = CarPaint.LUCID_BLUE.side, battery12v = 89, canCharge = true, limit = 80, power = "7.5 kW", odometer = "8,112 mi", place = "Parked · Home",
    )

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun widget(width: Int, height: Int, data: WidgetData = widgetData) {
        val context = paparazzi.context
        val views = runBlocking {
            GlanceRemoteViews().compose(context, DpSize(width.dp, height.dp)) { GlanceTheme { Content(context, data) } }.remoteViews
        }
        val density = context.resources.displayMetrics.density
        val frame = FrameLayout(context)
        val card = FrameLayout(context)
        card.addView(views.apply(context, card))
        frame.addView(card, FrameLayout.LayoutParams((width * density).toInt(), (height * density).toInt(), android.view.Gravity.CENTER))
        paparazzi.snapshot(frame)
    }

    @Test fun widgetlarge() = widget(380, 305)
    @Test fun widgetev6() = widget(380, 305, widgetData.copy(name = "My EV6", still = CarBody.EV6.sideIn(CarPaint.YACHT_BLUE), lamps = false))
    @Test fun widgetday() = widget(380, 305, widgetData.copy(night = false, charging = false, power = null, battery = 73))
    @Test fun widgetevening() = widget(380, 305, widgetData.copy(night = false, sky = Daylight.Sky.EVENING))
    @Test fun widgetrain() = widget(380, 305, widgetData.copy(night = false, sky = Daylight.Sky.MIDDAY, precip = Precip.RAIN))
    @Test fun widgetsnow() = widget(380, 305, widgetData.copy(night = false, sky = Daylight.Sky.MIDDAY, precip = Precip.SNOW))
    @Test fun widgetsleet() = widget(380, 305, widgetData.copy(precip = Precip.SLEET))
}

/** Minimal in-memory SharedPreferences for tests. */
internal class DocsPrefs : SharedPreferences {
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

private object DocsRegistry : ActivityResultRegistryOwner {
    override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {}
    }
}
