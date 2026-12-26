package io.github.alamo3.openblue.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Public chargers in the US from the government's Alternative Fuels Station Locator. It knows
 * where stations are and what they have, but not whether a charger is free.
 */
class AfdcClient {
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    /** Public, open stations around a point, nearest first. The key goes in a header, not the address. */
    suspend fun nearest(key: String, lat: Double, lon: Double, radiusMiles: Int): List<Station> = withContext(Dispatchers.IO) {
        val url = "https://developer.nlr.gov/api/alt-fuel-stations/v1/nearest.json".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", lat.toString())
            .addQueryParameter("longitude", lon.toString())
            .addQueryParameter("radius", radiusMiles.toString())
            .addQueryParameter("fuel_type", "ELEC")
            .addQueryParameter("status", "E")
            .addQueryParameter("access", "public")
            .addQueryParameter("limit", "100")
            .build()
        http.newCall(Request.Builder().url(url).header("X-Api-Key", key).build()).execute().use { r ->
            when {
                r.code == 401 || r.code == 403 -> throw ApiException(null, "The charger list refused your key. Check it and try again.")
                r.code == 429 -> throw ApiException(null, "Too many searches with this key for now. Try again in an hour.")
                !r.isSuccessful -> throw ApiException(null, "The charger list returned error ${r.code}.")
                else -> parse(r.body?.string().orEmpty())
            }
        }
    }

    /** Public fast chargers within [miles] of a driven route. Posted as a form, as long routes don't fit in an address. */
    suspend fun alongRoute(key: String, route: List<Pair<Double, Double>>, miles: Int): List<Station> = withContext(Dispatchers.IO) {
        val line = route.joinToString(",", "LINESTRING(", ")") { "%.4f %.4f".format(java.util.Locale.US, it.second, it.first) }
        val form = okhttp3.FormBody.Builder()
            .add("route", line)
            .add("distance", miles.toString())
            .add("fuel_type", "ELEC")
            .add("status", "E")
            .add("access", "public")
            .add("ev_charging_level", "dc_fast")
            .add("limit", "all")
            .build()
        val url = "https://developer.nlr.gov/api/alt-fuel-stations/v1/nearby-route.json"
        http.newCall(Request.Builder().url(url).header("X-Api-Key", key).post(form).build()).execute().use { r ->
            when {
                r.code == 401 || r.code == 403 -> throw ApiException(null, "The charger list refused your key. Check it and try again.")
                r.code == 429 -> throw ApiException(null, "Too many searches with this key for now. Try again in an hour.")
                !r.isSuccessful -> throw ApiException(null, "The charger list returned error ${r.code}.")
                else -> parse(r.body?.string().orEmpty())
            }
        }
    }

    companion object {
        private const val KM_PER_MILE = 1.609344

        fun parse(body: String): List<Station> {
            val root = runCatching { Json.parseToJsonElement(body) as JsonObject }.getOrNull()
                ?: throw ApiException(null, "The charger list sent a reply the app couldn't read.")
            return (root["fuel_stations"] as? JsonArray).orEmpty().mapNotNull { station(it) }
                .sortedBy { it.distanceKm ?: Double.MAX_VALUE }
        }

        private fun station(e: JsonElement): Station? {
            val o = e as? JsonObject ?: return null
            val lat = o.number("latitude") ?: return null
            val lon = o.number("longitude") ?: return null
            // One row per kind of plug and power, with how many ports have it.
            val plugs = LinkedHashMap<Pair<String, Double?>, Int>()
            (o["ev_charging_units"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { unit ->
                val count = unit.number("port_count")?.toInt() ?: 1
                (unit["connectors"] as? JsonObject)?.forEach { (type, c) ->
                    val kw = (c as? JsonObject)?.number("power_kw")?.takeIf { it > 0 }
                    val row = plugName(type) to kw
                    plugs[row] = (plugs[row] ?: 0) + count
                }
            }
            val dc = (o.number("ev_dc_fast_num") ?: 0.0) > 0
            return Station(
                id = o.text("id") ?: return null,
                name = o.text("station_name") ?: "Charging station",
                address = listOfNotNull(o.text("street_address"), o.text("city"), o.text("state")).joinToString(", ").ifEmpty { null },
                network = o.text("ev_network")?.takeUnless { it.equals("Non-Networked", ignoreCase = true) },
                lat = lat,
                lon = lon,
                distanceKm = o.number("distance")?.times(KM_PER_MILE),
                // A fast station's power is only shown when a fast plug reports it.
                maxKw = plugs.keys.mapNotNull { it.second }.maxOrNull()?.takeIf { !dc || it >= 25.0 },
                speed = null,
                available = null,
                total = null,
                outOfService = 0,
                price = o.text("ev_pricing"),
                phone = o.text("station_phone"),
                chargers = plugs.map { (row, count) ->
                    Charger(null, "$count × ${row.first}", listOf(Connector(listOf(row.first), row.second, null, null)), null)
                },
                dc = dc,
                hours = o.text("access_days_time"),
            )
        }

        private fun plugName(raw: String) = when (raw.uppercase()) {
            "J1772COMBO" -> "CCS"
            "CHADEMO" -> "CHAdeMO"
            "TESLA" -> "Tesla (NACS)"
            else -> raw
        }

        private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
    }
}
