package io.github.alamo3.openblue.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Where the phone is and which way it points, for guiding you to the car. */
object Finder {
    fun allowed(context: Context) = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    fun location(context: Context): Flow<Location> = callbackFlow {
        val lm = context.getSystemService(LocationManager::class.java)
        var best: Location? = null
        val listener = LocationListener { l ->
            val b = best
            // Prefer the more accurate fix unless it's getting old.
            if (b == null || l.accuracy <= b.accuracy * 1.5f || l.time - b.time > 15_000) {
                best = l
                trySend(l)
            }
        }
        if (allowed(context)) {
            val providers = listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in lm.allProviders }
            providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time }
                ?.takeIf { System.currentTimeMillis() - it.time < 2 * 60_000 }?.let { listener.onLocationChanged(it) }
            providers.forEach { p -> runCatching { lm.requestLocationUpdates(p, 2_000L, 1f, listener, context.mainLooper) } }
        }
        awaitClose { lm.removeUpdates(listener) }
    }

    /** Degrees clockwise from magnetic north that the top of the phone points to. */
    fun heading(context: Context): Flow<Float> = callbackFlow {
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        val m = FloatArray(9)
        val o = FloatArray(3)
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(m, e.values)
                trySend(Math.toDegrees(SensorManager.getOrientation(m, o)[0].toDouble()).toFloat())
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
        awaitClose { sm.unregisterListener(l) }
    }

    fun metres(from: Location, lat: Double, lon: Double): Float = FloatArray(1).also { Location.distanceBetween(from.latitude, from.longitude, lat, lon, it) }[0]

    /** How far to turn the arrow from straight up so it points at the car. */
    fun arrow(from: Location, lat: Double, lon: Double, heading: Float): Float {
        val r = FloatArray(2).also { Location.distanceBetween(from.latitude, from.longitude, lat, lon, it) }
        val declination = GeomagneticField(from.latitude.toFloat(), from.longitude.toFloat(), from.altitude.toFloat(), from.time).declination
        return r[1] - (heading + declination)
    }
}

/** Feet (or metres) all the way up close; miles or km once it's a long walk. */
fun findDistance(metres: Float, miles: Boolean): String = when {
    miles && metres < 1609 -> "${(metres * 3.28084f).toInt()} ft"
    miles -> "%.1f mi".format(metres / 1609.344f)
    metres < 1000 -> "${metres.toInt()} m"
    else -> "%.1f km".format(metres / 1000)
}
