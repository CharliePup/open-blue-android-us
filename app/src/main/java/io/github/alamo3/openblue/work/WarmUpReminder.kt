package io.github.alamo3.openblue.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * "Warm the battery now": half an hour before a planned fast-charging stop. US accounts can't
 * start battery conditioning from the app, so this tells the driver how to have the car do it:
 * the car warms the battery itself when a DC charger is its navigation destination or a waypoint,
 * or with Battery Conditioning in its EV settings.
 */
class WarmUpReminder(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val name = inputData.getString(KEY_NAME) ?: return Result.success()
        post(applicationContext, inputData.getString(KEY_ID).orEmpty(), name)
        return Result.success()
    }

    companion object {
        /** How long before the stop the battery should start warming. */
        const val LEAD_MS = 30 * 60_000L
        private const val KEY_ID = "id"
        private const val KEY_NAME = "name"

        private fun work(id: String) = "warmup-" + id.filter { it.isLetterOrDigit() }.take(60)

        /** The reminder for the stop at [name], due to be reached at [arriveAt]. */
        fun schedule(context: Context, id: String, name: String, arriveAt: Long) {
            val delay = (arriveAt - LEAD_MS - System.currentTimeMillis()).coerceAtLeast(0)
            val request = OneTimeWorkRequestBuilder<WarmUpReminder>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_ID to id, KEY_NAME to name))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(work(id), ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context, id: String) {
            WorkManager.getInstance(context).cancelUniqueWork(work(id))
        }

        fun post(context: Context, id: String, name: String) {
            Notifier.post(
                context, Notifier.CHANNEL_ALERTS, 6400 + (id.hashCode() and 0xff), "Warm the battery for $name",
                "About 30 minutes to go. Set this charger as the car's navigation destination, or turn on Battery Conditioning in the car's EV settings, so it charges at full speed.",
            )
        }
    }
}
