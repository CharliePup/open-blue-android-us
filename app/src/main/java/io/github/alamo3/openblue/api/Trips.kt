package io.github.alamo3.openblue.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One drive as Hyundai's US service reports it. Energy is in Wh. */
@Serializable
data class EvTrip(
    /** "2026-12-23 08:14:00", local to the car. */
    val start: String,
    val odometer: Double? = null,
    val miles: Double? = null,
    val totalWh: Double = 0.0,
    val driveWh: Double = 0.0,
    val climateWh: Double = 0.0,
    val accessoriesWh: Double = 0.0,
    val batteryCareWh: Double = 0.0,
    val regenWh: Double = 0.0,
)

object Trips {
    private const val KEEP = 2000

    private fun number(o: JsonObject, key: String): Double? {
        val v = o[key]
        val p = (if (v is JsonObject) v["value"] else v) as? JsonPrimitive ?: return null
        return p.content.toDoubleOrNull()
    }

    /** The trips in an evTripDetails answer; entries without a start time are skipped. */
    fun parse(body: JsonObject): List<EvTrip> = (body["tripdetails"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val start = (o["startdate"] as? JsonPrimitive)?.content?.replace('T', ' ')?.take(19)
            ?.takeIf { it.length >= 10 } ?: return@mapNotNull null
        EvTrip(
            start = start,
            odometer = number(o, "odometer"),
            miles = number(o, "distance"),
            totalWh = number(o, "totalused") ?: 0.0,
            driveWh = number(o, "drivetrain") ?: 0.0,
            climateWh = number(o, "climate") ?: 0.0,
            accessoriesWh = number(o, "accessories") ?: 0.0,
            batteryCareWh = number(o, "batterycare") ?: 0.0,
            regenWh = number(o, "regen") ?: 0.0,
        )
    }

    /**
     * Keeps what was seen before (the service only returns recent drives), newest first. A trip
     * without a distance gets the odometer's advance since the trip before it.
     */
    fun merge(old: List<EvTrip>, new: List<EvTrip>): List<EvTrip> {
        val all = (new + old).distinctBy { it.start }.sortedBy { it.start }
        var before: Double? = null
        return all.map { t ->
            val gap = before?.let { b -> t.odometer?.minus(b) }?.takeIf { it > 0 && it < 500 }
            before = t.odometer ?: before
            if (t.miles == null && gap != null) t.copy(miles = gap) else t
        }.reversed().take(KEEP)
    }
}
