package io.github.alamo3.openblue.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.alamo3.openblue.MainActivity
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.CarStatus
import io.github.alamo3.openblue.ui.finishTime
import io.github.alamo3.openblue.ui.powerText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.text.DateFormat

/**
 * A notification that stays while the car charges. The car is only heard from now and then, so
 * the countdown to the estimated finish keeps it moving in between.
 */
object ChargingNotice {
    private const val ID = 7001

    fun update(context: Context) {
        runCatching {
            val store = SecureStore(context)
            val nm = NotificationManagerCompat.from(context)
            val st = store.cachedStatus?.let { CarStatus.from(Json.parseToJsonElement(it).jsonObject, emptyList()) }
            val done = st?.let(::finishTime)?.time
            val now = System.currentTimeMillis()
            // An old report with no finish time, or one well past it, no longer says anything.
            val stale = st?.updatedAt == null || (done?.let { now > it + 15 * 60_000 } ?: (now - st.updatedAt.time > 12 * 3600_000L))
            if (!store.chargingNotice || st == null || !st.charging || stale || store.username == null || !Notifier.allowed(context)) {
                nm.cancel(ID)
                return
            }
            Notifier.createChannels(context)
            val name = store.vehicle?.nickname?.ifBlank { null } ?: "Your car"
            val time = DateFormat.getTimeInstance(DateFormat.SHORT)
            val text = listOfNotNull(
                st.chargeKw?.let(::powerText),
                done?.let { "done around ${time.format(it)}" },
                "as of ${time.format(st.updatedAt)}",
            ).joinToString(" · ")
            val open = PendingIntent.getActivity(
                context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val b = NotificationCompat.Builder(context, Notifier.CHANNEL_CHARGING)
                .setSmallIcon(R.drawable.ic_notification)
                .setLargeIcon(Notifier.carPicture(context))
                .setContentTitle("$name charging · ${st.battery ?: "–"}%")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, st.battery ?: 0, false)
            if (done != null && done > now) b.setWhen(done).setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter(done - now + 15 * 60_000)
            @Suppress("MissingPermission")
            nm.notify(ID, b.build())
        }
    }
}
