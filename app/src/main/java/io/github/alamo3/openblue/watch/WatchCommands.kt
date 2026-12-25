package io.github.alamo3.openblue.watch

import android.content.Context
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.shared.CarSnapshot
import io.github.alamo3.openblue.ui.CarBody
import io.github.alamo3.openblue.ui.CarPaint
import io.github.alamo3.openblue.shared.WatchLink
import io.github.alamo3.openblue.ui.Units
import io.github.alamo3.openblue.widget.CarWidget
import io.github.alamo3.openblue.widget.WidgetAction
import io.github.alamo3.openblue.widget.WidgetData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Commands from the watch. They go the same way as the widget's buttons; the watch never talks to Hyundai. */
class WatchCommands : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WatchLink.DO) return
        val what = event.data.decodeToString()
        when (what) {
            WatchLink.SYNC -> {}
            WatchLink.UNLOCK -> if (SecureStore(this).watchUnlock) WidgetAction.send(this, what)
            WatchLink.REFRESH, WatchLink.LOCK, WatchLink.CLIMATE_START, WatchLink.CLIMATE_STOP,
            WatchLink.CHARGE_START, WatchLink.CHARGE_STOP, WatchLink.LOCATE, WatchLink.LIGHTS -> WidgetAction.send(this, what)
            else -> return
        }
        runBlocking { CarWidget.updateAll(applicationContext) } // also sends the watch the new state
    }
}

object WatchSync {
    /** Sends the watch what the widget shows now. Does nothing if there's no watch, or no Play services. */
    fun push(context: Context) {
        runCatching {
            val store = SecureStore(context)
            val d = WidgetData.load(context)
            val loc = store.lastLocation?.takeUnless { it.lat == 0.0 && it.lon == 0.0 }?.takeIf { d.signedIn }
            val snap = if (!d.signedIn) CarSnapshot() else CarSnapshot(
                signedIn = true, name = d.name, battery = d.battery, range = d.range, charging = d.charging, line = d.line,
                locked = d.locked, climateOn = d.climateOn, outside = d.tempOutside, pending = d.pending, note = d.note,
                noteOk = d.noteOk, alert = d.details.firstOrNull { it.alert }?.text, battery12v = d.battery12v, limit = d.limit,
                odometer = d.odometer, place = d.place, updatedAt = d.updatedAt, canCharge = d.canCharge, canUnlock = store.watchUnlock,
                lat = loc?.lat, lon = loc?.lon, locatedAt = loc?.fetchedAt, miles = Units.of(store).miles,
                power = d.power, parked = loc != null && loc.fetchedAt == store.parkedAt,
                paint = if (CarBody.current(context) in listOf(CarBody.IONIQ5, CarBody.EV6)) CarPaint.current(context).swatch else null,
                ev6 = CarBody.current(context) == CarBody.EV6,
            )
            val req = PutDataMapRequest.create(WatchLink.STATE).apply { dataMap.putString(WatchLink.KEY_JSON, Json.encodeToString(snap)) }
            Wearable.getDataClient(context).putDataItem(req.asPutDataRequest().setUrgent())
        }
    }
}
