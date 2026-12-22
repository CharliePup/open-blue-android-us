package io.github.alamo3.openblue.work

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import io.github.alamo3.openblue.api.CarLocation
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.widget.CarWidget
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * When the phone drops off the car's Bluetooth you've just parked: the phone's position then is
 * where the car is. It becomes the car's location everywhere, including Find car on the watch.
 */
object ParkingSpot {
    private fun has(context: Context, p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    suspend fun save(context: Context) {
        val here = withTimeoutOrNull(8_000) { locate(context) } ?: return
        val store = SecureStore(context)
        val spot = CarLocation(lat = here.latitude, lon = here.longitude, heading = null, time = null, fetchedAt = System.currentTimeMillis())
        store.lastLocation = spot
        store.parkedAt = spot.fetchedAt
        CarWidget.updateAll(context)
    }

    @SuppressLint("MissingPermission")
    private suspend fun locate(context: Context): Location? {
        if (!has(context, Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val provider = when {
            Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> LocationManager.NETWORK_PROVIDER
        }
        // A position from the last minute or two is as good as a new one, and arrives at once.
        fun recent() = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            ?.takeIf { System.currentTimeMillis() - it.time < 90_000 && it.accuracy < 60 }
        recent()?.let { return it }
        if (Build.VERSION.SDK_INT < 30) return runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            ?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }
        return suspendCancellableCoroutine { c ->
            val cancel = CancellationSignal()
            c.invokeOnCancellation { cancel.cancel() }
            runCatching { lm.getCurrentLocation(provider, cancel, context.mainExecutor) { if (c.isActive) c.resume(it) } }
                .onFailure { if (c.isActive) c.resume(null) }
        }
    }
}
