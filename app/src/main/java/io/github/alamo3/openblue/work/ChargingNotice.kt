package io.github.alamo3.openblue.work

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.alamo3.openblue.CommandProgress
import io.github.alamo3.openblue.MainActivity
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.CarStatus
import io.github.alamo3.openblue.ui.finishTime
import io.github.alamo3.openblue.ui.powerText
import io.github.alamo3.openblue.widget.CarWidget
import io.github.alamo3.openblue.widget.WidgetAction
import io.github.alamo3.openblue.widget.WidgetData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
            val stopping = WidgetData.pendingAction(store) == CommandProgress.Action.CHARGE_STOP
            val text = if (stopping) "Stopping charging…" else listOfNotNull(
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
            // Only the USA client can stop a charge from the background.
            if (!stopping && store.brand == Brand.HYUNDAI_USA) {
                val stop = PendingIntent.getBroadcast(
                    context, 2, Intent(context, StopChargeReceiver::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                b.addAction(
                    // Asks a locked phone to be unlocked first.
                    NotificationCompat.Action.Builder(R.drawable.ic_notification, "Stop charging", stop)
                        .setAuthenticationRequired(true).build(),
                )
            }
            if (done != null && done > now) b.setWhen(done).setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter(done - now + 15 * 60_000)
            val limit = if ((st.chargeKw ?: 0.0) > 25) st.chargeLimitDc else st.chargeLimitAc
            val n = b.build()
            @Suppress("MissingPermission")
            nm.notify(ID, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) progressStyled(context, n, st.battery ?: 0, limit) else n)
        }
    }
}

/**
 * On Android 16 and later, the same notification with the new progress bar: green up to the charge
 * limit and grey beyond it, a mark at the limit, and a bolt that rides along at the battery level.
 */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
private fun progressStyled(context: Context, n: Notification, battery: Int, limit: Int?): Notification {
    val green = 0xFF34C77B.toInt()
    val rest = 0xFF5F6B76.toInt()
    val marked = limit != null && limit in 1..99
    val segments = if (marked) {
        listOf(Notification.ProgressStyle.Segment(limit!!).setColor(green), Notification.ProgressStyle.Segment(100 - limit).setColor(rest))
    } else {
        listOf(Notification.ProgressStyle.Segment(100).setColor(green))
    }
    val style = Notification.ProgressStyle()
        .setStyledByProgress(true)
        .setProgressSegments(segments)
        .setProgress(battery.coerceIn(0, 100))
        .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_w_bolt))
    if (marked) style.setProgressPoints(listOf(Notification.ProgressStyle.Point(limit!!).setColor(Color.WHITE)))
    return Notification.Builder.recoverBuilder(context, n).setStyle(style).build()
}

/** The notification's "Stop charging" button: sends the same command the widget would. */
class StopChargeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WidgetAction.send(context, WidgetAction.CHARGE_STOP)
        // Shows "Stopping charging…" here, on the widget and on the watch.
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                CarWidget.updateAll(context.applicationContext)
            } finally {
                done.finish()
            }
        }
    }
}
