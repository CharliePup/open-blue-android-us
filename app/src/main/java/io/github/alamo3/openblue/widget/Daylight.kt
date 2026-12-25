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

    /** The widget's sky: a warm morning and an amber evening while the sun is low, a clear blue midday, and night. */
    enum class Sky { MORNING, MIDDAY, EVENING, NIGHT }

    /** Below this height the sun is "low": the first and last couple of hours of the day, a little longer in winter. */
    private const val LOW_SUN_DEGREES = 15.0

    /** Without a location, day is 7 AM to 7 PM. */
    fun isDay(lat: Double?, lon: Double?, now: Long): Boolean {
        if (lat == null || lon == null) return Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY) in 7..18
        return elevation(lat, lon, now) > -0.833 // the top of the sun on the horizon
    }

    /**
     * The sky where the car is. Without a location: morning 7 to 10 AM, midday until 4 PM,
     * evening until 7 PM, night otherwise.
     */
    fun sky(lat: Double?, lon: Double?, now: Long): Sky {
        if (lat == null || lon == null) {
            return when (Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)) {
                in 7..9 -> Sky.MORNING
                in 10..15 -> Sky.MIDDAY
                in 16..18 -> Sky.EVENING
                else -> Sky.NIGHT
            }
        }
        val up = elevation(lat, lon, now)
        return when {
            up <= -0.833 -> Sky.NIGHT
            up >= LOW_SUN_DEGREES -> Sky.MIDDAY
            // Low sun: rising means morning, falling means evening.
            elevation(lat, lon, now + 10 * MINUTE) > up -> Sky.MORNING
            else -> Sky.EVENING
        }
    }

    /** The sun's height above the horizon in degrees, from a low-precision solar position good to a fraction of a degree. */
    fun elevation(lat: Double, lon: Double, now: Long): Double {
        val r = PI / 180
        val d = now / 86_400_000.0 - 10_957.5 // days since 2000-01-01 12:00 UTC
        val g = (357.529 + 0.98560028 * d) * r
        val l = (280.459 + 0.98564736 * d + 1.915 * sin(g) + 0.020 * sin(2 * g)) * r
        val e = (23.439 - 0.00000036 * d) * r
        val declination = asin(sin(e) * sin(l))
        val rightAscension = kotlin.math.atan2(cos(e) * sin(l), cos(l))
        val hourAngle = (280.46061837 + 360.98564736629 * d + lon) * r - rightAscension
        return asin(sin(lat * r) * sin(declination) + cos(lat * r) * cos(declination) * cos(hourAngle)) / r
    }

    /** The next time the sky changes (sunrise, the sun climbing or sinking past 15°, sunset), or a day from now. */
    fun nextSkyChange(lat: Double?, lon: Double?, now: Long): Long {
        val sky = sky(lat, lon, now)
        var t = now
        while (t < now + 24 * 60 * MINUTE) {
            t += MINUTE
            if (sky(lat, lon, t) != sky) return t
        }
        return t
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

    /** Redraws the widget at the next change of sky. */
    fun schedule(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        runCatching {
            val at = SecureStore(context).lastLocation
            val now = System.currentTimeMillis()
            val request = OneTimeWorkRequestBuilder<DaylightWorker>()
                .setInitialDelay(nextSkyChange(at?.lat, at?.lon, now) - now, TimeUnit.MILLISECONDS)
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
