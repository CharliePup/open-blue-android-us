package io.github.alamo3.openblue.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The weather where the car will be when it gets there. */
data class Conditions(
    val mile: Double,
    val tempF: Double,
    /** Wind speed in mph, and the compass direction it blows from. */
    val windMph: Double = 0.0,
    val windFrom: Double = 0.0,
    /** Rain (or melted snow) in mm an hour. */
    val rainMm: Double = 0.0,
    /** When the car is expected here, in milliseconds. */
    val at: Long = 0,
)

/** What the trip will carry, which changes how much energy it takes. */
enum class TripLoad(val label: String, val detail: String, val pct: Int, val extraKg: Int) {
    NORMAL("1 or 2 people", "Normal luggage", 0, 0),
    FULL("A full car", "4 or 5 people and luggage", 4, 350),
    ROOF_BOX("Roof box", "Or anything else on the roof", 10, 30),
    BIKE_RACK("Bike rack", "Bikes on the back", 6, 40),
    TRAILER("Trailer", "A small trailer", 40, 600),
}

/**
 * Forecast weather along the route (Open-Meteo, free and without a key), and how it and the
 * chosen speed change the energy the trip takes.
 */
object TripWeather {
    /** How many points of the route get a forecast. */
    const val POINTS = 8

    /** Open-Meteo forecasts this many days ahead. */
    const val DAYS = 7

    /** Share of the car's energy that goes into pushing air at highway speed; the rest is tyres, drivetrain and the cabin. */
    private const val AERO_SHARE = 0.55

    /** How much more energy a mph above 45 takes, against the driver's mostly slower average. */
    private const val PER_MPH = 0.8

    /** The hourly forecast address for these points. */
    fun forecastUrl(points: List<Pair<Double, Double>>): String =
        "https://api.open-meteo.com/v1/forecast?hourly=temperature_2m,wind_speed_10m,wind_direction_10m,precipitation" +
            "&temperature_unit=fahrenheit&wind_speed_unit=mph&precipitation_unit=mm&timeformat=unixtime&forecast_days=$DAYS" +
            "&latitude=${points.joinToString(",") { "%.3f".format(java.util.Locale.US, it.first) }}" +
            "&longitude=${points.joinToString(",") { "%.3f".format(java.util.Locale.US, it.second) }}"

    /**
     * The forecast hour nearest the time the car passes each point. [marks] are the points'
     * mileposts and the time the car gets to each one. Points the forecast doesn't cover are left out.
     */
    fun parse(root: JsonElement, marks: List<Pair<Double, Long>>): List<Conditions> {
        val places = if (root is JsonArray) root.toList() else listOf(root)
        return places.zip(marks).mapNotNull { (p, mark) ->
            val hourly = (p as? JsonObject)?.get("hourly") as? JsonObject ?: return@mapNotNull null
            fun series(k: String) = (hourly[k] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.doubleOrNull }
            val times = (hourly["time"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.longOrNull?.times(1000) }
            val i = times.indices.filter { times[it] != null }.minByOrNull { abs(times[it]!! - mark.second) } ?: return@mapNotNull null
            // More than an hour and a half outside the forecast is no forecast at all.
            if (abs(times[i]!! - mark.second) > 90 * 60_000L) return@mapNotNull null
            val temp = series("temperature_2m").getOrNull(i) ?: return@mapNotNull null
            Conditions(
                mile = mark.first,
                tempF = temp,
                windMph = series("wind_speed_10m").getOrNull(i) ?: 0.0,
                windFrom = series("wind_direction_10m").getOrNull(i) ?: 0.0,
                rainMm = series("precipitation").getOrNull(i) ?: 0.0,
                at = times[i]!!,
            )
        }
    }

    /** Extra energy from the cold or heat, in percent, as the planner has always counted it. */
    fun tempPct(tempF: Double?): Int = when {
        tempF == null -> 0
        tempF < 65 -> ((65 - tempF) * 0.35).roundToInt().coerceAtMost(30)
        tempF > 85 -> ((tempF - 85) * 0.35).roundToInt().coerceAtMost(12)
        else -> 0
    }

    /** Extra energy at an average of [mph], against the driver's recent driving. */
    fun speedPct(mph: Double): Double = ((mph - 45).coerceAtLeast(0.0) * PER_MPH).coerceAtMost(40.0)

    /** Compass heading, in degrees, from [a] to [b]. */
    fun bearing(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dLon = Math.toRadians(b.second - a.second)
        val lat1 = Math.toRadians(a.first)
        val lat2 = Math.toRadians(b.first)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** The part of the wind blowing against a car heading [heading]; negative is a tailwind. */
    fun headwind(windMph: Double, windFrom: Double, heading: Double): Double =
        windMph * cos((windFrom - heading) * PI / 180)

    /**
     * Extra energy from wind and air density at [mph]: air drag goes with the square of the
     * speed through the air, and cold air is denser. Wind near the ground is weaker than the
     * 10 m forecast, so about two thirds of it is counted.
     */
    fun airPct(mph: Double, headwindMph: Double, tempF: Double): Double {
        if (mph < 5) return 0.0
        val air = (mph + headwindMph * 0.67).coerceAtLeast(0.0)
        val density = (273.15 + 15) / (273.15 + (tempF - 32) / 1.8)
        val share = AERO_SHARE * (mph / 65).coerceIn(0.3, 1.2)
        return share * ((air / mph) * (air / mph) * density - 1) * 100
    }

    /** Extra energy on wet roads. */
    fun rainPct(rainMm: Double): Double = (rainMm * 4).coerceIn(0.0, 10.0)

    /** The conditions at [mile], from the nearest forecast point. */
    fun at(weather: List<Conditions>, mile: Double): Conditions? = weather.minByOrNull { abs(it.mile - mile) }

    /** A compass point for where the wind comes from. */
    fun compass(deg: Double): String =
        listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")[(((deg % 360) + 360 + 22.5) / 45).toInt() % 8]
}
