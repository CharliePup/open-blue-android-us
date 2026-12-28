package io.github.alamo3.openblue.api

import kotlin.math.abs

/**
 * Following a planned trip while it's driven: where along the route the phone is, what the
 * battery should be there, and the rest of the route for planning again from where the car is.
 */
class LiveTrack(val road: Road) {
    /** The route every tenth of a mile or so, with mileposts. */
    private val dense = TripMath.sample(road, (road.miles / 0.1).toInt().coerceIn(2, 8000))

    /**
     * The milepost nearest the position, and how far off the route it is. [after] is the last
     * milepost: roads that double back aren't matched behind it.
     */
    fun locate(lat: Double, lon: Double, after: Double = 0.0): Pair<Double, Double> {
        var best = dense.first()
        var off = Double.MAX_VALUE
        for (p in dense) {
            if (p.first < after - 2) continue
            val d = TripMath.milesBetween(p.second, lat to lon)
            if (d < off) { off = d; best = p }
        }
        return best.first to off
    }
}

object LiveTrip {
    /** How far the battery can drift from the plan before the plan is worked out again. */
    const val REPLAN_PCT = 5

    /** The battery the plan expects at [mile], before charging at any stop there. */
    fun plannedAt(plan: RoutePlan, mile: Double): Double {
        val b = plan.battery
        if (b.isEmpty()) return 0.0
        if (mile <= b.first().mile) return b.first().soc
        for (i in 1 until b.size) {
            val a = b[i - 1]
            val c = b[i]
            // A rise at one milepost is a charging stop, not driving.
            if (c.mile - a.mile < 0.01) continue
            if (mile <= c.mile) return a.soc + (c.soc - a.soc) * (mile - a.mile) / (c.mile - a.mile)
        }
        return b.last().soc
    }

    /** The charging stop still ahead of [mile], if any. */
    fun nextStop(plan: RoutePlan, mile: Double): Int? = plan.stops.indexOfFirst { it.charger.mile > mile + 0.3 }.takeIf { it >= 0 }

    /**
     * The battery now. The car's last report is carried forward at the plan's rate of use when
     * there's been no charging stop since; otherwise the plan's own figure stands in.
     */
    fun estimate(plan: RoutePlan, mile: Double, carSoc: Int?, carMile: Double?): Double {
        if (carSoc == null || carMile == null || carMile > mile + 1) return plannedAt(plan, mile)
        val stopBetween = plan.stops.any { it.charger.mile > carMile + 0.3 && it.charger.mile <= mile + 0.3 } ||
            plan.overnights.any { it.stay.mile > carMile + 0.3 && it.stay.mile <= mile + 0.3 }
        if (stopBetween) return plannedAt(plan, mile)
        return carSoc - (plannedAt(plan, carMile) - plannedAt(plan, mile))
    }

    /** The charge on reaching milepost [at] from [mile] with [soc] now, at the plan's rate of use. */
    fun arriveAt(plan: RoutePlan, mile: Double, soc: Double, at: Double): Double = soc - (plannedAt(plan, mile) - plannedAt(plan, at))

    /** The route from [mile] on, with its own mileposts starting at zero. */
    fun remainder(road: Road, mile: Double): Road {
        val m = TripMath.marks(road)
        val i = m.indexOfFirst { it >= mile }.coerceAtLeast(0)
        val points = road.points.drop(i).ifEmpty { listOf(road.points.last()) }
        val left = (road.miles - mile).coerceAtLeast(0.1)
        var legs = road.legs
        if (legs.isNotEmpty()) {
            val ends = legs.runningReduce { a, b -> a + b }
            legs = ends.mapIndexedNotNull { k, end -> if (end <= mile) null else end - maxOf(mile, if (k == 0) 0.0 else ends[k - 1]) }
        }
        return Road(if (points.size < 2) listOf(points.first(), road.points.last()) else points, left, road.minutes * left / road.miles.coerceAtLeast(0.1), legs.takeIf { it.size > 1 }.orEmpty())
    }

    /** Things along the old route, moved onto [remainder]'s mileposts. */
    fun shift(chargers: List<RouteCharger>, mile: Double) = chargers.filter { it.mile > mile + 1 }.map { it.copy(mile = it.mile - mile) }
    fun shiftHeights(heights: List<Pair<Double, Double>>, mile: Double) = heights.filter { it.first >= mile }.map { it.first - mile to it.second }
    fun shiftWeather(weather: List<Conditions>, mile: Double) = weather.map { it.copy(mile = (it.mile - mile).coerceAtLeast(0.0)) }
    fun shiftStays(stays: List<Stay>, mile: Double) = stays.filter { it.mile > mile + 1 }.map { it.copy(mile = it.mile - mile) }

    /** Whether two plans stop at the same chargers. */
    fun sameStops(a: RoutePlan, b: RoutePlan) = a.stops.map { it.charger.station.id } == b.stops.map { it.charger.station.id }

    /** The plan from milepost [mile] on, for an existing [plan] whose stops start [mile] in. */
    fun stopsAfter(plan: RoutePlan, mile: Double): List<PlannedStop> = plan.stops.filter { it.charger.mile > mile + 0.3 }

    /** Whether the charge now is far enough from the plan to plan again. */
    fun offPlan(plan: RoutePlan, mile: Double, soc: Double): Boolean = abs(soc - plannedAt(plan, mile)) >= REPLAN_PCT
}

/** Puts a plan made from milepost [mile] on, back onto the whole route, after what [old] already covered. */
fun LiveTrip.splice(old: RoutePlan, new: RoutePlan, mile: Double): RoutePlan = new.copy(
    road = old.road,
    stops = old.stops.filter { it.charger.mile <= mile + 0.3 } + new.stops.map { s ->
        s.copy(charger = s.charger.copy(mile = s.charger.mile + mile), backup = s.backup?.let { it.copy(mile = it.mile + mile) })
    },
    battery = old.battery.filter { it.mile < mile } + new.battery.map { it.copy(mile = it.mile + mile) },
    elevation = old.elevation,
    overnights = old.overnights.filter { it.stay.mile <= mile + 0.3 } + new.overnights.map { it.copy(stay = it.stay.copy(mile = it.stay.mile + mile)) },
    forecast = old.forecast,
    minutes = old.minutes,
    food = old.food + new.food,
)
