package io.github.alamo3.openblue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.alamo3.openblue.api.AfdcClient
import io.github.alamo3.openblue.api.ApiException
import io.github.alamo3.openblue.api.Eatery
import io.github.alamo3.openblue.api.FoodMath
import io.github.alamo3.openblue.api.GoogleTrip
import io.github.alamo3.openblue.api.Road
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.Station
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripLoad
import io.github.alamo3.openblue.api.TripWeather
import io.github.alamo3.openblue.api.TripMath
import io.github.alamo3.openblue.api.TripServices
import io.github.alamo3.openblue.data.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** How long a fetched route, with its traffic, is reused. */
private const val ROUTE_FRESH_MS = 10 * 60_000L

/** The US trip planner's state: what was asked, the choices that are remembered, and the plan. */
class TripModel(
    private val store: SecureStore,
    private val scope: CoroutineScope,
    /** This app's name and signature, sent so the Google key can be limited to it. */
    val identity: GoogleTrip.AppIdentity? = null,
) {
    var hasGoogleKey by mutableStateOf(store.googleKey != null)
        private set
    var useGoogle by mutableStateOf(store.useGoogle)
        private set
    /** A key is saved and the driver wants it used. */
    val usingGoogle: Boolean get() = hasGoogleKey && useGoogle
    /** The key itself, for Google's map. */
    val googleKey: String? get() = if (usingGoogle) store.googleKey else null

    fun changeUseGoogle(on: Boolean) {
        store.useGoogle = on
        useGoogle = on
        suggestions = emptyList()
        suggestionError = null
        session = null
        fetched = null
        preview = null
        edit()
    }

    /** Whether the plan on screen came from Google. */
    var fromGoogle by mutableStateOf(false)
        private set

    fun saveGoogleKey(key: String?) {
        store.googleKey = key
        hasGoogleKey = store.googleKey != null
        fetched = null
        preview = null
        edit()
    }
    /** A null start means wherever the phone is now. */
    var start by mutableStateOf<MainViewModel.Place?>(null)
    var destination by mutableStateOf<MainViewModel.Place?>(null)

    /** A stop on the way, and whether the night is spent there, charging. */
    data class Via(val place: MainViewModel.Place, val overnight: Boolean = false, val chargeTo: Int = 90)
    var via by mutableStateOf<List<Via>>(emptyList())

    fun removeVia(index: Int) { via = via.filterIndexed { i, _ -> i != index } }
    fun setOvernight(index: Int, on: Boolean) { via = via.mapIndexed { i, v -> if (i == index) v.copy(overnight = on) else v } }
    /** The phone's (or else the car's) position, and which of the two it is. */
    var here by mutableStateOf<Pair<Double, Double>?>(null)
    var hereIsCar by mutableStateOf(false)
    /** Charge to leave with when typed over; null follows the car. */
    var startSoc by mutableStateOf<Int?>(null)

    /** Whether the charging options, the step after picking the places, are on screen. */
    var choosing by mutableStateOf(false)

    /** The route shown under the start and destination, before any charging is planned. */
    var preview by mutableStateOf<Road?>(null)
        private set
    var previewError by mutableStateOf<String?>(null)
        private set
    private var previewJob: Job? = null
    /** The last route fetched, so planning straight after doesn't ask for it twice. */
    private var fetched: Triple<String, Long, Road>? = null

    /** To about a hundred metres, so a wandering position doesn't count as a new trip. */
    private fun routeKey(a: Pair<Double, Double>, b: Pair<Double, Double>) =
        "%.3f,%.3f,%.3f,%.3f,%b".format(java.util.Locale.US, a.first, a.second, b.first, b.second, store.activeGoogleKey != null) +
            via.joinToString("") { ";%.3f,%.3f".format(java.util.Locale.US, it.place.lat, it.place.lon) }

    private suspend fun route(a: Pair<Double, Double>, b: Pair<Double, Double>): Road {
        val key = routeKey(a, b)
        fetched?.let { (k, at, road) -> if (k == key && System.currentTimeMillis() - at < ROUTE_FRESH_MS) return road }
        val points = via.map { it.place.lat to it.place.lon }
        val road = store.activeGoogleKey?.let { GoogleTrip(it, identity) }?.road(a, b, points) ?: TripServices().road(a, b, points)
        fetched = Triple(key, System.currentTimeMillis(), road)
        return road
    }

    /** Where the trip starts, or null until the phone is found. */
    val origin: Pair<Double, Double>? get() = start?.let { it.lat to it.lon } ?: here

    /** What the preview depends on; it changes when the map should ask for a new route. */
    val previewKey: String?
        get() {
            val a = origin ?: return null
            val b = destination ?: return null
            return routeKey(a, b.lat to b.lon)
        }

    fun showPreview() {
        previewJob?.cancel()
        previewError = null
        val a = origin
        val b = destination
        if (a == null || b == null) {
            preview = null
            return
        }
        previewJob = scope.launch {
            preview = try {
                route(a, b.lat to b.lon)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                previewError = e.message
                null
            } catch (e: Exception) {
                previewError = "Couldn't get the route. Check your connection."
                null
            }
        }
    }

    var choices by mutableStateOf(
        TripChoices(
            store.tripReserve, store.tripTo80, store.tripMinKw, store.tripSkip, store.tripBackup, store.tripBackupSaves, store.tripFoodFirst, store.tripFoodExtra,
            speedOver = store.tripSpeedOver,
            reliableFirst = store.tripReliableFirst,
            load = TripLoad.entries.firstOrNull { it.name == store.tripLoad } ?: TripLoad.NORMAL,
        ),
    )
        private set

    var favorites by mutableStateOf(store.tripFavorites)
        private set
    /** Whether the list of favorites is on screen. */
    var editingFavorites by mutableStateOf(false)

    fun addFavorite(name: String) {
        val clean = name.replace('\n', ' ').trim().take(40)
        if (clean.isEmpty() || favorites.any { it.equals(clean, ignoreCase = true) }) return
        favorites = favorites + clean
        store.tripFavorites = favorites
    }

    /** What's offered for the favorite being typed. */
    var favoriteSuggestions by mutableStateOf<List<String>>(emptyList())
        private set
    /** Whether any of those came from Google, which has to be said. */
    var favoriteFromGoogle by mutableStateOf(false)
        private set
    private var favoriteTyping: Job? = null

    /** Known chains at once; other restaurants from a search once typing pauses. */
    fun suggestFavorite(query: String) {
        favoriteTyping?.cancel()
        val asked = query.trim()
        fun fresh(names: List<String>) = names
            .distinctBy { it.lowercase().filter(Char::isLetterOrDigit) }
            .filterNot { n -> favorites.any { it.equals(n, ignoreCase = true) } }
            .take(5)
        val known = FoodMath.chains(asked)
        favoriteSuggestions = fresh(known)
        favoriteFromGoogle = false
        // A short list of known chains is enough; don't spend a search on it.
        if (asked.length < 3 || known.size >= 3) return
        favoriteTyping = scope.launch {
            delay(400)
            val key = store.activeGoogleKey
            val google = key?.let { attempt { GoogleTrip(it, identity).restaurantNames(asked, here) } }
            val found = google ?: attempt { TripServices().restaurantNames(asked, here) }.orEmpty()
            favoriteSuggestions = fresh(known + found)
            favoriteFromGoogle = google != null && favoriteSuggestions.any { it !in known }
        }
    }

    fun removeFavorite(name: String) {
        favorites = favorites - name
        store.tripFavorites = favorites
    }

    /** When to leave, if not now. */
    var departAt by mutableStateOf<Long?>(null)
    /** When to be there by, in place of a leave time; the plan then works out when to leave. */
    var arriveBy by mutableStateOf<Long?>(null)
    /** Charge levels chosen by hand for particular stops of the plan on screen. */
    var leaves by mutableStateOf<Map<Int, Int>>(emptyMap())
        private set
    /** Stops (by charger) with a battery warm-up reminder set. */
    var reminders by mutableStateOf<Set<String>>(emptySet())
        private set

    /** What the plan on screen was made from, so a stop's charge can change without asking the services again. */
    private data class Inputs(
        val road: Road, val heights: List<Pair<Double, Double>>, val chargers: List<io.github.alamo3.openblue.api.RouteCharger>,
        val startCharge: Int, val choices: TripChoices, val packKwh: Double, val milesPerKwh: Double,
        val tempF: Double?, val weather: List<io.github.alamo3.openblue.api.Conditions>,
        val stays: List<io.github.alamo3.openblue.api.Stay>,
    )
    private var inputs: Inputs? = null

    /** The plans offered side by side: the planner's own first, then fewer stops and one network. */
    data class Option(val label: String, val choices: TripChoices, val plan: RoutePlan, val saves: Double? = null)

    /** What each charger is likely to cost, from the driver's own log, the station and its network. */
    var priceOf: (Station) -> io.github.alamo3.openblue.api.ChargePrice = { io.github.alamo3.openblue.api.ChargePrice.of(it, emptyList(), null) }
        private set
    var options by mutableStateOf<List<Option>>(emptyList())
        private set
    var chosen by mutableStateOf(0)
        private set
    /** Looks up food near a charger for the plan on screen. */
    private var eatsFor: (suspend (Station) -> List<io.github.alamo3.openblue.api.Food>)? = null

    /** Starts following the plan on screen as it's driven. */
    fun startTrip(context: android.content.Context) {
        val p = plan ?: return
        val i = inputs ?: return
        val to = destination ?: return
        val now = System.currentTimeMillis()
        io.github.alamo3.openblue.work.LiveTripState.start(
            context,
            io.github.alamo3.openblue.work.LiveTripData(
                plan = p,
                inputs = io.github.alamo3.openblue.work.LiveInputs(i.chargers, i.heights, i.choices, i.packKwh, i.milesPerKwh, i.tempF, i.weather, i.stays),
                destination = to.name,
                departs = minOf(now, departs.takeIf { it > now - 3 * 3600_000L } ?: now),
                trail = listOf(io.github.alamo3.openblue.api.Level(0.0, p.battery.firstOrNull()?.soc ?: 0.0)),
            ),
        )
    }

    /** Shows option [index], looking up food near any stop it hasn't been looked up for. */
    fun choose(index: Int) {
        val o = options.getOrNull(index) ?: return
        chosen = index
        leaves = emptyMap()
        inputs = inputs?.copy(choices = o.choices)
        plan = o.plan
        val eats = eatsFor ?: return
        val missing = o.plan.stops.map { it.charger.station }.filter { it.id !in o.plan.food }
        if (missing.isEmpty()) return
        scope.launch {
            val found = missing.mapNotNull { st -> attempt { eats(st) }?.let { st.id to it } }.toMap()
            val withFood = o.plan.copy(food = o.plan.food + found)
            options = options.mapIndexed { i, x -> if (i == index) x.copy(plan = withFood) else x }
            if (chosen == index) plan = withFood
        }
    }

    /** Plans again with stop [index] charged to [level] percent, or back to the planner's own choice with null. */
    fun chargeTo(index: Int, level: Int?) {
        val i = inputs ?: return
        val old = plan ?: return
        leaves = (if (level == null) leaves - index else leaves + (index to level)).filterKeys { it <= index }
        val made = TripMath.plan(i.road, i.heights, i.chargers, i.startCharge, i.choices, i.packKwh, i.milesPerKwh, i.tempF, i.weather, leaves, i.stays)
        plan = made.copy(food = old.food.filterKeys { id -> made.stops.any { it.charger.station.id == id } })
        options = options.mapIndexed { k, o -> if (k == chosen) o.copy(plan = plan!!) else o }
        arriveBy?.let { departs = it - (totalMinutes(made) * 60_000).toLong() }
    }

    /** One thing that happens on the way, with minutes from leaving to getting there and to setting off again. */
    data class Event(val mile: Double, val arrive: Double, val leave: Double, val stop: Int? = null, val night: Int? = null, val via: Int? = null)

    /**
     * Charging stops, nights and the other stops on the way, in order, with their times. A night
     * ends at 8 in the morning (the next day's, unless the car gets in after midnight).
     */
    fun timeline(p: RoutePlan, leaving: Long = departs): List<Event> {
        val viaMiles = p.road.waypointMiles
        val nightAt = p.overnights.map { it.stay.mile }
        val raw = p.stops.mapIndexed { i, s -> Event(s.charger.mile, 0.0, 0.0, stop = i) } +
            p.overnights.mapIndexed { i, o -> Event(o.stay.mile, 0.0, 0.0, night = i) } +
            viaMiles.mapIndexedNotNull { i, m -> if (nightAt.any { kotlin.math.abs(it - m) < 0.01 }) null else Event(m, 0.0, 0.0, via = i) }
        var extra = 0.0
        return raw.sortedBy { it.mile }.map { e ->
            val drive = p.minutes * e.mile / p.road.miles.coerceAtLeast(0.1)
            val stop = e.stop?.let { p.stops[it] }
            if (stop != null) extra += TripMath.detourMinutes(stop)
            val arrive = drive + extra
            val stay = when {
                stop != null -> stop.minutes.toDouble()
                e.night != null -> restMinutes(leaving + (arrive * 60_000).toLong())
                else -> 0.0
            }
            extra += stay
            e.copy(arrive = arrive, leave = arrive + stay)
        }
    }

    /** Minutes from getting in at [at] to 8 the next morning. */
    private fun restMinutes(at: Long): Double {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
        val morning = (c.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 8); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0)
            if (c.get(java.util.Calendar.HOUR_OF_DAY) >= 4) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return ((morning.timeInMillis - at) / 60_000.0).coerceAtLeast(6 * 60.0)
    }

    /** Driving, detours, charging and nights, in minutes. */
    fun totalMinutes(p: RoutePlan, leaving: Long = departs): Double {
        val events = timeline(p, leaving)
        val tail = p.minutes * (1 - (events.lastOrNull()?.mile ?: 0.0) / p.road.miles.coerceAtLeast(0.1))
        return (events.lastOrNull()?.leave ?: 0.0) + tail
    }

    /** Minutes from leaving to getting to stop [index]. */
    fun minutesTo(p: RoutePlan, index: Int): Double = timeline(p).firstOrNull { it.stop == index }?.arrive ?: 0.0

    /** Sets or clears the warm-up reminder for stop [index], 30 minutes before the planned arrival. */
    fun remind(context: android.content.Context, index: Int, on: Boolean) {
        val p = plan ?: return
        val s = p.stops.getOrNull(index) ?: return
        val id = s.charger.station.id
        if (on) {
            val at = departs + (minutesTo(p, index) * 60_000).toLong()
            io.github.alamo3.openblue.work.WarmUpReminder.schedule(context, id, s.charger.station.name, at)
            reminders = reminders + id
        } else {
            io.github.alamo3.openblue.work.WarmUpReminder.cancel(context, id)
            reminders = reminders - id
        }
    }
    /** When the plan on screen sets off. */
    var departs by mutableStateOf(0L)
        private set
    /** Why the food couldn't be looked up, if it couldn't. */
    var foodError by mutableStateOf<String?>(null)
        private set
    /** What Google listed near each charger, so planning again doesn't ask twice. Never saved. */
    private val eateries = HashMap<String, List<Eatery>>()
    var plan by mutableStateOf<RoutePlan?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Networks met on the last search, so the filter can offer ones beyond the usual list. */
    var seenNetworks by mutableStateOf<List<String>>(emptyList())
        private set
    /** True when the plan was made without a charger key. */
    var noKey by mutableStateOf(false)
        private set
    var from: Pair<Double, Double>? = null
        private set
    private var job: Job? = null

    /** What's offered for the address being typed. */
    var suggestions by mutableStateOf<List<MainViewModel.Place>>(emptyList())
        private set
    private var typing: Job? = null

    /** Looks for matches once typing pauses; fewer than three letters offers nothing. */
    fun suggest(query: String) {
        typing?.cancel()
        val asked = query.trim()
        if (asked.length < 3) {
            suggestions = emptyList()
            return
        }
        typing = scope.launch {
            delay(400)
            val key = store.activeGoogleKey
            if (key != null) {
                try {
                    val token = session ?: java.util.UUID.randomUUID().toString().also { session = it }
                    suggestions = GoogleTrip(key, identity).suggest(asked, here, token)
                        .map { MainViewModel.Place(it.name, it.detail, Double.NaN, Double.NaN, it.placeId, asked) }
                    suggestionError = null
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Say why, and carry on with the free suggestions.
                    suggestionError = (e as? ApiException)?.message
                }
            }
            val found = attempt { TripServices().suggest(asked, here) }.orEmpty()
            suggestions = found.map { MainViewModel.Place(it.name, it.detail, it.lat, it.lon) }
        }
    }

    private var session: String? = null
    var suggestionError by mutableStateOf<String?>(null)
        private set

    /** Makes [p] the start or destination, first asking Google where it is if need be. */
    fun choose(p: MainViewModel.Place, isStart: Boolean) = choose(p) { if (isStart) start = it else destination = it }

    /** Makes [p] stop [index] on the way; an index past the end adds it. */
    fun chooseVia(p: MainViewModel.Place, index: Int) = choose(p) { place ->
        via = if (index < via.size) via.mapIndexed { i, v -> if (i == index) v.copy(place = place) else v } else via + Via(place)
    }

    private fun choose(p: MainViewModel.Place, set: (MainViewModel.Place) -> Unit) {
        suggestions = emptyList()
        val id = p.placeId
        val key = store.activeGoogleKey
        if (!p.lat.isNaN()) return set(p)
        if (id == null || key == null) {
            error = "Add your Google key again to use that place."
            return
        }
        val token = session
        session = null
        error = null
        scope.launch {
            try {
                val at = GoogleTrip(key, identity).locate(id, token)
                set(p.copy(lat = at.first, lon = at.second))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                error = e.message
            } catch (e: Exception) {
                error = "Couldn't reach Google. Check your connection and try again."
            }
        }
    }

    fun change(next: TripChoices) {
        choices = next
        store.tripReserve = next.reserve
        store.tripTo80 = next.to80
        store.tripMinKw = next.minKw
        store.tripSkip = next.skip
        store.tripBackup = next.backup
        store.tripBackupSaves = next.backupSaves
        store.tripFoodFirst = next.foodFirst
        store.tripFoodExtra = next.foodExtra
        store.tripSpeedOver = next.speedOver
        store.tripLoad = next.load.name
        store.tripReliableFirst = next.reliableFirst
    }

    fun swap() {
        val a = start ?: here?.let { MainViewModel.Place(if (hereIsCar) "Where the car is" else "Where you were", null, it.first, it.second) }
        val b = destination
        if (a == null || b == null) return
        start = b
        destination = a
        via = via.reversed()
    }

    fun edit() {
        job?.cancel()
        leaves = emptyMap()
        options = emptyList()
        chosen = 0
        plan = null
        error = null
        loading = false
    }

    fun make(startCharge: Int, packKwh: Double, milesPerKwh: Double) {
        val to = destination ?: return
        val origin = start?.let { it.lat to it.lon } ?: here
        if (origin == null) {
            error = "Waiting for your location. Allow location, or type a starting point."
            return
        }
        job?.cancel()
        loading = true
        error = null
        val asked = choices
        job = scope.launch {
            try {
                val services = TripServices()
                val google = store.activeGoogleKey?.let { GoogleTrip(it, identity) }
                val road = route(origin, to.lat to to.lon)
                if (road.miles < 0.2) throw ApiException(null, "Start and destination are the same place.")
                if (road.miles > 3000) throw ApiException(null, "That's too far to plan in one go. Try it in two parts.")
                val marks = TripMath.sample(road, 100)
                val heights = attempt { services.heights(marks.map { it.second }) }
                    ?.let { h -> marks.map { it.first }.zip(h) }.orEmpty()
                val by = arriveBy?.takeIf { it > System.currentTimeMillis() }
                val leaving = by?.let { (it - TripMath.drivingMinutes(road, asked.speedOver) * 1.2 * 60_000).toLong().coerceAtLeast(System.currentTimeMillis()) }
                    ?: departAt?.takeIf { it > System.currentTimeMillis() } ?: System.currentTimeMillis()
                // The forecast for when the car gets to each point; the temperature now if there's none.
                val minutes = TripMath.drivingMinutes(road, asked.speedOver)
                val spots = TripMath.sample(road, TripWeather.POINTS)
                val weather = attempt {
                    services.forecast(spots.map { it.second }, spots.map { (mile, _) -> mile to leaving + (minutes * 1.15 * mile / road.miles * 60_000).toLong() })
                }.orEmpty()
                val temp = if (weather.isNotEmpty()) weather.map { it.tempF }.average() else attempt { services.temperature(TripMath.sample(road, 5).map { it.second }) }
                val key = store.stationKey
                val stations: List<Station> = if (google != null) google.chargers(road, asked.minKw) else if (key == null) emptyList() else {
                    val every = maxOf(1, road.points.size / 600)
                    AfdcClient().alongRoute(key, road.points.filterIndexed { i, _ -> i % every == 0 || i == road.points.lastIndex }, 3)
                }
                noKey = google == null && key == null
                fromGoogle = google != null
                seenNetworks = stations.filter { google == null && it.isDc }.mapNotNull { it.network }.distinct()
                from = start?.let { origin }
                // Each charger's grade, from what Google reports and the driver's own fast charges there.
                val past = store.chargeLog.sessions.mapNotNull { c ->
                    val lat = c.lat ?: return@mapNotNull null
                    val lon = c.lon ?: return@mapNotNull null
                    if (c.level != 3) null else io.github.alamo3.openblue.api.PastCharge(lat, lon, c.end, c.from, c.to, c.kw)
                }
                val now = System.currentTimeMillis()
                val paid = store.chargeLog.sessions.mapNotNull { c ->
                    val per = c.paidPerKwh ?: return@mapNotNull null
                    io.github.alamo3.openblue.api.PaidCharge(c.lat ?: return@mapNotNull null, c.lon ?: return@mapNotNull null, per)
                }
                val recent = store.chargeLog.sessions.mapNotNull { it.paidPerKwh }.takeLast(10).filter { it in 0.05..2.0 }
                val yours = recent.takeIf { it.isNotEmpty() }?.average() ?: store.chargePrices.away?.takeIf { it > 0 }
                val price = { st: Station -> io.github.alamo3.openblue.api.ChargePrice.of(st, paid, yours) }
                priceOf = price
                val placed = TripMath.place(road, stations).map { it.copy(grade = io.github.alamo3.openblue.api.ChargerGrade.of(it.station, past, now)) }
                val stays = road.waypointMiles.zip(via).filter { it.second.overnight }
                    .map { (mile, v) -> io.github.alamo3.openblue.api.Stay(mile, v.place.name, v.chargeTo) }
                inputs = Inputs(road, heights, placed, startCharge, asked, packKwh, milesPerKwh, temp, weather, stays)
                var made = TripMath.plan(road, heights, placed, startCharge, asked, packKwh, milesPerKwh, temp, weather, stays = stays)
                foodError = null
                // Food comes from Google, or else from OpenStreetMap: a search for each charger looked at.
                val favorite = favorites
                suspend fun eats(s: Station) = FoodMath.near(
                    s,
                    eateries.getOrPut("${google != null} ${s.id}") { google?.eateries(s.lat, s.lon) ?: services.eateries(s.lat, s.lon) },
                    favorite,
                )
                try {
                    if (asked.foodFirst) {
                        made = TripMath.preferFood(made, placed, heights, startCharge, asked, packKwh, milesPerKwh, temp, favorite.isNotEmpty(), weather, stays) { eats(it) }
                    }
                    made = made.copy(food = made.stops.associate { it.charger.station.id to eats(it.charger.station) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    foodError = "Couldn't look up food near the stops. ${(e as? ApiException)?.message.orEmpty()}".trim()
                }
                departs = by?.let { it - (totalMinutes(made, leaving) * 60_000).toLong() } ?: leaving
                eatsFor = { st -> eats(st) }
                options = listOf(Option("Fastest", asked, made)) +
                    TripMath.alternatives(made, road, heights, placed, startCharge, asked, packKwh, milesPerKwh, temp, weather, stays, price)
                        .map { Option(it.label, it.choices, it.plan, it.saves) }
                chosen = 0
                plan = made
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                error = e.message
            } catch (e: java.io.IOException) {
                error = "Couldn't reach the route services. Check your connection and try again."
            } catch (e: Exception) {
                error = "Couldn't plan that trip. Try again."
            }
            loading = false
        }
    }

    /** Heights and temperature refine the estimate; the plan still works without them. */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Screenshots and tests: a finished plan without any service. */
    fun show(result: RoutePlan, to: MainViewModel.Place, origin: Pair<Double, Double>, google: Boolean = false, leaving: Long = System.currentTimeMillis()) {
        departs = leaving
        fromGoogle = google
        here = origin
        destination = to
        plan = result
    }
}
