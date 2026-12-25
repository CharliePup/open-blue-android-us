package io.github.alamo3.openblue.watch

import android.content.pm.PackageManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import io.github.alamo3.openblue.shared.CarSnapshot
import io.github.alamo3.openblue.shared.WatchLink
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json

/** The car as the phone last described it, kept on the watch so it shows straight away. */
object Car {
    private const val KEY = "json"
    private val json = Json { ignoreUnknownKeys = true }

    private fun prefs(context: Context) = context.getSharedPreferences("car", Context.MODE_PRIVATE)

    /**
     * The battery ring's colour as ARGB: green while charging, red when low, otherwise the car's
     * paint, or blue when the paint is too dark to see on a black watch face.
     */
    fun ring(car: CarSnapshot): Int {
        if (car.charging) return 0xFF34C77B.toInt()
        if ((car.battery ?: 100) <= 15) return 0xFFFF5A52.toInt()
        val paint = car.paint?.toInt() ?: return BLUE
        val r = (paint shr 16 and 0xFF) / 255.0
        val g = (paint shr 8 and 0xFF) / 255.0
        val b = (paint and 0xFF) / 255.0
        return if (0.2126 * r + 0.7152 * g + 0.0722 * b < 0.22) BLUE else paint or 0xFF000000.toInt()
    }

    const val BLUE = 0xFF5B9BEA.toInt()

    fun load(context: Context): CarSnapshot? =
        prefs(context).getString(KEY, null)?.let { runCatching { json.decodeFromString<CarSnapshot>(it) }.getOrNull() }

    fun save(context: Context, raw: String) {
        prefs(context).edit().putString(KEY, raw).apply()
        runCatching {
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, BatteryComplication::class.java)).requestUpdateAll()
        }
        runCatching { TileService.getUpdater(context).requestUpdate(CarTile::class.java) }
    }

    fun flow(context: Context): Flow<CarSnapshot?> = callbackFlow {
        val p = prefs(context)
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(load(context)) }
        p.registerOnSharedPreferenceChangeListener(l)
        trySend(load(context))
        awaitClose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }

    /** Picks up what the phone sent while this app wasn't installed or running. */
    suspend fun fetch(context: Context) {
        runCatching {
            val items = Wearable.getDataClient(context).dataItems.await()
            try {
                items.filter { it.uri.path == WatchLink.STATE }
                    .firstNotNullOfOrNull { DataMapItem.fromDataItem(it).dataMap.getString(WatchLink.KEY_JSON) }
                    ?.let { save(context, it) }
            } finally {
                items.release()
            }
        }
    }

    /** Asks the phone to do [what]. False when no phone is reachable. */
    suspend fun send(context: Context, what: String): Boolean = runCatching {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        val phone = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: return false
        Wearable.getMessageClient(context).sendMessage(phone.id, WatchLink.DO, what.encodeToByteArray()).await()
        true
    }.getOrDefault(false)
}

/** Receives the car's state from the phone, whether or not the app is open. */
class CarListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == WatchLink.STATE }
            .mapNotNull { DataMapItem.fromDataItem(it.dataItem).dataMap.getString(WatchLink.KEY_JSON) }
            .lastOrNull()?.let {
                Car.save(this, it)
                runCatching { showIcon(Json { ignoreUnknownKeys = true }.decodeFromString<CarSnapshot>(it).ev6) }
            }
    }

    private fun showIcon(ev6: Boolean) {
        fun set(name: String, on: Boolean) {
            val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val c = ComponentName(packageName, "io.github.alamo3.openblue.watch.$name")
            if (packageManager.getComponentEnabledSetting(c) != want) packageManager.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP)
        }
        // The new one first, so there's never no icon.
        set(if (ev6) "Icon_EV6" else "Icon_IONIQ", true)
        set(if (ev6) "Icon_IONIQ" else "Icon_EV6", false)
    }
}
