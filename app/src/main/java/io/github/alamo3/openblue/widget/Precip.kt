package io.github.alamo3.openblue.widget

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.api.WeatherClient
import io.github.alamo3.openblue.data.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** What's falling from the sky, as the widget animates it. */
enum class Precip(val label: String, val layout: Int) {
    RAIN("Rain", R.layout.wx_rain),
    SNOW("Snow", R.layout.wx_snow),
    SLEET("Sleet", R.layout.wx_sleet);

    companion object {
        /** From a WMO weather code; freezing rain and drizzle show as sleet. */
        fun of(code: Int?): Precip? = when (code) {
            51, 53, 55, 61, 63, 65, 80, 81, 82, 95, 96, 99 -> RAIN
            71, 73, 75, 77, 85, 86 -> SNOW
            56, 57, 66, 67 -> SLEET
            else -> null
        }
    }
}

/** While weather animations are on, checks the weather where the car is every half hour. */
class WeatherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = SecureStore(applicationContext)
        if (!store.weatherAnimations) return Result.success()
        val at = store.lastLocation ?: return Result.success()
        val weather = withContext(Dispatchers.IO) { runCatching { WeatherClient().current(at.lat, at.lon) }.getOrNull() }
            ?: return Result.success() // the next run tries again
        store.lastWeather = weather
        CarWidget.updateAll(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "widget-weather"

        /** Starts or stops the checks to match the setting; [now] also checks straight away. */
        fun sync(context: Context, store: SecureStore = SecureStore(context), now: Boolean = false) {
            runCatching {
                val work = WorkManager.getInstance(context)
                if (!store.weatherAnimations) {
                    work.cancelUniqueWork(NAME)
                    return
                }
                val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                work.enqueueUniquePeriodicWork(
                    NAME, ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<WeatherWorker>(30, TimeUnit.MINUTES).setConstraints(online).build(),
                )
                if (now) work.enqueueUniqueWork(
                    "$NAME-now", ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<WeatherWorker>().setConstraints(online).build(),
                )
            }
        }
    }
}
