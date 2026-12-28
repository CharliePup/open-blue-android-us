package io.github.alamo3.openblue.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A driven route: its line as (latitude, longitude), length and driving time. With stops on the
 * way, [legs] holds the miles of each part between them.
 */
data class Road(val points: List<Pair<Double, Double>>, val miles: Double, val minutes: Double, val legs: List<Double> = emptyList()) {
    /** The mileposts of the stops on the way, in order. */
    val waypointMiles: List<Double> get() = legs.dropLast(1).runningReduce { a, b -> a + b }
}

/** A night at a stop on the way, charging there (Level 2 at a hotel, or at home) to [chargeTo] percent. */
data class Stay(val mile: Double, val name: String, val chargeTo: Int = 90)

/** What the plan does at a night's stay: the charge on getting there and on leaving in the morning. */
data class Overnight(val stay: Stay, val arrive: Int, val leave: Int)

/** A fast charger placed along the route. */
data class RouteCharger(val station: Station, val mile: Double, val offMiles: Double, val grade: ChargerGrade? = null)

data class PlannedStop(
    val charger: RouteCharger,
    val arrive: Int,
    val leave: Int,
    val minutes: Int,
    /** The fastest the car charges during this stop, from the car's own curve and the charger's limit. */
    val peakKw: Double? = null,
    /** Another charger to use if this one is broken or busy, the charge on getting there, and the minutes it adds. */
    val backup: RouteCharger? = null,
    val backupArrive: Int? = null,
    val backupMinutes: Int? = null,
    /** The likely range of the charge on arrival, if the trip takes a little more or less energy than planned. */
    val arriveLow: Int = arrive,
    val arriveHigh: Int = arrive,
)

/** A point of the battery graph, with the likely range around it. */
data class Level(val mile: Double, val soc: Double, val low: Double = soc, val high: Double = soc)

data class RoutePlan(
    val road: Road,
    val stops: List<PlannedStop>,
    val battery: List<Level>,
    /** (mile, feet above sea level), empty when heights couldn't be fetched. */
    val elevation: List<Pair<Double, Double>>,
    val arrive: Int,
    val energyKwh: Double,
    val climbFt: Int,
    val dropFt: Int,
    val climbPct: Int,
    val tempF: Double?,
    val weatherPct: Int,
    val highwayPct: Int,
    val milesPerKwh: Double,
    /** Driving time at the chosen speed, before any detour to a charger. */
    val minutes: Double = road.minutes,
    /** Average speed at the chosen speed. */
    val mph: Int = 0,
    /** Extra energy from wind and air, rain and the load, in percent. */
    val windPct: Int = 0,
    val rainPct: Int = 0,
    val loadPct: Int = 0,
    /** The forecast along the way, when there was one: coldest and warmest, and the wind against the car. */
    val forecast: List<Conditions> = emptyList(),
    /** The likely range of the charge at the destination. */
    val arriveLow: Int = arrive,
    val arriveHigh: Int = arrive,
    /** Nights at stops on the way, in order. */
    val overnights: List<Overnight> = emptyList(),
    /** Why the plan can't keep the minimum, if it can't. */
    val problem: String? = null,
    /** Why a backup network is among the stops. */
    val backupNote: String? = null,
    /** What there is to eat near each stop, by charger; a stop missing here wasn't looked up. */
    val food: Map<String, List<Food>> = emptyMap(),
    /** Stops changed for the food: the new charger's id, and the name of the one it replaced. */
    val swapped: Map<String, String> = emptyMap(),
    /** Minutes those changes add to the trip. */
    val foodAdds: Int = 0,
)

data class TripChoices(
    val reserve: Int = 20,
    val to80: Boolean = false,
    val minKw: Int = 0,
    val skip: Set<String> = emptySet(),
    /** Networks to stop at only when they're needed, or worth it. */
    val backup: Set<String> = emptySet(),
    /** Minutes each stop on a backup network has to save to be worth it. */
    val backupSaves: Int = 20,
    /** Pick chargers with food in walking distance, */
    val foodFirst: Boolean = false,
    /** when a change of charger adds no more than this many minutes. */
    val foodExtra: Int = 20,
    /** How far above the route's own average speed the driver goes on the highway, in mph. */
    val speedOver: Int = 0,
    val load: TripLoad = TripLoad.NORMAL,
    /** Lean toward chargers graded A or B, and away from D and F. */
    val reliableFirst: Boolean = true,
    /** The driver can charge where they're going (a hotel or home), so the last leg may end lower. */
    val chargeAtEnd: Boolean = false,
    /** As few stops as possible: charge each one to 90%, or to just enough to finish. */
    val fewerStops: Boolean = false,
    /** When set, the only chargers (by station ID) to stop at, as for the cheapest plan. */
    val only: Set<String> = emptySet(),
)

/**
 * The app's own trip estimate: energy from the driver's recent efficiency, adjusted for speed,
 * hills and temperature, and charging stops picked from the government's charger list.
 */
object TripMath {
    /** How far a leg's energy may be off: driving style, traffic, and the forecast being wrong. */
    const val SPREAD = 0.1

    /** Lowest charge to arrive at a charger with. */
    private const val CHARGER_FLOOR = 10.0
    /** Minutes lost pulling in and plugging in, and for each mile off the route and back. */
    private const val STOP_MINUTES = 5
    private const val OFF_MILE_MINUTES = 4.0

    /** Networks offered in the filter even before a route has been searched. */
    val COMMON_NETWORKS = listOf(
        "Tesla", "Electrify America", "ChargePoint Network", "eVgo Network", "Blink Network",
        "Shell Recharge", "EV Connect", "FLO", "Rivian Adventure", "IONNA",
        // Last, so a station that names its own network and the store it stands at keeps the network.
        "Walmart",
    )
    const val INDEPENDENT = "independent"

    /** One spelling for a network however the list writes it ("SHELL_RECHARGE", "Shell Recharge"). */
    fun networkKey(name: String?): String =
        name?.lowercase()?.filter { it.isLetterOrDigit() }?.removeSuffix("network")?.ifEmpty { null } ?: INDEPENDENT

    fun networkLabel(name: String?): String {
        if (name == null) return "Independent"
        val plain = name.replace('_', ' ').removeSuffix(" Network").trim()
        return if (plain.length > 5 && plain == plain.uppercase()) plain.lowercase().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) } else plain
    }

    /** Whether a charger is one the driver will stop at. */
    fun allowed(s: Station, c: TripChoices): Boolean {
        if (!s.isDc) return false
        if (networkKey(s.network) in c.skip) return false
        if (c.only.isNotEmpty() && s.id !in c.only) return false
        if (c.minKw > 0 && (s.maxKw ?: 0.0) < c.minKw) return false
        val plugs = s.chargers.flatMap { it.connectors }.flatMap { it.types }
        return plugs.isEmpty() || plugs.any { it == "CCS" || it.startsWith("Tesla") }
    }

    fun milesBetween(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dLat = (b.first - a.first) * 69.0
        val dLon = (b.second - a.second) * 69.17 * cos(Math.toRadians((a.first + b.first) / 2))
        return hypot(dLat, dLon)
    }

    /** Distance along the line at each of its points, scaled to the road's own length. */
    fun marks(road: Road): DoubleArray {
        val out = DoubleArray(road.points.size)
        for (i in 1 until out.size) out[i] = out[i - 1] + milesBetween(road.points[i - 1], road.points[i])
        val total = out.lastOrNull() ?: 0.0
        if (total > 0) for (i in out.indices) out[i] *= road.miles / total
        return out
    }

    /** [count] points spread evenly along the route, with their mileposts. */
    fun sample(road: Road, count: Int): List<Pair<Double, Pair<Double, Double>>> {
        if (road.points.size < 2) return road.points.map { 0.0 to it }
        val m = marks(road)
        var j = 1
        return (0 until count).map { k ->
            val at = road.miles * k / (count - 1)
            while (j < m.size - 1 && m[j] < at) j++
            val span = m[j] - m[j - 1]
            val t = if (span <= 0) 0.0 else ((at - m[j - 1]) / span).coerceIn(0.0, 1.0)
            val a = road.points[j - 1]
            val b = road.points[j]
            at to (a.first + (b.first - a.first) * t to a.second + (b.second - a.second) * t)
        }
    }

    /** Where each station sits along the route and how far off it is, in road order. */
    fun place(road: Road, stations: List<Station>): List<RouteCharger> {
        if (road.points.size < 2) return emptyList()
        val dense = sample(road, (road.miles / 0.3).toInt().coerceIn(2, 4000))
        return stations.map { s ->
            var best = dense.first()
            var off = Double.MAX_VALUE
            for (p in dense) {
                val d = milesBetween(p.second, s.lat to s.lon)
                if (d < off) { off = d; best = p }
            }
            RouteCharger(s, best.first, off)
        }.sortedBy { it.mile }
    }

    /** Extra use at highway speed, against a recent average that is mostly slower driving. */
    fun highwayPct(road: Road): Int = TripWeather.speedPct(routeMph(road)).roundToInt()

    fun weatherPct(tempF: Double?): Int = TripWeather.tempPct(tempF)

    /** The route's own average speed, in mph. */
    fun routeMph(road: Road): Double = if (road.minutes <= 0) 0.0 else road.miles / (road.minutes / 60)

    /** Driving minutes when the highway part goes [over] mph faster than the route's average. */
    fun drivingMinutes(road: Road, over: Int): Double {
        val mph = routeMph(road)
        if (over <= 0 || mph <= 0) return road.minutes
        val highway = ((mph - 30) / 35).coerceIn(0.0, 1.0)
        return road.minutes * (1 - highway) + road.minutes * highway * mph / (mph + over)
    }

    /** kWh to lift (or regained lowering) a 2.1-tonne car, plus [extraKg], by [feet]. */
    private fun hillKwh(feet: Double, extraKg: Int = 0): Double {
        val kwh = (2100 + extraKg) * 9.81 * feet * 0.3048 / 3_600_000
        return if (feet >= 0) kwh / 0.9 else kwh * 0.7
    }

    /** What the car takes at this state of charge from a charger of this size (see [ChargeCurve]). */
    fun chargeKw(soc: Double, stationKw: Double, network: String?, packKwh: Double = ChargeCurve.MEASURED_PACK_KWH): Double =
        ChargeCurve.kw(soc, stationKw, network, packKwh)

    fun chargeMinutes(from: Int, to: Int, packKwh: Double, stationKw: Double?, network: String?): Int {
        var minutes = 0.0
        for (s in from until to) minutes += packKwh / 100 / chargeKw(s + 0.5, stationKw ?: 50.0, network, packKwh) * 60
        return minutes.roundToInt()
    }

    /** Minutes the stops add: charging, pulling in and plugging in, and getting off the route and back. */
    fun stopMinutes(p: RoutePlan) = p.stops.sumOf { it.minutes + STOP_MINUTES + detourMinutes(it) }

    fun detourMinutes(s: PlannedStop) = (s.charger.offMiles * OFF_MILE_MINUTES).roundToInt()

    /** Chargers tried at each stop when looking for better food; each costs a Google search. */
    private const val FOOD_TRIES = 3

    /**
     * Changes stops of [base] to chargers with a favorite (or else any fast food) within walking
     * distance, where the change adds no more than [TripChoices.foodExtra] minutes. A favorite
     * beats other food. [eats] looks up what's near one charger.
     */
    suspend fun preferFood(
        base: RoutePlan,
        chargers: List<RouteCharger>,
        heights: List<Pair<Double, Double>>,
        startSoc: Int,
        choices: TripChoices,
        packKwh: Double,
        milesPerKwh: Double,
        tempF: Double?,
        anyFavorites: Boolean,
        weather: List<Conditions> = emptyList(),
        stays: List<Stay> = emptyList(),
        eats: suspend (Station) -> List<Food>,
    ): RoutePlan {
        val backup = choices.backup - choices.skip
        fun isBackup(c: RouteCharger) = networkKey(c.station.network) in backup
        val others = chargers.filterNot(::isBackup)
        // Backup networks the plan already needed stay available; food alone never brings one in.
        val list = (others + base.stops.map { it.charger }.filter(::isBackup)).sortedBy { it.mile }
        val best = if (anyFavorites) 2 else 1
        var current = base
        val pins = HashMap<Int, RouteCharger>()
        val swapped = LinkedHashMap<String, String>()
        var k = 0
        while (k < current.stops.size) {
            val stop = current.stops[k].charger
            val score = FoodMath.score(eats(stop.station))
            var chosen: Pair<RoutePlan, RouteCharger>? = null
            var chosenScore = score
            if (score < best) {
                val after = if (k == 0) 0.0 else current.stops[k - 1].charger.mile
                val near = mutableListOf(stop)
                others.filter { allowed(it.station, choices) && it.mile > after + 5 && it.mile in (stop.mile - 40)..(stop.mile + 25) }
                    .sortedBy { kotlin.math.abs(it.mile - stop.mile) + it.offMiles * 6 }
                    .forEach { c ->
                        // Chargers side by side share their food; don't pay to look twice.
                        if (near.size <= FOOD_TRIES && near.none { milesBetween(it.station.lat to it.station.lon, c.station.lat to c.station.lon) < 0.2 }) near += c
                    }
                for (c in near.drop(1)) {
                    val found = FoodMath.score(eats(c.station))
                    if (found <= score || found < chosenScore) continue
                    val trial = planWith(road = base.road, heights = heights, chargers = list.filterNot { it.station.id == c.station.id } + c,
                        startSoc = startSoc, choices = choices, packKwh = packKwh, milesPerKwh = milesPerKwh, tempF = tempF, weather = weather, stays = stays, pins = pins + (k to c))
                    if (trial.stops.getOrNull(k)?.charger?.station?.id != c.station.id) continue
                    if (trial.problem != null && current.problem == null) continue
                    if (stopMinutes(trial) - stopMinutes(current) > choices.foodExtra) continue
                    val so = chosen
                    if (so == null || found > chosenScore || stopMinutes(trial) < stopMinutes(so.first)) {
                        chosen = trial to c
                        chosenScore = found
                    }
                }
            }
            val change = chosen
            if (change != null) {
                current = change.first
                pins[k] = change.second
                swapped[change.second.station.id] = stop.station.name
            } else {
                pins[k] = stop
            }
            k++
        }
        return current.copy(backupNote = base.backupNote, swapped = swapped, foodAdds = stopMinutes(current) - stopMinutes(base))
    }

    /**
     * Builds the plan, keeping off backup networks unless the trip can't be made without them or
     * each stop on one saves [TripChoices.backupSaves] minutes.
     */
    fun plan(
        road: Road,
        heights: List<Pair<Double, Double>>,
        chargers: List<RouteCharger>,
        startSoc: Int,
        choices: TripChoices,
        packKwh: Double,
        milesPerKwh: Double,
        tempF: Double?,
        weather: List<Conditions> = emptyList(),
        /** Charge levels the driver chose to leave particular stops with (by stop number). */
        leaves: Map<Int, Int> = emptyMap(),
        stays: List<Stay> = emptyList(),
    ): RoutePlan {
        fun run(list: List<RouteCharger>, skip: Set<String>) =
            planWith(road, heights, list, startSoc, choices.copy(skip = skip), packKwh, milesPerKwh, tempF, weather, leaves = leaves, stays = stays)
        val backup = choices.backup - choices.skip
        if (backup.isEmpty()) return run(chargers, choices.skip)

        fun isBackup(c: RouteCharger) = networkKey(c.station.network) in backup
        fun minutes(p: RoutePlan) = stopMinutes(p)
        val without = run(chargers, choices.skip + backup)
        val every = run(chargers, choices.skip)
        // Also try letting in just one backup charger at a time: one may be worth it where several aren't.
        val others = chargers.filterNot(::isBackup)
        val tries = listOf(every) + every.stops.map { it.charger }.filter(::isBackup)
            .map { one -> run((others + one).sortedBy { it.mile }, choices.skip) }
        val using = tries.filter { p -> p.problem == null && p.stops.any { isBackup(it.charger) } }

        if (without.problem != null) {
            val best = using.minByOrNull { minutes(it) + choices.backupSaves * it.stops.count { s -> isBackup(s.charger) } }
            return best?.copy(backupNote = "A backup network is included: your other networks can't complete this trip.")
                ?: if (every.arrive > without.arrive) every else without
        }
        val best = using.minByOrNull { minutes(it) + choices.backupSaves * it.stops.count { s -> isBackup(s.charger) } }
            ?: return without
        val saved = minutes(without) - minutes(best)
        val needed = choices.backupSaves * best.stops.count { isBackup(it.charger) }
        return if (saved >= needed) best.copy(backupNote = "A backup network is included: it saves about $saved min.") else without
    }

    private fun planWith(
        road: Road,
        heights: List<Pair<Double, Double>>,
        chargers: List<RouteCharger>,
        startSoc: Int,
        choices: TripChoices,
        packKwh: Double,
        milesPerKwh: Double,
        tempF: Double?,
        weather: List<Conditions> = emptyList(),
        /** Chargers to use for particular stops (by stop number), when in reach. */
        pins: Map<Int, RouteCharger> = emptyMap(),
        leaves: Map<Int, Int> = emptyMap(),
        stays: List<Stay> = emptyList(),
    ): RoutePlan {
        val mph = routeMph(road) + choices.speedOver
        val speed = TripWeather.speedPct(mph)
        val load = choices.load
        val extraKg = load.extraKg
        // Without a forecast, the temperature now is used everywhere.
        val flatTemp = TripWeather.tempPct(tempF)

        // Cumulative energy and height at a fine step along the route.
        val n = 400
        fun height(mile: Double): Double {
            if (heights.isEmpty()) return 0.0
            val i = heights.indexOfFirst { it.first >= mile }
            if (i <= 0) return if (i == 0) heights.first().second else heights.last().second
            val (m0, h0) = heights[i - 1]
            val (m1, h1) = heights[i]
            return if (m1 <= m0) h1 else h0 + (h1 - h0) * (mile - m0) / (m1 - m0)
        }
        val step = road.miles / n
        val used = DoubleArray(n + 1)
        var up = 0.0
        var down = 0.0
        var hill = 0.0
        val along = if (weather.isEmpty()) emptyList() else sample(road, n + 1).map { it.second }
        var tempSum = 0.0
        var airSum = 0.0
        var rainSum = 0.0
        var flatKwh = 0.0
        for (i in 1..n) {
            val rise = height(i * step) - height((i - 1) * step)
            if (rise > 0) up += rise else down -= rise
            hill += hillKwh(rise, extraKg)
            val c = if (weather.isEmpty()) null else TripWeather.at(weather, (i - 0.5) * step)
            val temp = c?.let { TripWeather.tempPct(it.tempF) } ?: flatTemp
            val air = c?.let {
                val heading = TripWeather.bearing(along[i - 1], along[i])
                TripWeather.airPct(mph, TripWeather.headwind(it.windMph, it.windFrom, heading), it.tempF)
            } ?: 0.0
            val rain = c?.let { TripWeather.rainPct(it.rainMm) } ?: 0.0
            tempSum += temp; airSum += air; rainSum += rain
            val mile = step * (1 + speed / 100) * (1 + temp / 100.0) * (1 + air / 100) * (1 + rain / 100) * (1 + load.pct / 100.0) / milesPerKwh
            flatKwh += mile
            used[i] = used[i - 1] + mile + hillKwh(rise, extraKg)
        }
        // The average cost of a mile, for getting to chargers off the route.
        val perMile = flatKwh / road.miles.coerceAtLeast(0.1)
        fun kwhAt(mile: Double): Double {
            val x = (mile / road.miles * n).coerceIn(0.0, n.toDouble())
            val i = x.toInt().coerceAtMost(n - 1)
            return used[i] + (used[i + 1] - used[i]) * (x - i)
        }
        fun pct(kwh: Double) = kwh / packKwh * 100
        /** Charge spent from [a] to [b], including getting to and from a charger off the route. */
        fun spend(a: Double, b: Double, offA: Double = 0.0, offB: Double = 0.0) =
            pct(kwhAt(b) - kwhAt(a) + (offA + offB) * 1.3 * perMile)
        // The trip is planned a day at a time: each night's stay ends a part, and the car leaves it charged.
        val nights = stays.filter { it.mile > 1 && it.mile < road.miles - 1 }.sortedBy { it.mile }
        /** Where the part being planned ends, and the least charge to get there with. */
        var segEnd = road.miles
        var goal = choices.reserve.toDouble()
        /** The charge needed, from [mile], to reach the end of this part. */
        fun needToEnd(mile: Double, off: Double): Double = spend(mile, segEnd, off)

        val usable = chargers.filter { allowed(it.station, choices) && it.mile > 1 && it.mile < road.miles - 1 }
        val stops = mutableListOf<PlannedStop>()
        val battery = mutableListOf<Level>()
        var mile = 0.0
        var off = 0.0
        var soc = startSoc.toDouble()
        var problem: String? = null

        fun trace(to: Double, endSoc: Double) {
            val k0 = kwhAt(mile)
            val drop = soc - endSoc
            val span = kwhAt(to) - k0
            val points = max(2, ((to - mile) / road.miles * 60).toInt())
            for (i in 0..points) {
                val m = mile + (to - mile) * i / points
                val part = if (span > 0.01) (kwhAt(m) - k0) / span else i.toDouble() / points
                val used = drop * part
                battery += Level(m, soc - used, soc - used * (1 + SPREAD), soc - used * (1 - SPREAD))
            }
        }
        fun low(start: Double, end: Double) = (start - (start - end) * (1 + SPREAD)).roundToInt().coerceAtLeast(0)
        fun high(start: Double, end: Double) = (start - (start - end) * (1 - SPREAD)).roundToInt()

        /** Miles of extra driving a charger's grade is worth when picking stops. */
        fun trust(c: RouteCharger): Double {
            val g = c.grade ?: return 0.0
            if (!choices.reliableFirst) return 0.0
            return ((g.score - 80) * 0.6).coerceIn(-30.0, 8.0)
        }
        /** The next charger from [at]: far along, quick, and close to the road. */
        fun pick(at: Double, atOff: Double, charge: Double, index: Int, pinned: Boolean): RouteCharger? {
            val reach = usable.filter { it.mile > at + 5 && it.mile < segEnd - 1 && charge - spend(at, it.mile, atOff, it.offMiles) >= CHARGER_FLOOR }
            if (reach.isEmpty()) return null
            val furthest = reach.maxOf { it.mile }
            val pin = if (pinned) pins[index]?.let { p -> reach.firstOrNull { it.station.id == p.station.id } } else null
            return pin ?: reach.filter { it.mile >= furthest - max(25.0, (furthest - at) * 0.25) }
                .maxBy { it.mile - at + min(it.station.maxKw ?: 50.0, 250.0) / 8 - it.offMiles * 6 + trust(it) }
        }
        /** The charge to leave [next] with on the plain rule: just enough, or else 80%. */
        fun plainLeave(next: RouteCharger, arrive: Double): Double {
            val finish = needToEnd(next.mile, next.offMiles) + goal + 3
            val onward = usable.any { it.mile > next.mile + 5 && it.mile < segEnd - 1 }
            return when {
                choices.fewerStops && finish <= 95 -> max(finish, arrive + 10)
                choices.fewerStops -> 90.0
                finish <= 80 && !choices.to80 -> max(finish, arrive + 10)
                finish <= 80 -> 80.0
                onward -> 80.0
                else -> min(finish, 100.0)
            }.coerceIn(min(arrive + 1, 100.0), 100.0)
        }
        fun stopCost(c: RouteCharger, from: Double, to: Double) =
            chargeMinutes(from.roundToInt().coerceAtLeast(0), to.roundToInt(), packKwh, c.station.maxKw, c.station.network) +
                STOP_MINUTES + c.offMiles * OFF_MILE_MINUTES
        /** Minutes the remaining stops take from [at] on the plain rule, or null if the end can't be reached. */
        fun tail(at: Double, atOff: Double, charge: Double, count: Int): Double? {
            var m = at
            var o = atOff
            var c = charge
            var total = 0.0
            var n = count
            while (c - needToEnd(m, o) < goal) {
                if (n >= 12) return null
                val next = pick(m, o, c, n, pinned = false) ?: return null
                val arrive = c - spend(m, next.mile, o, next.offMiles)
                val leave = plainLeave(next, arrive)
                total += stopCost(next, arrive, leave)
                m = next.mile; o = next.offMiles; c = leave; n++
            }
            return total
        }

        val overnights = mutableListOf<Overnight>()
        for (part in 0..nights.size) {
        val night = nights.getOrNull(part)
        segEnd = night?.mile ?: road.miles
        // A night's stay or a destination with a charger only has to be reached with a little to spare.
        goal = when {
            night != null -> CHARGER_FLOOR + 5
            choices.chargeAtEnd -> CHARGER_FLOOR
            else -> choices.reserve.toDouble()
        }
        while (true) {
            val atEnd = soc - needToEnd(mile, off)
            if (atEnd >= goal) break
            val next = if (stops.size >= 12) null else pick(mile, off, soc, stops.size, pinned = true)
            if (next == null) {
                problem = if (night != null && atEnd >= 0) {
                    "You'd reach ${night.name} with less than ${goal.roundToInt()}%, and no charger matching your filters helps."
                } else if (atEnd >= 0) {
                    "You'd arrive below your ${goal.roundToInt()}% minimum, and no charger matching your filters helps."
                } else {
                    "You can't reach the end with the chargers that match your filters. Try a lower speed or more networks."
                }
                break
            }
            val arrive = soc - spend(mile, next.mile, off, next.offMiles)
            val finish = needToEnd(next.mile, next.offMiles) + goal + 3
            var leave = plainLeave(next, arrive)
            // Past about 65% the car charges slowly, so when another stop is needed anyway, a shorter
            // stop and an earlier next one can be quicker than filling to 80%.
            if (!choices.to80 && !choices.fewerStops && finish > 80 && usable.any { it.mile > next.mile + 5 && it.mile < segEnd - 1 }) {
                val tries = (listOf(55.0, 60.0, 65.0, 70.0, 75.0, 80.0) + listOfNotNull(finish.takeIf { it <= 95 }))
                    .filter { it >= arrive + 10 }
                var best = tail(next.mile, next.offMiles, leave, stops.size + 1)?.let { it + stopCost(next, arrive, leave) }
                for (t in tries) {
                    val rest = if (t >= finish) 0.0 else tail(next.mile, next.offMiles, t, stops.size + 1) ?: continue
                    val total = rest + stopCost(next, arrive, t)
                    if (best == null || total < best - 0.5) { best = total; leave = t }
                }
            }
            leaves[stops.size]?.let { leave = it.toDouble().coerceIn(min(arrive + 1, 100.0), 100.0) }
            trace(next.mile, arrive)
            val from = arrive.roundToInt().coerceAtLeast(0)
            val to = leave.roundToInt()
            stops += PlannedStop(
                next, from, to, chargeMinutes(from, to, packKwh, next.station.maxKw, next.station.network),
                peakKw = ChargeCurve.peakKw(from, to, next.station.maxKw ?: 50.0, next.station.network, packKwh),
                arriveLow = low(soc, arrive), arriveHigh = high(soc, arrive),
            )
            mile = next.mile
            off = next.offMiles
            soc = leave
        }
        if (night != null) {
            val there = soc - needToEnd(mile, off)
            trace(night.mile, there)
            val morning = maxOf(night.chargeTo.toDouble(), there)
            overnights += Overnight(night, there.roundToInt().coerceAtLeast(0), morning.roundToInt())
            mile = night.mile
            off = 0.0
            soc = morning
        }
        }
        val last = soc - needToEnd(mile, off)
        trace(road.miles, last)

        // A backup for each stop: another site within reach of the one before, that still gets the car on.
        for (k in stops.indices) {
            val s = stops[k]
            val night = overnights.lastOrNull { it.stay.mile < s.charger.mile && (k == 0 || it.stay.mile > stops[k - 1].charger.mile) }
            val prevMile = night?.stay?.mile ?: if (k == 0) 0.0 else stops[k - 1].charger.mile
            val prevOff = if (night != null || k == 0) 0.0 else stops[k - 1].charger.offMiles
            val prevLeave = night?.leave?.toDouble() ?: if (k == 0) startSoc.toDouble() else stops[k - 1].leave.toDouble()
            val nextMile = minOf(stops.getOrNull(k + 1)?.charger?.mile ?: road.miles, overnights.firstOrNull { it.stay.mile > s.charger.mile }?.stay?.mile ?: road.miles)
            val choicesHere = chargers.filter { c ->
                allowed(c.station, choices.copy(minKw = 0)) && c.station.id != s.charger.station.id &&
                    milesBetween(c.station.lat to c.station.lon, s.charger.station.lat to s.charger.station.lon) > 0.3 &&
                    c.mile > prevMile + 1 && c.mile < nextMile - 1 && c.mile in (s.charger.mile - 40)..(s.charger.mile + 25) &&
                    prevLeave - spend(prevMile, c.mile, prevOff, c.offMiles) >= 5
            }
            val alt = choicesHere.maxByOrNull { c ->
                (c.grade?.score ?: 75) / 4.0 - kotlin.math.abs(c.mile - s.charger.mile) / 3 - c.offMiles * 4 + min(c.station.maxKw ?: 50.0, 250.0) / 25
            } ?: continue
            val arrive = (prevLeave - spend(prevMile, alt.mile, prevOff, alt.offMiles)).roundToInt()
            // Charging there to the same level, plus any extra to make up for stopping earlier.
            val need = (s.leave + (spend(prevMile, s.charger.mile, prevOff, s.charger.offMiles) - spend(prevMile, alt.mile, prevOff, alt.offMiles)).coerceAtLeast(0.0))
                .roundToInt().coerceAtMost(100)
            val extra = chargeMinutes(arrive.coerceAtLeast(0), need.coerceAtLeast(arrive + 1), packKwh, alt.station.maxKw, alt.station.network) +
                detourMinutes(PlannedStop(alt, 0, 0, 0)) - s.minutes - detourMinutes(s)
            stops[k] = s.copy(backup = alt, backupArrive = arrive, backupMinutes = extra)
        }

        val energy = used[n] + stops.sumOf { it.charger.offMiles * 2.6 * perMile }
        val flat = flatKwh
        return RoutePlan(
            road = road,
            stops = stops,
            battery = battery,
            elevation = heights,
            arrive = last.roundToInt().coerceAtLeast(0),
            arriveLow = low(soc, last),
            arriveHigh = high(soc, last).coerceAtLeast(0),
            energyKwh = energy,
            climbFt = up.roundToInt(),
            dropFt = down.roundToInt(),
            climbPct = if (flat > 0) (hill / flat * 100).roundToInt() else 0,
            tempF = weather.takeIf { it.isNotEmpty() }?.map { it.tempF }?.average() ?: tempF,
            weatherPct = (tempSum / n).roundToInt(),
            highwayPct = speed.roundToInt(),
            milesPerKwh = milesPerKwh,
            minutes = drivingMinutes(road, choices.speedOver),
            mph = mph.roundToInt(),
            windPct = (airSum / n).roundToInt(),
            rainPct = (rainSum / n).roundToInt(),
            loadPct = load.pct,
            forecast = weather,
            overnights = overnights,
            problem = problem,
        )
    }

    /** A plan to offer beside the main one, with the choices that made it. */
    /** Another plan; [saves] is how much less its charging should cost than the fastest plan's. */
    data class Alternative(val label: String, val choices: TripChoices, val plan: RoutePlan, val saves: Double? = null)

    /** The cheapest plan is offered only when it saves at least this much, and adds no more than [CHEAP_EXTRA] minutes. */
    const val CHEAP_SAVES = 3.0
    const val CHEAP_EXTRA = 90.0

    /**
     * Two other ways to make the trip from the same chargers: with fewer, longer stops, and the
     * cheapest, from what each charger is likely to cost ([price]). Plans that end up the
     * same as [base], or can't make the trip, are left out.
     */
    fun alternatives(
        base: RoutePlan, road: Road, heights: List<Pair<Double, Double>>, chargers: List<RouteCharger>, startSoc: Int, choices: TripChoices,
        packKwh: Double, milesPerKwh: Double, tempF: Double?, weather: List<Conditions>, stays: List<Stay>,
        price: ((Station) -> ChargePrice)? = null,
    ): List<Alternative> {
        if (base.stops.isEmpty()) return emptyList()
        fun same(a: RoutePlan, b: RoutePlan) = a.stops.map { it.charger.station.id to it.leave } == b.stops.map { it.charger.station.id to it.leave }
        val out = mutableListOf<Alternative>()
        val fewerChoices = choices.copy(fewerStops = true, to80 = false)
        val fewer = plan(road, heights, chargers, startSoc, fewerChoices, packKwh, milesPerKwh, tempF, weather, stays = stays)
        if (fewer.problem == null && !same(fewer, base) && fewer.stops.size <= base.stops.size) out += Alternative("Fewer stops", fewerChoices, fewer)
        // The cheapest way: only chargers at or under a price, tried at each price there is along
        // the way, normal and with fewer stops, priced stop by stop.
        if (price != null) {
            val rate = chargers.associate { it.station.id to price(it.station).perKwh }
            fun cost(p: RoutePlan) = TripCost.total(p, packKwh, price)
            val minutes = { p: RoutePlan -> p.minutes + stopMinutes(p) }
            val baseCost = cost(base)
            val caps = rate.values.filter { it > 0 }.distinct().sorted().let { all -> if (all.size <= 6) all else (0 until 6).map { all[it * (all.size - 1) / 5] }.distinct() }
            val cheap = caps.flatMap { cap ->
                val under = chargers.filter { (rate[it.station.id] ?: Double.MAX_VALUE) <= cap + 1e-9 }.map { it.station.id }.toSet()
                listOf(choices, fewerChoices).map { it.copy(only = under, backup = emptySet()) }
                    .map { c -> c to plan(road, heights, chargers, startSoc, c, packKwh, milesPerKwh, tempF, weather, stays = stays) }
            }.filter { (_, p) -> p.problem == null && p.stops.isNotEmpty() && minutes(p) <= minutes(base) + CHEAP_EXTRA }
                .minWithOrNull(compareBy<Pair<TripChoices, RoutePlan>> { (it.second.let(::cost) * 2).roundToInt() }.thenBy { minutes(it.second) })
            if (cheap != null) {
                val saves = baseCost - cost(cheap.second)
                if (saves >= CHEAP_SAVES && !same(cheap.second, base) && out.none { same(it.plan, cheap.second) }) {
                    out += Alternative("Cheapest (estimated)", cheap.first, cheap.second, saves)
                }
            }
        }
        return out
    }

    /** Google Maps' own link for directions, with the charging stops on the way. */
    fun mapsUrl(from: Pair<Double, Double>?, to: Pair<Double, Double>, stops: List<PlannedStop>): String =
        mapsLink(from, to, stops.map { it.charger.station.lat to it.charger.station.lon })

    /** Google Maps' own link for directions through [via], in order (it takes up to 9). */
    fun mapsLink(from: Pair<Double, Double>?, to: Pair<Double, Double>, via: List<Pair<Double, Double>>): String = buildString {
        append("https://www.google.com/maps/dir/?api=1&travelmode=driving")
        from?.let { append("&origin=${it.first},${it.second}") }
        append("&destination=${to.first},${to.second}")
        if (via.isNotEmpty()) append("&waypoints=" + via.take(9).joinToString("%7C") { "${it.first},${it.second}" })
    }
}

/** A place offered while an address is being typed. */
data class Suggestion(val name: String, val detail: String?, val lat: Double, val lon: Double)

/** The free public services behind the estimate: the road, its heights and the temperature. */
class TripServices {
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    private suspend fun get(url: String): JsonElement = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", "OpenBlue trip planner (personal app)").build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException(null, if (r.code == 429) "Too many route searches for now. Try again in a minute." else "The route service returned error ${r.code}.")
            Json.parseToJsonElement(r.body?.string().orEmpty())
        }
    }

    /** OpenStreetMap routing (routing.openstreetmap.de), through any stops on the way. */
    suspend fun road(from: Pair<Double, Double>, to: Pair<Double, Double>, via: List<Pair<Double, Double>> = emptyList()): Road = parseRoad(
        get(
            "https://routing.openstreetmap.de/routed-car/route/v1/driving/" +
                (listOf(from) + via + to).joinToString(";") { "${it.second},${it.first}" } + "?overview=full&geometries=geojson&steps=false",
        ),
    )

    /** Heights in feet for up to 100 points (Open-Meteo, Copernicus terrain). */
    suspend fun heights(points: List<Pair<Double, Double>>): List<Double> {
        val root = get(
            "https://api.open-meteo.com/v1/elevation?latitude=${points.joinToString(",") { "%.5f".format(java.util.Locale.US, it.first) }}" +
                "&longitude=${points.joinToString(",") { "%.5f".format(java.util.Locale.US, it.second) }}",
        ) as JsonObject
        return (root["elevation"] as JsonArray).map { ((it as JsonPrimitive).doubleOrNull ?: 0.0) * 3.28084 }
    }

    /** Average temperature now, in Fahrenheit, at a few points along the way. */
    suspend fun temperature(points: List<Pair<Double, Double>>): Double? {
        val root = get(
            "https://api.open-meteo.com/v1/forecast?current=temperature_2m&temperature_unit=fahrenheit" +
                "&latitude=${points.joinToString(",") { "%.3f".format(java.util.Locale.US, it.first) }}" +
                "&longitude=${points.joinToString(",") { "%.3f".format(java.util.Locale.US, it.second) }}",
        )
        val places = if (root is JsonArray) root.toList() else listOf(root)
        val temps = places.mapNotNull { p -> (((p as? JsonObject)?.get("current") as? JsonObject)?.get("temperature_2m") as? JsonPrimitive)?.doubleOrNull }
        return if (temps.isEmpty()) null else temps.average()
    }

    /** The hourly forecast where the car will be at each of [marks] (milepost, time), for points [at]. */
    suspend fun forecast(at: List<Pair<Double, Double>>, marks: List<Pair<Double, Long>>): List<Conditions> =
        TripWeather.parse(get(TripWeather.forecastUrl(at)), marks)

    /** Places to eat within walking distance of a point (OpenStreetMap data, through Overpass). */
    suspend fun eateries(lat: Double, lon: Double): List<Eatery> {
        val around = "(around:${(FoodMath.MAX_MILES * 1609.344).toInt()},${"%.5f,%.5f".format(java.util.Locale.US, lat, lon)})"
        val url = "https://overpass-api.de/api/interpreter".toHttpUrl().newBuilder()
            .addQueryParameter("data", "[out:json][timeout:20];nwr[\"amenity\"~\"^(fast_food|restaurant|cafe)$\"]$around;out center 80;")
            .build().toString()
        val reply = try {
            get(url)
        } catch (e: ApiException) {
            // The free server asks callers to slow down now and then; one patient retry.
            kotlinx.coroutines.delay(3000)
            try {
                get(url)
            } catch (again: ApiException) {
                throw ApiException(null, "The free food search is busy. Plan again in a minute.")
            }
        }
        return parseEateries(reply)
    }

    /** Names of places to eat like a half-typed one (Photon, OpenStreetMap data). */
    suspend fun restaurantNames(query: String, near: Pair<Double, Double>?): List<String> = parseSuggestions(
        get(
            "https://photon.komoot.io/api/".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("limit", "10")
                .addQueryParameter("lang", "en")
                .addQueryParameter("osm_tag", "amenity:fast_food")
                .addQueryParameter("osm_tag", "amenity:restaurant")
                .addQueryParameter("osm_tag", "amenity:cafe")
                .apply {
                    near?.let {
                        addQueryParameter("lat", "%.2f".format(java.util.Locale.US, it.first))
                        addQueryParameter("lon", "%.2f".format(java.util.Locale.US, it.second))
                    }
                }
                .build().toString(),
        ),
    ).map { it.name }

    /** Places matching a half-typed name or address, nearest to [near] first (Photon, OpenStreetMap data). */
    suspend fun suggest(query: String, near: Pair<Double, Double>?): List<Suggestion> = parseSuggestions(
        get(
            "https://photon.komoot.io/api/".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("limit", "6")
                .addQueryParameter("lang", "en")
                .apply {
                    near?.let {
                        // Rounded: the search only needs to know roughly where you are.
                        addQueryParameter("lat", "%.2f".format(java.util.Locale.US, it.first))
                        addQueryParameter("lon", "%.2f".format(java.util.Locale.US, it.second))
                    }
                }
                .build().toString(),
        ),
    )

    companion object {
        fun parseSuggestions(root: JsonElement): List<Suggestion> =
            ((root as? JsonObject)?.get("features") as? JsonArray).orEmpty().mapNotNull { f ->
                val o = f as? JsonObject ?: return@mapNotNull null
                val at = (o["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray ?: return@mapNotNull null
                val lon = (at.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                val lat = (at.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                val p = o["properties"] as? JsonObject ?: return@mapNotNull null
                fun text(k: String) = (p[k] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
                val street = listOfNotNull(text("housenumber"), text("street")).joinToString(" ").takeIf { text("street") != null }
                val name = text("name") ?: street ?: text("city") ?: return@mapNotNull null
                val detail = listOfNotNull(street, text("city"), text("state"), text("country").takeIf { text("countrycode") != "US" })
                    .distinct().filter { it != name }.joinToString(", ").takeIf { it.isNotEmpty() }
                Suggestion(name, detail, lat, lon)
            }.distinctBy { it.name to it.detail }

        fun parseEateries(root: JsonElement): List<Eatery> =
            ((root as? JsonObject)?.get("elements") as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                // Buildings come with a centre; single points carry their own position.
                val at = o["center"] as? JsonObject ?: o
                val tags = o["tags"] as? JsonObject ?: return@mapNotNull null
                fun text(k: String) = (tags[k] as? JsonPrimitive)?.content
                Eatery(
                    placeId = "",
                    name = text("name") ?: text("brand") ?: return@mapNotNull null,
                    lat = (at["lat"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null,
                    lon = (at["lon"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null,
                    fast = text("amenity") == "fast_food",
                )
            }

        fun parseRoad(root: JsonElement): Road {
            val route = ((root as? JsonObject)?.get("routes") as? JsonArray)?.firstOrNull() as? JsonObject
                ?: throw ApiException(null, "No driving route was found between those places.")
            val line = (route["geometry"] as JsonObject)["coordinates"] as JsonArray
            val legs = (route["legs"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("distance") as? JsonPrimitive)?.doubleOrNull?.div(1609.344) }
            return Road(
                points = line.map { val p = it as JsonArray; (p[1] as JsonPrimitive).doubleOrNull!! to (p[0] as JsonPrimitive).doubleOrNull!! },
                miles = (route["distance"] as JsonPrimitive).doubleOrNull!! / 1609.344,
                minutes = (route["duration"] as JsonPrimitive).doubleOrNull!! / 60,
                legs = legs.takeIf { it.size > 1 }.orEmpty(),
            )
        }
    }
}
