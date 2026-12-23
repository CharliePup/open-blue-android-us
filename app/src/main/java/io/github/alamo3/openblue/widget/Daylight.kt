package io.github.alamo3.openblue.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.alamo3.openblue.data.SecureStore
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Whether the sun is up where the car is, worked out on the phone (no network). */
object Daylight {
    private const val MINUTE = 60_000L

    /** Without a location, day is 7 AM to 7 PM. */
    fun isDay(lat: Double?, lon: Double?, now: Long): Boolean {
        if (lat == null || lon == null) return Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY) in 7..18
        // Low-precision solar position, good to a fraction of a degree.
        val r = PI / 180
        val d = now / 86_400_000.0 - 10_957.5 // days since 2000-01-01 12:00 UTC
        val g = (357.529 + 0.98560028 * d) * r
        val l = (280.459 + 0.98564736 * d + 1.915 * sin(g) + 0.020 * sin(2 * g)) * r
        val e = (23.439 - 0.00000036 * d) * r
        val declination = asin(sin(e) * sin(l))
        val rightAscension = kotlin.math.atan2(cos(e) * sin(l), cos(l))
        val hourAngle = (280.46061837 + 360.98564736629 * d + lon) * r - rightAscension
        val elevation = asin(sin(lat * r) * sin(declination) + cos(lat * r) * cos(declination) * cos(hourAngle))
        return elevation > -0.833 * r // the top of the sun on the horizon
    }

    /** The next sunrise or sunset, or a day from now if there's none. */
    fun nextChange(lat: Double?, lon: Double?, now: Long): Long {
        val day = isDay(lat, lon, now)
        var t = now
        while (t < now + 24 * 60 * MINUTE) {
            t += MINUTE
            if (isDay(lat, lon, t) != day) return t
        }
        return t
    }

    /** Redraws the widget at the next sunrise or sunset. */
    fun schedule(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        runCatching {
            val at = SecureStore(context).lastLocation
            val now = System.currentTimeMillis()
            val request = OneTimeWorkRequestBuilder<DaylightWorker>()
                .setInitialDelay(nextChange(at?.lat, at?.lon, now) - now, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("widget-daylight", policy, request)
        }
    }
}

class DaylightWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        CarWidget.updateAll(applicationContext)
        return Result.success()
    }
}
