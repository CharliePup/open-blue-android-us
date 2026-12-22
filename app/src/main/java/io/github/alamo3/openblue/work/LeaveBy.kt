package io.github.alamo3.openblue.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.widget.CarWidget
import io.github.alamo3.openblue.widget.WidgetAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.ZonedDateTime

/** "Have the car ready by 7:30 on weekdays". Days are 0 = Sunday … 6 = Saturday; none = once. */
@Serializable
data class Departure(
    val id: Int,
    val on: Boolean = true,
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
    val hour: Int = 7,
    val minute: Int = 30,
    /** Minutes of climate before leaving. */
    val lead: Int = 15,
    /** Null = whatever climate was last started with. */
    val settings: ClimateSettings? = null,
    /** Don't start if the car's last known location isn't Home. */
    val onlyHome: Boolean = false,
) {
    /** When climate next starts, after [now]. */
    fun nextStart(now: ZonedDateTime): ZonedDateTime? {
        if (!on) return null
        for (d in 0L..8L) {
            val leave = now.toLocalDate().plusDays(d).atTime(hour, minute).atZone(now.zone)
            if (days.isNotEmpty() && leave.dayOfWeek.value % 7 !in days) continue
            val start = leave.minusMinutes(lead.toLong())
            if (start.isAfter(now)) return start
        }
        return null
    }
}

/**
 * Starts climate ahead of each [Departure]. The phone does this itself (Hyundai's US schedules
 * aren't available to us), so it has to be on and online at the time; the app needn't be open.
 */
object LeaveBy {
    const val EXTRA_ID = "id"
    const val EXTRA_AT = "at"
    /** Too late to be useful: the phone was off or asleep past the time. */
    private const val LATE_MS = 15 * 60_000L

    private fun intent(context: Context, id: Int, at: Long): PendingIntent = PendingIntent.getBroadcast(
        context, id, Intent(context, LeaveByReceiver::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_AT, at),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun cancel(context: Context, id: Int) =
        context.getSystemService(AlarmManager::class.java).cancel(intent(context, id, 0))

    fun schedule(context: Context, store: SecureStore = SecureStore(context)) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = ZonedDateTime.now()
        for (d in store.departures) {
            val at = d.nextStart(now)?.toInstant()?.toEpochMilli()
            if (at == null || store.username == null) {
                cancel(context, d.id)
                continue
            }
            val pi = intent(context, d.id, at)
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    suspend fun fire(context: Context, id: Int, at: Long) {
        val store = SecureStore(context)
        val d = store.departures.firstOrNull { it.id == id && it.on } ?: return
        // A one-off is done once its time has come.
        if (d.days.isEmpty()) store.departures = store.departures.map { if (it.id == id) it.copy(on = false) else it }
        schedule(context, store)
        if (store.vehicle == null || store.username == null) return
        if (System.currentTimeMillis() - at > LATE_MS) return
        if (d.onlyHome && store.carAtHome == false) {
            Notifier.post(context, Notifier.CHANNEL_COMMANDS, 6000 + id, "Climate not started", "Your car wasn't at Home when it last reported.")
            return
        }
        // Run at least until it's time to go.
        val settings = d.settings ?: store.lastClimate ?: ClimateSettings()
        WidgetAction.send(
            context, WidgetAction.CLIMATE_START,
            Json.encodeToString(settings.copy(durationMin = maxOf(settings.durationMin, d.lead).coerceAtMost(30))),
        )
        CarWidget.updateAll(context)
    }
}

/** The alarm itself, and everything that wipes or shifts alarms: a restart, an update, a clock change. */
class LeaveByReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.hasExtra(LeaveBy.EXTRA_ID)) LeaveBy.fire(app, intent.getIntExtra(LeaveBy.EXTRA_ID, 0), intent.getLongExtra(LeaveBy.EXTRA_AT, 0))
                else LeaveBy.schedule(app)
            } finally {
                done.finish()
            }
        }
    }
}
