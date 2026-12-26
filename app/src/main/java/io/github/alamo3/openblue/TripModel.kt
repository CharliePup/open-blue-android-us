package io.github.alamo3.openblue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.alamo3.openblue.api.AfdcClient
import io.github.alamo3.openblue.api.ApiException
import io.github.alamo3.openblue.api.GoogleTrip
import io.github.alamo3.openblue.api.RoutePlan
import io.github.alamo3.openblue.api.Station
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import io.github.alamo3.openblue.api.TripServices
import io.github.alamo3.openblue.data.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The US trip planner's state: what was asked, the choices that are remembered, and the plan. */
class TripModel(
    private val store: SecureStore,
    private val scope: CoroutineScope,
    /** This app's name and signature, sent so the Google key can be limited to it. */
    val identity: GoogleTrip.AppIdentity? = null,
) {
    var hasGoogleKey by mutableStateOf(store.googleKey != null)
        private set
    /** The key itself, for Google's map. */
    val googleKey: String? get() = if (hasGoogleKey) store.googleKey else null

    /** Whether the plan on screen came from Google. */
    var fromGoogle by mutableStateOf(false)
        private set

    fun saveGoogleKey(key: String?) {
        store.googleKey = key
        hasGoogleKey = store.googleKey != null
        edit()
    }
    /** A null start means wherever the phone is now. */
    var start by mutableStateOf<MainViewModel.Place?>(null)
    var destination by mutableStateOf<MainViewModel.Place?>(null)
    /** The phone's (or else the car's) position, and which of the two it is. */
    var here by mutableStateOf<Pair<Double, Double>?>(null)
    var hereIsCar by mutableStateOf(false)
    /** Charge to leave with when typed over; null follows the car. */
    var startSoc by mutableStateOf<Int?>(null)

    var choices by mutableStateOf(TripChoices(store.tripReserve, store.tripTo80, store.tripMinKw, store.tripSkip))
        private set
    var recents by mutableStateOf(readRecents())
        private set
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
            val key = store.googleKey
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
    fun choose(p: MainViewModel.Place, isStart: Boolean) {
        fun set(place: MainViewModel.Place) {
            if (isStart) start = place else destination = place
        }
        suggestions = emptyList()
        val id = p.placeId
        val key = store.googleKey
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
    }

    fun swap() {
        val a = start ?: here?.let { MainViewModel.Place(if (hereIsCar) "Where the car is" else "Where you were", null, it.first, it.second) }
        val b = destination
        if (a == null || b == null) return
        start = b
        destination = a
    }

    fun edit() {
        job?.cancel()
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
        remember(to)
        val asked = choices
        job = scope.launch {
            try {
                val services = TripServices()
                val google = store.googleKey?.let { GoogleTrip(it, identity) }
                val road = google?.road(origin, to.lat to to.lon) ?: services.road(origin, to.lat to to.lon)
                if (road.miles < 0.2) throw ApiException(null, "Start and destination are the same place.")
                if (road.miles > 3000) throw ApiException(null, "That's too far to plan in one go. Try it in two parts.")
                val marks = TripMath.sample(road, 100)
                val heights = attempt { services.heights(marks.map { it.second }) }
                    ?.let { h -> marks.map { it.first }.zip(h) }.orEmpty()
                val temp = attempt { services.temperature(TripMath.sample(road, 5).map { it.second }) }
                val key = store.stationKey
                val stations: List<Station> = if (google != null) google.chargers(road, asked.minKw) else if (key == null) emptyList() else {
                    val every = maxOf(1, road.points.size / 600)
                    AfdcClient().alongRoute(key, road.points.filterIndexed { i, _ -> i % every == 0 || i == road.points.lastIndex }, 3)
                }
                noKey = google == null && key == null
                fromGoogle = google != null
                seenNetworks = stations.filter { google == null && it.isDc }.mapNotNull { it.network }.distinct()
                from = start?.let { origin }
                plan = TripMath.plan(road, heights, TripMath.place(road, stations), startCharge, asked, packKwh, milesPerKwh, temp)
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

    /**
     * A Google place is kept as its id and what the user typed, since Google's terms don't allow
     * keeping its names; it is located afresh when picked again.
     */
    private fun remember(p: MainViewModel.Place) {
        val label = (if (p.placeId != null) p.typed ?: return else p.name).replace('\t', ' ').replace('\n', ' ')
        val kept = if (p.placeId != null) MainViewModel.Place(label, null, Double.NaN, Double.NaN, p.placeId, label) else p.copy(name = label)
        val list = (listOf(kept) + recents.filter { it.name != label && (p.placeId == null || it.placeId != p.placeId) }).take(3)
        recents = list
        store.tripRecents = list.joinToString("\n") { "${it.name}\t${it.lat}\t${it.lon}\t${it.placeId.orEmpty()}" }
    }

    private fun readRecents(): List<MainViewModel.Place> = store.tripRecents?.lines()?.mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 3) return@mapNotNull null
        val id = f.getOrNull(3)?.ifEmpty { null }
        val lat = f[1].toDoubleOrNull() ?: return@mapNotNull null
        val lon = f[2].toDoubleOrNull() ?: return@mapNotNull null
        MainViewModel.Place(f[0], null, lat, lon, id, f[0].takeIf { id != null })
    }.orEmpty()

    /** Screenshots and tests: a finished plan without any service. */
    fun show(result: RoutePlan, to: MainViewModel.Place, origin: Pair<Double, Double>, google: Boolean = false) {
        fromGoogle = google
        here = origin
        destination = to
        plan = result
    }
}
