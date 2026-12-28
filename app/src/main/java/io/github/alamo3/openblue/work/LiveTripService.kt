package io.github.alamo3.openblue.work

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.alamo3.openblue.MainActivity
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.api.ChargerGrade
import io.github.alamo3.openblue.api.Conditions
import io.github.alamo3.openblue.api.GoogleTrip
import io.github.alamo3.openblue.api.Level
import io.github.alamo3.openblue.api.LiveTrack
import io.github.alamo3.openblue.api.LiveTrip
import io.github.alamo3.openblue.api.RouteCharger
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.Stay
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import io.github.alamo3.openblue.api.splice
import io.github.alamo3.openblue.api.usClient
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.CarStatus
import io.github.alamo3.openblue.ui.Finder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What a trip under way was planned from, so it can be planned again from where the car is. */
data class LiveInputs(
    val chargers: List<RouteCharger>, val heights: List<Pair<Double, Double>>, val choices: TripChoices,
    val packKwh: Double, val milesPerKwh: Double, val tempF: Double?, val weather: List<Conditions>, val stays: List<Stay>,
)

/** A better plan found on the way, waiting for the driver's yes. */
data class LiveSuggestion(val text: String, val plan: RoutePlan, val accept: String, val keep: String)

/** A trip being driven. */
data class LiveTripData(
    val plan: RoutePlan,
    val inputs: LiveInputs,
    val destination: String,
    val departs: Long,
    val mile: Double = 0.0,
    val offRoute: Double = 0.0,
    val soc: Double = plan.battery.firstOrNull()?.soc ?: 0.0,
    val positionAt: Long? = null,
    val carSoc: Int? = null,
    val carAt: Long? = null,
    val carMile: Double? = null,
    val nextCheck: Long? = null,
    /** The battery so far: from the car's reports, and estimates in between. */
    val trail: List<Level> = emptyList(),
    val suggestion: LiveSuggestion? = null,
    /** Stops already warned about, by charger. */
    val warned: Set<String> = emptySet(),
    val warmNow: String? = null,
    val arrived: Boolean = false,
    /** Whether the phone's position is being followed in the background. */
    val tracking: Boolean = false,
)

/** The trip under way, shared by the service, the screen and the notification. */
object LiveTripState {
    private val state = MutableStateFlow<LiveTripData?>(null)
    val trip: StateFlow<LiveTripData?> = state.asStateFlow()

    /**
     * Starts following the trip. The background service needs the location permission (a
     * foreground service that can't start would stop the app), so without it the trip is only
     * followed while its screen is open.
     */
    fun start(context: Context, data: LiveTripData) {
        state.value = data
        if (!Finder.allowed(context)) return
        runCatching { ContextCompat.startForegroundService(context, Intent(context, LiveTripService::class.java)) }
            .onFailure { state.update { it?.copy(tracking = false) } }
    }

    /** A position from the trip screen, when the service isn't following the phone. */
    fun position(lat: Double, lon: Double) {
        val t = state.value ?: return
        if (t.tracking) return
        val (mile, off) = LiveTrack(t.plan.road).locate(lat, lon, t.mile)
        val at = if (off > 3) t.mile else maxOf(mile, t.mile)
        state.update { it?.copy(mile = at, offRoute = off, positionAt = System.currentTimeMillis(), soc = LiveTrip.estimate(it.plan, at, it.carSoc, it.carMile)) }
    }

    fun end(context: Context) {
        state.value = null
        runCatching { context.stopService(Intent(context, LiveTripService::class.java)) }
        NotificationManagerCompat.from(context).cancel(LiveTripService.ID)
    }

    fun update(change: (LiveTripData) -> LiveTripData) = state.update { it?.let(change) }

    /** Takes the suggested plan. */
    fun accept() = state.update { t -> t?.suggestion?.let { s -> t.copy(plan = s.plan, suggestion = null) } ?: t }
    fun dismiss() = state.update { it?.copy(suggestion = null) }
}

/**
 * Follows the phone along the planned route while the trip is driven, reads the car's last report
 * now and then (the copy Hyundai keeps, so the car isn't woken), plans again when the battery is
 * 5% off the plan or the next stop's plugs change, and keeps a notification up to date.
 */
class LiveTripService : Service() {
    companion object {
        const val ID = 7101
        private const val CAR_EVERY_MS = 10 * 60_000L
        private const val STOP_CHECK_MS = 15 * 60_000L
        private const val REPLAN_EVERY_MS = 10 * 60_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var jobs: List<Job> = emptyList()
    private var track: LiveTrack? = null
    private var lastNotice = 0L
    private var lastReplan = 0L
    private var lastStopCheck = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val trip = LiveTripState.trip.value ?: run { stopSelf(); return START_NOT_STICKY }
        val gps = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val started = runCatching {
            Notifier.createChannels(this)
            ServiceCompat.startForeground(
                this, ID, notification(trip),
                if (Build.VERSION.SDK_INT >= 29 && gps) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        }.isSuccess
        if (!started) {
            // Without the location permission there's nothing to follow in the background.
            LiveTripState.update { it.copy(tracking = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        LiveTripState.update { it.copy(tracking = gps) }
        if (jobs.isEmpty()) {
            track = LiveTrack(trip.plan.road)
            jobs = listOf(
                scope.launch { if (gps) Finder.location(this@LiveTripService).collect { onPosition(it.latitude, it.longitude) } },
                scope.launch { carLoop() },
            )
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun carLoop() {
        while (scope.isActive) {
            readCar()
            LiveTripState.update { it.copy(nextCheck = System.currentTimeMillis() + CAR_EVERY_MS) }
            delay(CAR_EVERY_MS)
        }
    }

    /** The car's last report, as Hyundai has it: reading it doesn't wake the car. */
    private suspend fun readCar() {
        val store = SecureStore(applicationContext)
        val v = store.vehicle ?: return
        if (!store.brand.isUsa || store.username == null) return
        val raw = runCatching { withContext(Dispatchers.IO) { usClient(store).cachedStatus(v.id) } }.getOrNull() ?: return
        val st = runCatching { CarStatus.from(raw, emptyList()) }.getOrNull() ?: return
        val soc = st.battery ?: return
        val at = st.updatedAt?.time ?: return
        val trip = LiveTripState.trip.value ?: return
        // Only reports made since setting off say anything about the trip.
        if (at < trip.departs - 5 * 60_000 || (trip.carAt != null && at <= trip.carAt)) return
        LiveTripState.update { it.copy(carSoc = soc, carAt = at, carMile = it.mile, trail = it.trail + Level(it.mile, soc.toDouble())) }
        refresh()
    }

    private fun onPosition(lat: Double, lon: Double) {
        val t = track ?: return
        val trip = LiveTripState.trip.value ?: return
        val (mile, off) = t.locate(lat, lon, trip.mile)
        // Far off the route the milepost means little; keep the last one.
        val at = if (off > 3) trip.mile else maxOf(mile, trip.mile)
        LiveTripState.update { it.copy(mile = at, offRoute = off, positionAt = System.currentTimeMillis()) }
        refresh()
    }

    /** Works out the battery now, warns about warming the battery, plans again when needed, and updates the notification. */
    private fun refresh() {
        val trip = LiveTripState.trip.value ?: return
        val plan = trip.plan
        val now = System.currentTimeMillis()
        val soc = LiveTrip.estimate(plan, trip.mile, trip.carSoc, trip.carMile)
        val arrived = plan.road.miles - trip.mile < 0.5
        LiveTripState.update { it.copy(soc = soc, arrived = arrived) }

        val next = LiveTrip.nextStop(plan, trip.mile)?.let { plan.stops[it] }
        if (next != null) {
            val minutes = (next.charger.mile - trip.mile) / plan.road.miles * plan.minutes
            val id = next.charger.station.id
            if (minutes <= 30) {
                LiveTripState.update { it.copy(warmNow = id) }
                if (id !in trip.warned) {
                    WarmUpReminder.post(applicationContext, id, next.charger.station.name)
                    LiveTripState.update { it.copy(warned = it.warned + id) }
                }
            } else if (trip.warmNow != null) {
                LiveTripState.update { it.copy(warmNow = null) }
            }
            if (now - lastStopCheck > STOP_CHECK_MS && next.charger.mile - trip.mile < 80) {
                lastStopCheck = now
                scope.launch { checkStop(next.charger) }
            }
        }
        if (trip.suggestion == null && now - lastReplan > REPLAN_EVERY_MS && trip.carSoc != null && LiveTrip.offPlan(plan, trip.mile, soc)) {
            lastReplan = now
            scope.launch { replan(soc, null) }
        }
        if (now - lastNotice > 15_000 || arrived) {
            lastNotice = now
            LiveTripState.trip.value?.let { t ->
                @Suppress("MissingPermission")
                runCatching { NotificationManagerCompat.from(this).notify(ID, notification(t)) }
            }
        }
    }

    /** Asks Google for the next stop's plugs; if it has got worse, offers a plan without it. */
    private suspend fun checkStop(stop: RouteCharger) {
        val store = SecureStore(applicationContext)
        val key = store.activeGoogleKey ?: return
        val now = System.currentTimeMillis()
        val found = runCatching { GoogleTrip(key, GoogleTrip.identity(applicationContext)).nearby(stop.station.lat, stop.station.lon) }.getOrNull() ?: return
        val fresh = found.firstOrNull { it.id == stop.station.id } ?: return
        val trip = LiveTripState.trip.value ?: return
        val past = trip.inputs.chargers.firstOrNull { it.station.id == stop.station.id }?.grade
        val grade = ChargerGrade.of(fresh, emptyList(), now)
        val worse = fresh.outOfService > stop.station.outOfService || (grade.score < 70 && (past?.score ?: 100) >= 70)
        if (!worse) return
        val what = fresh.total?.let { "${fresh.outOfService} of $it plugs out of service" } ?: "a lower grade"
        replan(trip.soc, stop.station.id, "${stop.station.name} now shows $what.")
    }

    /** Plans the rest of the trip from where the car is now, leaving out the charger [avoid]. */
    private suspend fun replan(soc: Double, avoid: String?, why: String? = null) {
        val trip = LiveTripState.trip.value ?: return
        val i = trip.inputs
        val mile = trip.mile
        val made = withContext(Dispatchers.Default) {
            runCatching {
                TripMath.plan(
                    LiveTrip.remainder(trip.plan.road, mile), LiveTrip.shiftHeights(i.heights, mile),
                    LiveTrip.shift(i.chargers.filter { it.station.id != avoid }, mile), soc.roundToInt().coerceIn(1, 100), i.choices,
                    i.packKwh, i.milesPerKwh, i.tempF, LiveTrip.shiftWeather(i.weather, mile), stays = LiveTrip.shiftStays(i.stays, mile),
                )
            }.getOrNull()
        } ?: return
        if (made.problem != null && trip.plan.problem == null) return
        val whole = LiveTrip.splice(trip.plan, made, mile)
        val before = LiveTrip.stopsAfter(trip.plan, mile)
        val after = LiveTrip.stopsAfter(whole, mile)
        val changed = before.map { it.charger.station.id } != after.map { it.charger.station.id }
        if (!changed && kotlin.math.abs(whole.arrive - trip.plan.arrive) < 3) return
        val extra = TripMath.stopMinutes(made) - before.sumOf { it.minutes + 5 + TripMath.detourMinutes(it) }
        val first = after.firstOrNull()
        val text = buildString {
            if (why != null) append("$why ")
            else append("You're ${if (soc > LiveTrip.plannedAt(trip.plan, mile)) "ahead of" else "behind"} the plan, at ${soc.roundToInt()}%. ")
            if (changed && first != null) append("Charging at ${first.charger.station.name} instead ${if (extra > 1) "adds about $extra min" else if (extra < -1) "saves about ${-extra} min" else "takes about the same time"}.")
            else if (changed) append("You can now skip the remaining charging stops.")
            else append("You'd arrive with about ${whole.arrive}%.")
        }
        LiveTripState.update { it.copy(suggestion = LiveSuggestion(text, whole, if (changed) "Switch stop" else "Use new plan", "Keep plan")) }
        runCatching {
            Notifier.post(applicationContext, Notifier.CHANNEL_ALERTS, ID + 1, "Your trip plan changed", text, open(applicationContext))
        }
    }

    private fun open(context: Context) = PendingIntent.getActivity(
        context, ID, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_TRIP, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** "Electrify America in 38 mi · arrive 16%", with the trip's progress and the arrival time. */
    private fun notification(t: LiveTripData): Notification {
        val plan = t.plan
        val next = LiveTrip.nextStop(plan, t.mile)?.let { plan.stops[it] }
        val miles = runCatching { io.github.alamo3.openblue.ui.Units.of(SecureStore(applicationContext)).miles }.getOrDefault(true)
        fun far(mi: Double) = if (miles) "${mi.roundToInt()} mi" else "${(mi * 1.609344).roundToInt()} km"
        val title = if (t.arrived) "You've arrived at ${t.destination}" else if (next != null) {
            val arrive = LiveTrip.arriveAt(plan, t.mile, t.soc, next.charger.mile).roundToInt()
            "${next.charger.station.name} in ${far(next.charger.mile - t.mile)} · arrive $arrive%"
        } else {
            "${t.destination} in ${far(plan.road.miles - t.mile)} · arrive ${LiveTrip.arriveAt(plan, t.mile, t.soc, plan.road.miles).roundToInt()}%"
        }
        val left = (plan.road.miles - t.mile) / plan.road.miles * plan.minutes +
            LiveTrip.stopsAfter(plan, t.mile).sumOf { it.minutes + TripMath.detourMinutes(it) }
        val eta = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(System.currentTimeMillis() + (left * 60_000).toLong()))
        val text = "${far(t.mile)} of ${far(plan.road.miles)} · ${t.destination} $eta"
        val progress = ((t.mile / plan.road.miles.coerceAtLeast(0.1)) * 100).roundToInt().coerceIn(0, 100)
        val n = NotificationCompat.Builder(this, Notifier.CHANNEL_CHARGING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open(this))
            .setOngoing(!t.arrived)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, false)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) runCatching { progressStyled(n, plan, progress) }.getOrDefault(n) else n
    }

    /** On Android 16 and later: the trip as a bar with a point at each charging stop. */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun progressStyled(n: Notification, plan: RoutePlan, progress: Int): Notification {
        val blue = 0xFF55B6EE.toInt()
        val style = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(blue)))
            .setProgress(progress)
            .setProgressTrackerIcon(Icon.createWithResource(this, R.drawable.ic_w_bolt))
            .setProgressPoints(
                plan.stops.map { s ->
                    Notification.ProgressStyle.Point((s.charger.mile / plan.road.miles * 100).roundToInt().coerceIn(1, 99)).setColor(0xFFFF7A4D.toInt())
                }.distinctBy { it.position },
            )
        return Notification.Builder.recoverBuilder(this, n).setStyle(style).build()
    }
}
