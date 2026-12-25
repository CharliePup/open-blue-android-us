package io.github.alamo3.openblue.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.data.ServiceStore
import io.github.alamo3.openblue.ui.odometerMiles
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Once a day, says which services have come within 500 miles or 30 days. Uses the last status; no calls. */
class ServiceReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { ReportArchive.makeDue(applicationContext) }
        val records = ServiceStore(applicationContext)
        val data = records.load()
        val secure = SecureStore(applicationContext)
        if (secure.vehicle == null || secure.brand == io.github.alamo3.openblue.api.Brand.KIA_USA) return Result.success()
        val due = Maintenance.due(data, odometerMiles(secure), LocalDate.now())
        val fresh = Maintenance.reminders(data, due)
        if (fresh.isNotEmpty() && Notifier.allowed(applicationContext)) {
            Notifier.post(
                applicationContext, Notifier.CHANNEL_SERVICE, 6100,
                if (fresh.size == 1) "Service reminder" else "${fresh.size} services coming up",
                fresh.joinToString("\n") { it.second },
            )
            records.save(data.copy(notified = (data.notified + fresh.map { it.first }).takeLast(200)))
        }
        return Result.success()
    }

    companion object {
        fun sync(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "service-reminder", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ServiceReminderWorker>(1, TimeUnit.DAYS).setInitialDelay(1, TimeUnit.HOURS).build(),
            )
        }
    }
}
