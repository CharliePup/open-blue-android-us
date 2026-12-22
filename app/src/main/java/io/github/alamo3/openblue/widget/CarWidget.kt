package io.github.alamo3.openblue.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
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
import io.github.alamo3.openblue.ui.CarStatus
import io.github.alamo3.openblue.ui.formatMinutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.text.DateFormat
import kotlin.math.roundToInt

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
    val tempOutside: Int?,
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
            val isUs = store.brand == Brand.HYUNDAI_USA
            fun degrees(c: Double) = (if (isUs) c * 9 / 5 + 32 else c).roundToInt()
            val pending = pendingAction(store, now)?.let { "${it.doing}…" }
            val note = store.widgetNote?.split('|', limit = 3)?.takeIf { it.size == 3 }
            // US accounts have no background checks, so an old "climate on" would stay forever.
            val climateOn = st?.climateOn == true && (
                st.updatedAt == null || now - st.updatedAt.time < CLIMATE_MS || now - store.climateStartedAt < CLIMATE_MS
            )
            val line = when {
                st == null -> "Open the app to load the car"
                st.charging && st.chargeMinutesLeft != null -> "Charging, full in ${formatMinutes(st.chargeMinutesLeft)}"
                st.charging -> "Charging"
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
                if (climateOn) add(Detail("Climate on" + (st.setTempC?.let { " · ${degrees(it)}°" } ?: "")))
                if (st.pluggedIn && !st.charging) add(Detail("Plugged in"))
                if (st.locked == true) add(Detail(if (open.isEmpty()) "Locked · all closed" else "Locked"))
                if (!st.tireWarning) add(Detail("Tires OK"))
                val limits = listOfNotNull(st.chargeLimitAc?.let { "AC $it%" }, st.chargeLimitDc?.let { "DC $it%" })
                if (limits.isNotEmpty()) add(Detail("Limit " + limits.joinToString(" · ")))
            }
            return WidgetData(
                signedIn = signedIn,
                name = v?.nickname?.ifBlank { null } ?: "Your car",
                battery = st?.battery,
                range = st?.range?.let { "$it ${st.rangeUnit}" },
                charging = st?.charging == true,
                line = line,
                locked = st?.locked,
                climateOn = climateOn,
                tempOutside = weather?.tempC?.let(::degrees),
                pending = pending,
                details = details,
                still = io.github.alamo3.openblue.ui.CarBody.current(context).still,
                battery12v = st?.battery12v,
                note = note?.let { (_, at, text) ->
                    "$text at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(at.toLongOrNull() ?: now)
                },
                noteOk = note?.first() != "false",
                confirmUnlock = store.confirmUnlock,
                askClimate = store.widgetAskClimate,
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
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = withContext(Dispatchers.IO) { WidgetData.load(context) }
        provideContent { GlanceTheme { Content(context, data) } }
    }

    companion object {
        private val SMALL = DpSize(110.dp, 48.dp)
        private val WIDE = DpSize(250.dp, 110.dp)
        private val LARGE = DpSize(250.dp, 200.dp)

        /** Redraws every Open Blue widget from what's stored now. */
        suspend fun updateAll(context: Context) = CarWidget().updateAll(context)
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
private fun Content(context: Context, d: WidgetData) {
    val size = LocalSize.current
    val c = GlanceTheme.colors
    Box(
        GlanceModifier.fillMaxSize().background(c.widgetBackground).cornerRadius(22.dp)
            .clickable(openApp(context)),
    ) {
        if (!d.signedIn) {
            Column(GlanceModifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Open Blue", style = TextStyle(color = c.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp))
                Text("Sign in to see your car here", style = TextStyle(color = c.onSurfaceVariant, fontSize = 13.sp))
            }
            return@Box
        }
        if (size.height < 100.dp) Small(d) else Full(context, d, tall = size.height >= 190.dp)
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
        d.tempOutside?.let { Text("$it°", style = TextStyle(color = c.onSurfaceVariant, fontSize = 14.sp)) }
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
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Lock and Unlock are both always there: the stored state can be out of date.
            Button(
                icon = R.drawable.ic_w_lock, label = "Lock",
                tint = if (d.locked == true) GREEN else c.onSurface,
                action = run(WidgetAction.LOCK),
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(GlanceModifier.width(6.dp))
            Button(
                icon = R.drawable.ic_w_lock_open, label = "Unlock",
                tint = if (d.locked == false) RED else c.onSurface,
                action = if (d.confirmUnlock) openUnlock(context) else run(WidgetAction.UNLOCK),
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(GlanceModifier.width(6.dp))
            Button(
                icon = R.drawable.ic_w_air,
                label = if (d.climateOn) "Stop" else "Climate",
                tint = if (d.climateOn) ORANGE else c.onSurface,
                action = when {
                    d.climateOn -> run(WidgetAction.CLIMATE_STOP)
                    d.askClimate -> openPicker(context)
                    else -> run(WidgetAction.CLIMATE_START)
                },
                modifier = GlanceModifier.defaultWeight(),
            )
            if (d.canCharge) {
                Spacer(GlanceModifier.width(6.dp))
                Button(
                    icon = R.drawable.ic_w_bolt,
                    label = if (d.charging) "Stop" else "Charge",
                    tint = if (d.charging) GREEN else c.onSurface,
                    action = run(if (d.charging) WidgetAction.CHARGE_STOP else WidgetAction.CHARGE_START),
                    modifier = GlanceModifier.defaultWeight(),
                )
            }
        }
    }
}

@Composable
private fun Button(icon: Int, label: String, tint: ColorProvider, action: androidx.glance.action.Action, modifier: GlanceModifier) {
    Column(
        modifier.height(48.dp).background(GlanceTheme.colors.secondaryContainer).cornerRadius(16.dp).clickable(action),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(ImageProvider(icon), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(tint))
        Text(label, style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}
