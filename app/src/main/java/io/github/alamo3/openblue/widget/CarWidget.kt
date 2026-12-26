package io.github.alamo3.openblue.widget

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import androidx.glance.LocalContext
import androidx.glance.appwidget.AndroidRemoteViews
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.alamo3.openblue.CommandProgress
import io.github.alamo3.openblue.MainActivity
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.api.int
import io.github.alamo3.openblue.ui.CarBody
import io.github.alamo3.openblue.ui.CarPaint
import io.github.alamo3.openblue.ui.CarStatus
import io.github.alamo3.openblue.ui.Units
import io.github.alamo3.openblue.ui.WidgetButton
import io.github.alamo3.openblue.ui.formatMinutes
import io.github.alamo3.openblue.watch.WatchSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.text.DateFormat

/** One extra status line on the widget. */
data class Detail(val text: String, val alert: Boolean = false)

/** What the widget shows, read from what the app keeps on the phone. */
data class WidgetData(
    val signedIn: Boolean,
    val name: String,
    val battery: Int?,
    val range: String?,
    val charging: Boolean,
    val line: String,
    val locked: Boolean?,
    val climateOn: Boolean,
    val tempOutside: String?,
    /** "Locking…" while a command from the widget waits for the car. */
    val pending: String?,
    /** Extra status lines for the tall layout; [Detail.alert] ones need attention. */
    val details: List<Detail> = emptyList(),
    /** Picture of the car (its model, or the stand-in for its body type). */
    val still: Int = R.drawable.car_still,
    val battery12v: Int? = null,
    /** How the last command went, e.g. "Locked at 8:52 PM"; [noteOk] false needs attention. */
    val note: String? = null,
    val noteOk: Boolean = true,
    /** Unlocking needs a fingerprint first. */
    val confirmUnlock: Boolean = true,
    /** The Climate button opens the picker instead of starting the last settings. */
    val askClimate: Boolean = false,
    /** The account's API can start and stop charging. */
    val canCharge: Boolean = false,
    /** AC or DC limit, whichever applies to how it's plugged in. */
    val limit: Int? = null,
    val buttons: List<io.github.alamo3.openblue.ui.WidgetButton> = io.github.alamo3.openblue.ui.WidgetButton.entries,
    /** "7.5 kW" while charging. */
    val power: String? = null,
    val odometer: String? = null,
    /** "Parked · Home". */
    val place: String = "",
    /** When the car last reported, as a time (or a date if that wasn't today). */
    val updated: String? = null,
    val updatedAt: Long? = null,
    /** The sun is down where the car is: dark background and lights on. */
    val night: Boolean = true,
    /** The sky behind the car: morning, midday or evening while the sun is up. */
    val sky: Daylight.Sky = if (night) Daylight.Sky.NIGHT else Daylight.Sky.MIDDAY,
    /** The picture is the IONIQ 5 side view, whose lamp positions are known. */
    val lamps: Boolean = true,
    /** Rain, snow or sleet to animate; null when it's dry or animations are off. */
    val precip: Precip? = null,
) {
    companion object {
        /** A command still waiting after this long is shown as done; the notification says how it went. */
        private const val PENDING_MS = 3 * 60_000L

        /** Remote climate runs at most 30 minutes; a report older than this can't still mean "on". */
        private const val CLIMATE_MS = 35 * 60_000L

        /** The command still waiting for the car, if any. */
        fun pendingAction(store: SecureStore, now: Long = System.currentTimeMillis()): CommandProgress.Action? {
            val (name, at) = store.widgetPending?.split('|')?.takeIf { it.size == 2 } ?: return null
            if (now - (at.toLongOrNull() ?: 0) > PENDING_MS) return null
            return runCatching { CommandProgress.Action.valueOf(name) }.getOrNull()
        }

        fun load(context: Context, now: Long = System.currentTimeMillis()): WidgetData {
            val store = SecureStore(context)
            val v = store.vehicle
            val signedIn = v != null && store.username != null
            val st = store.cachedStatus?.let { raw ->
                runCatching { CarStatus.from(Json.parseToJsonElement(raw).jsonObject, emptyList()) }.getOrNull()
            }
            val weather = store.lastWeather?.takeIf { now - it.fetchedAt < 3 * 3600_000L }
            val isUs = store.brand.isUsa
            val units = Units.of(store)
            val rawNote = store.widgetNote?.split('|', limit = 3)?.takeIf { it.size == 3 }
            // "Refreshing…" is a state, not a result; ignore one left behind by a killed process.
            val refreshing = rawNote?.get(2)?.endsWith("…") == true
            val pending = pendingAction(store, now)?.let { "${it.doing}…" }
                ?: rawNote?.takeIf { refreshing && now - (it[1].toLongOrNull() ?: 0) < 60_000 }?.get(2)
            val note = rawNote?.takeUnless { refreshing }
            // US accounts have no background checks, so an old "climate on" would stay forever.
            val climateOn = st?.climateOn == true && (
                st.updatedAt == null || now - st.updatedAt.time < CLIMATE_MS || now - store.climateStartedAt < CLIMATE_MS
            )
            val line = when {
                st == null -> "Open the app to load the car"
                st.charging -> listOfNotNull(
                    "Charging" + (st.chargeKw?.let { " ${io.github.alamo3.openblue.ui.powerText(it)}" } ?: ""),
                    st.chargeMinutesLeft?.let { "${formatMinutes(it)} left" },
                ).joinToString(", ")
                else -> st.updatedAt?.let { "Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(it) } ?: ""
            }
            // Most urgent first: the tall layout shows the first few.
            val details = buildList {
                if (st == null) return@buildList
                val open = st.openDoors.map { "$it door" } + st.openWindows.map { "$it window" } +
                    listOfNotNull("trunk".takeIf { st.trunkOpen }, "frunk".takeIf { st.frunkOpen })
                if (open.isNotEmpty()) add(Detail("Open: " + open.joinToString(", "), alert = true))
                if (st.locked == false) add(Detail("Unlocked", alert = true))
                if (st.tireWarning) add(Detail("Tire pressure low", alert = true))
                if (climateOn) add(Detail("Climate on" + (st.setTempC?.let { " · ${units.setPoint(it)}°" } ?: "")))
                if (st.pluggedIn && !st.charging) add(Detail("Plugged in"))
                if (st.locked == true) add(Detail(if (open.isEmpty()) "Locked · all closed" else "Locked"))
                if (!st.tireWarning) add(Detail("Tires OK"))
                val limits = listOfNotNull(st.chargeLimitAc?.let { "AC $it%" }, st.chargeLimitDc?.let { "DC $it%" })
                if (limits.isNotEmpty()) add(Detail("Limit " + limits.joinToString(" · ")))
            }
            val body = CarBody.current(context)
            val dcFast = st?.charging == true && st.chargeLimitDc != null &&
                Json.parseToJsonElement(store.cachedStatus.orEmpty()).int("evStatus.batteryPlugin") == 1
            return WidgetData(
                signedIn = signedIn,
                name = v?.nickname?.ifBlank { null } ?: "Your car",
                battery = st?.battery,
                range = st?.range?.let { units.distanceText(it.toDouble(), st.rangeUnit) },
                charging = st?.charging == true,
                line = line,
                locked = st?.locked,
                climateOn = climateOn,
                tempOutside = weather?.tempC?.let(units::temp),
                pending = pending,
                details = details,
                still = body.sideIn(CarPaint.current(context)),
                limit = if (dcFast) st?.chargeLimitDc else st?.chargeLimitAc,
                odometer = store.caps?.let { c -> c.odometer?.let { units.distanceText(it, if (c.odometerUnit == 3) "mi" else "km") } },
                place = listOfNotNull(
                    if (st?.driving == true) "Driving" else "Parked",
                    "Home".takeIf { st?.driving != true && store.carAtHome == true },
                ).joinToString(" · "),
                updatedAt = st?.updatedAt?.time,
                night = store.lastLocation.let { !Daylight.isDay(it?.lat, it?.lon, now) },
                sky = store.lastLocation.let { Daylight.sky(it?.lat, it?.lon, now) },
                lamps = body == CarBody.IONIQ5,
                precip = if (!store.weatherAnimations) null else {
                    Precip.entries.firstOrNull { it.name == store.weatherPreview }
                        // Showers pass quickly, so only a fairly fresh reading counts.
                        ?: Precip.of(store.lastWeather?.takeIf { now - it.fetchedAt < 75 * 60_000L }?.code)
                },
                updated = st?.updatedAt?.let {
                    if (DateUtils.isToday(it.time)) DateFormat.getTimeInstance(DateFormat.SHORT).format(it)
                    else DateUtils.formatDateTime(context, it.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
                },
                battery12v = st?.battery12v,
                note = note?.let { (_, at, text) ->
                    "$text at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(at.toLongOrNull() ?: now)
                },
                noteOk = note?.first() != "false",
                confirmUnlock = store.confirmUnlock,
                askClimate = store.widgetAskClimate,
                buttons = store.widgetButtons,
                power = st?.chargeKw?.let { io.github.alamo3.openblue.ui.powerText(it) },
                canCharge = isUs && v != null && v.fuelKindCode.uppercase() in setOf("E", "P"),
            )
        }
    }
}

/**
 * Home-screen widget: battery, range, 12V and charging at a glance, with lock, unlock, climate and
 * charging buttons that send the command in the background without opening the app. Unlocking asks
 * for a fingerprint over the home screen when "Confirm before unlocking" is on.
 */
class CarWidget : GlanceAppWidget() {
    // The real size: the battery bar is drawn to fit, and a widget stack fixes the size anyway.
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val first = withContext(Dispatchers.IO) { WidgetData.load(context) }
        Daylight.schedule(context, androidx.work.ExistingWorkPolicy.KEEP)
        WeatherWorker.sync(context)
        provideContent {
            // Glance keeps this composition alive for a while, and updating the widget then only
            // recomposes it: it doesn't run provideGlance again. So the data has to be read again
            // in here, or "Refreshing…" stays up after the answer has arrived.
            val version by changes.collectAsState()
            val data by produceState(first, version) { value = withContext(Dispatchers.IO) { WidgetData.load(context) } }
            GlanceTheme { Content(context, data) }
        }
    }

    companion object {
        /** Counts [updateAll] calls, so a widget that's already composed reads the data again. */
        private val changes = MutableStateFlow(0)

        /** Redraws every Open Blue widget, and the watch, from what's stored now. */
        suspend fun updateAll(context: Context) {
            withContext(Dispatchers.IO) {
                WatchSync.push(context)
                io.github.alamo3.openblue.work.ChargingNotice.update(context)
            }
            changes.update { it + 1 }
            CarWidget().updateAll(context)
            Daylight.schedule(context)
        }
    }
}

class CarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CarWidget()
}

private val GREEN = ColorProvider(Color(0xFF34C77B))
private val ORANGE = ColorProvider(Color(0xFFFF8A4C))
private val RED = ColorProvider(Color(0xFFFF5A52))

private fun openApp(context: Context) = actionStartActivity(
    Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    },
)

private fun openPicker(context: Context) = actionStartActivity(
    Intent(context, ClimatePickerActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
)

private fun openUnlock(context: Context) = actionStartActivity(
    Intent(context, UnlockActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
)

private fun run(what: String) = actionRunCallback<WidgetAction>(actionParametersOf(WidgetAction.WHAT to what))

@Composable
internal fun Content(context: Context, d: WidgetData) {
    val size = LocalSize.current
    val c = GlanceTheme.colors
    Box(
        GlanceModifier.fillMaxSize().background(c.widgetBackground).cornerRadius(22.dp)
            .clickable(openApp(context)),
    ) {
        if (!d.signedIn) {
            Column(GlanceModifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(io.github.alamo3.openblue.ui.AppIcon.name(LocalContext.current), style = TextStyle(color = c.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp))
                Text("Sign in to see your car here", style = TextStyle(color = c.onSurfaceVariant, fontSize = 13.sp))
            }
            return@Box
        }
        when {
            size.height < 100.dp -> Small(d)
            size.height >= 260.dp && size.width >= 280.dp -> Hero(context, d, size.width.value - 2 * HERO_PAD, size.height.value)
            else -> Full(context, d, tall = size.height >= 190.dp)
        }
    }
}

@Composable
private fun Small(d: WidgetData) {
    val c = GlanceTheme.colors
    Row(GlanceModifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(d.battery?.let { "$it%" } ?: "–", style = TextStyle(color = c.onSurface, fontWeight = FontWeight.Bold, fontSize = 22.sp))
        if (d.charging) Image(ImageProvider(R.drawable.ic_w_bolt), "Charging", GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(GREEN))
        Spacer(GlanceModifier.defaultWeight())
        LockIcon(d.locked, 20)
    }
}

@Composable
private fun LockIcon(locked: Boolean?, dp: Int) {
    Image(
        ImageProvider(if (locked == false) R.drawable.ic_w_lock_open else R.drawable.ic_w_lock),
        when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "Lock state unknown" },
        GlanceModifier.size(dp.dp),
        colorFilter = ColorFilter.tint(if (locked == false) RED else GlanceTheme.colors.onSurfaceVariant),
    )
}

/** Name, outside temperature and refresh; battery, range and 12V; and the status line. */
@Composable
private fun Header(d: WidgetData) {
    val c = GlanceTheme.colors
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(d.name, style = TextStyle(color = c.onSurface, fontWeight = FontWeight.Medium, fontSize = 15.sp), maxLines = 1)
        Spacer(GlanceModifier.defaultWeight())
        d.tempOutside?.let { Text(it, style = TextStyle(color = c.onSurfaceVariant, fontSize = 14.sp)) }
        Image(
            ImageProvider(R.drawable.ic_w_refresh), "Refresh",
            GlanceModifier.size(32.dp).padding(6.dp).clickable(run(WidgetAction.REFRESH)),
            colorFilter = ColorFilter.tint(c.onSurfaceVariant),
        )
    }
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(d.battery?.let { "$it%" } ?: "–", style = TextStyle(color = c.onSurface, fontWeight = FontWeight.Bold, fontSize = 30.sp))
        Spacer(GlanceModifier.width(8.dp))
        d.range?.let { Text(it, style = TextStyle(color = c.onSurfaceVariant, fontSize = 15.sp), modifier = GlanceModifier.padding(bottom = 5.dp)) }
        if (d.charging) {
            Spacer(GlanceModifier.width(6.dp))
            Image(ImageProvider(R.drawable.ic_w_bolt), "Charging", GlanceModifier.size(20.dp).padding(bottom = 4.dp), colorFilter = ColorFilter.tint(GREEN))
        }
    }
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            d.pending ?: d.note ?: d.line,
            style = TextStyle(
                color = when {
                    d.pending != null -> c.primary
                    d.note != null -> if (d.noteOk) GREEN else RED
                    d.charging -> GREEN
                    else -> c.onSurfaceVariant
                },
                fontSize = 12.sp,
            ),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        d.battery12v?.let {
            Text("12V $it%", style = TextStyle(color = if (it < 40) RED else c.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        }
    }
}

@Composable
private fun Full(context: Context, d: WidgetData, tall: Boolean) {
    val c = GlanceTheme.colors
    Column(GlanceModifier.fillMaxSize().padding(14.dp)) {
        if (tall) {
            // The car gets the whole right half, from the top down to the buttons.
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(end = 6.dp)) {
                    Header(d)
                    Spacer(GlanceModifier.height(6.dp))
                    d.details.take(4).forEach { line ->
                        Text(
                            line.text,
                            style = TextStyle(color = if (line.alert) RED else c.onSurfaceVariant, fontSize = 12.sp),
                            maxLines = 2,
                            modifier = GlanceModifier.padding(bottom = 3.dp),
                        )
                    }
                }
                Image(
                    ImageProvider(d.still), d.name,
                    GlanceModifier.defaultWeight().fillMaxHeight(),
                    contentScale = ContentScale.Fit,
                )
            }
        } else {
            Header(d)
            Spacer(GlanceModifier.defaultWeight())
        }
        Buttons(context, d)
    }
}

/** [look] is set on the large layout, which has its own day and night colours. */
@Composable
private fun Buttons(context: Context, d: WidgetData, look: Look? = null) {
    val c = GlanceTheme.colors
    val plain = look?.text ?: c.onSurface
    val bg = look?.panel ?: c.secondaryContainer
    val text = look?.text ?: c.onSecondaryContainer
    val green = look?.good ?: GREEN
    val orange = look?.warm ?: ORANGE
    val red = look?.bad ?: RED
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The buttons chosen in Settings, in that order.
        val shown = d.buttons.filter { it != WidgetButton.CHARGE || d.canCharge }
        shown.forEachIndexed { i, b ->
            if (i > 0) Spacer(GlanceModifier.width(8.dp))
            val each = GlanceModifier.defaultWeight()
            when (b) {
                WidgetButton.LOCK -> Button(R.drawable.ic_w_lock, "Lock", if (d.locked == true) green else plain, run(WidgetAction.LOCK), each, bg, text)
                WidgetButton.UNLOCK -> Button(
                    R.drawable.ic_w_lock_open, "Unlock", if (d.locked == false) red else plain,
                    if (d.confirmUnlock) openUnlock(context) else run(WidgetAction.UNLOCK), each, bg, text,
                )
                WidgetButton.CLIMATE -> Button(
                    R.drawable.ic_w_air, if (d.climateOn) "Stop" else "Climate", if (d.climateOn) orange else plain,
                    when {
                        d.climateOn -> run(WidgetAction.CLIMATE_STOP)
                        d.askClimate -> openPicker(context)
                        else -> run(WidgetAction.CLIMATE_START)
                    },
                    each, bg, text,
                )
                WidgetButton.CHARGE -> Button(
                    R.drawable.ic_w_bolt, if (d.charging) "Stop" else "Charge", if (d.charging) green else plain,
                    run(if (d.charging) WidgetAction.CHARGE_STOP else WidgetAction.CHARGE_START), each, bg, text,
                )
            }
        }
    }
}

private const val HERO_PAD = 16f
private const val BAR_HEIGHT = 58f
private const val TEXT_ROOM = 108f
private const val CAR_GAP = 2f

/**
 * The large layout's colours. The name, place and range sit on the sky: dark text by day, light at
 * night. Everything from the battery bar down sits on navy day and night, so it uses light text and
 * see-through panels, and reads calmly against a dark wallpaper.
 */
private class Look(sky: Daylight.Sky) {
    private val night = sky == Daylight.Sky.NIGHT
    val skyText = ColorProvider(Color(if (night) 0xFFF4F6F8 else 0xFF0F2233))
    val skyMuted = ColorProvider(Color(if (night) 0xFFA3ABB3 else 0xFF2F4B66))
    val panel = ColorProvider(Color(if (night) 0x1FFFFFFF else 0x24FFFFFF))
    val text = ColorProvider(Color(0xFFF4F6F8))
    val muted = ColorProvider(Color(if (night) 0xFFA3ABB3 else 0xFFB4C3D6))
    val good = ColorProvider(Color(0xFF34C77B))
    val warm = ColorProvider(Color(0xFFFF8A4C))
    val bad = ColorProvider(Color(0xFFFF5A52))
}

/**
 * The large layout (a full-size widget stack): the car from the side with its range, a battery bar
 * across the whole width with the charge limit marked, a row of details, and the buttons.
 */
@Composable
private fun Hero(context: Context, d: WidgetData, width: Float, height: Float) {
    val alert = d.details.firstOrNull { it.alert }?.text
    val look = Look(d.sky)
    val gap = if (height >= 300f) 10f else 6f
    // What the other rows leave for the car.
    val top = height - 2 * HERO_PAD - CAR_GAP - BAR_HEIGHT - 8 - 34 - gap - 48
    Column(
        GlanceModifier.fillMaxSize()
            .background(ImageProvider(skyBackdrop(width, height, d.sky, HERO_PAD + top, wet = d.precip != null)), ContentScale.FillBounds)
            .padding(HERO_PAD.dp),
    ) {
        Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.CenterEnd) {
            Image(
                ImageProvider(carScene(context, d.still, width, top, TEXT_ROOM, sky = d.sky, lights = d.sky == Daylight.Sky.NIGHT && d.lamps, wet = d.precip != null)),
                d.name, GlanceModifier.fillMaxSize(), contentScale = ContentScale.Fit,
            )
            d.precip?.let {
                AndroidRemoteViews(RemoteViews(LocalContext.current.packageName, it.layout), GlanceModifier.fillMaxSize())
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(d.name, style = TextStyle(color = look.skyMuted, fontWeight = FontWeight.Medium, fontSize = 14.sp), maxLines = 1)
                Text(d.place, style = TextStyle(color = look.skyText, fontSize = 13.sp), maxLines = 1)
                val (number, unit) = (d.range ?: "– ").split(' ', limit = 2)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(number, style = TextStyle(color = look.skyText, fontSize = 44.sp), maxLines = 1)
                    Text(unit, style = TextStyle(color = look.skyMuted, fontSize = 16.sp), modifier = GlanceModifier.padding(start = 3.dp, bottom = 8.dp), maxLines = 1)
                }
            }
        }
        Spacer(GlanceModifier.height(CAR_GAP.dp))
        Box(GlanceModifier.fillMaxWidth().height(BAR_HEIGHT.dp), contentAlignment = Alignment.CenterStart) {
            Image(
                ImageProvider(batteryBar(width, d.battery, d.limit, d.charging, d.sky == Daylight.Sky.NIGHT)),
                "Battery ${d.battery ?: "unknown"}%", GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            )
            // Text starts to the right of the circle drawn in the bar.
            Column(GlanceModifier.fillMaxWidth().padding(start = (BAR_HEIGHT + 8).dp, end = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.battery?.let { "$it%" } ?: "–", style = TextStyle(color = look.text, fontWeight = FontWeight.Bold, fontSize = 22.sp))
                    if (d.charging) Image(ImageProvider(R.drawable.ic_w_bolt), "Charging", GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(look.text))
                    d.power?.let { Text(it, style = TextStyle(color = look.text, fontWeight = FontWeight.Medium, fontSize = 14.sp), maxLines = 1) }
                }
                Text(
                    d.pending ?: d.note?.takeUnless { d.noteOk } ?: alert ?: d.note
                        ?: (if (d.charging) d.line.substringAfter(", ") else d.limit?.let { "Charge limit $it%" }).orEmpty(),
                    style = TextStyle(color = look.text, fontSize = 13.sp), maxLines = 1,
                )
            }
        }
        Spacer(GlanceModifier.height(8.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val chips = listOfNotNull(
                d.battery12v?.let { Chip(R.drawable.ic_w_battery12, "12V $it%", if (it < 40) look.bad else look.text, "12-volt battery") },
                d.odometer?.let { Chip(R.drawable.ic_w_odometer, it, look.text, "Odometer") },
                d.tempOutside?.let { Chip(R.drawable.ic_w_temp, it, look.text, "Outside temperature") },
                Chip(R.drawable.ic_w_refresh, d.updated ?: "Refresh", look.text, "Refresh. Last updated", refresh = true),
            )
            chips.forEachIndexed { i, chip ->
                Row(
                    GlanceModifier.defaultWeight().height(34.dp).padding(end = if (i < chips.lastIndex) 6.dp else 0.dp),
                ) {
                    Row(
                        GlanceModifier.fillMaxSize().background(look.panel).cornerRadius(17.dp)
                            .let { if (chip.refresh) it.clickable(run(WidgetAction.REFRESH)) else it },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(ImageProvider(chip.icon), chip.about, GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(look.muted))
                        Spacer(GlanceModifier.width(5.dp))
                        Text(chip.text, style = TextStyle(color = chip.color, fontWeight = FontWeight.Medium, fontSize = 13.sp), maxLines = 1)
                    }
                }
            }
        }
        Spacer(GlanceModifier.height(gap.dp))
        Buttons(context, d, look)
    }
}

private class Chip(val icon: Int, val text: String, val color: ColorProvider, val about: String, val refresh: Boolean = false)

/**
 * The battery bar as a picture [width] dp wide: a rounded track, the charge, a tick at the limit,
 * and at the left end a circle holding a battery filled to the same level.
 */
private fun batteryBar(width: Float, battery: Int?, limit: Int?, charging: Boolean, night: Boolean): Bitmap {
    val scale = 2f
    val w = (width.coerceIn(100f, 900f) * scale)
    val h = BAR_HEIGHT * scale
    val bmp = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, Path.Direction.CW) })
    paint.color = (if (night) 0x26FFFFFF else 0x2EFFFFFF).toInt()
    canvas.drawRect(0f, 0f, w, h, paint)
    val (from, to) = when {
        charging -> if (night) 0xFF14693F to 0xFF23965C else 0xFF1C7D4B to 0xFF2FB36C
        battery != null && battery <= 10 -> if (night) 0xFF8E2B26 to 0xFFC4423B else 0xFF9E302A to 0xFFD84B43
        battery != null && battery <= 20 -> if (night) 0xFF8A4A1D to 0xFFBF6A2C else 0xFF9A5420 to 0xFFD97A33
        else -> if (night) 0xFF1F4A82 to 0xFF2F6DB8 else 0xFF2C64AD to 0xFF4A90E2
    }
    if (battery != null) {
        val end = w * battery.coerceIn(0, 100) / 100f
        paint.shader = LinearGradient(0f, 0f, end.coerceAtLeast(1f), 0f, from.toInt(), to.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(-h, 0f, end, h), h / 2, h / 2, paint)
        paint.shader = null
    }
    if (limit != null && limit in 1..99) {
        paint.color = 0xB3FFFFFF.toInt()
        val x = w * limit / 100f
        canvas.drawRoundRect(RectF(x - 2f, h * 0.24f, x + 2f, h * 0.76f), 2f, 2f, paint)
    }
    // The circle and its battery.
    val c = h / 2
    paint.color = (if (night) 0xFF0A0F1A else 0xFF0B1A30).toInt()
    canvas.drawCircle(c, c, h * 0.40f, paint)
    val ink = 0xFFF4F6F8.toInt()
    val body = RectF(c - h * 0.12f, c - h * 0.19f, c + h * 0.12f, c + h * 0.22f)
    paint.color = ink
    canvas.drawRoundRect(RectF(c - h * 0.055f, body.top - h * 0.055f, c + h * 0.055f, body.top), 3f, 3f, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = h * 0.035f
    canvas.drawRoundRect(body, h * 0.05f, h * 0.05f, paint)
    paint.style = Paint.Style.FILL
    if (battery != null) {
        val inner = RectF(body).apply { inset(h * 0.045f, h * 0.045f) }
        inner.top = inner.bottom - inner.height() * battery.coerceIn(0, 100) / 100f
        paint.color = to.toInt()
        canvas.drawRect(inner, paint)
    }
    return bmp
}

@Composable
private fun Button(
    icon: Int, label: String, tint: ColorProvider, action: androidx.glance.action.Action, modifier: GlanceModifier,
    background: ColorProvider = GlanceTheme.colors.secondaryContainer,
    text: ColorProvider = GlanceTheme.colors.onSecondaryContainer,
) {
    Column(
        modifier.height(48.dp).background(background).cornerRadius(16.dp).clickable(action),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(ImageProvider(icon), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(tint))
        Text(label, style = TextStyle(color = text, fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}
