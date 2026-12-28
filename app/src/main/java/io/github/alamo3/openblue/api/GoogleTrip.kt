package io.github.alamo3.openblue.api

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Routes and fast chargers from Google (Routes API and Places API), with the driver's own key.
 * Nothing that comes back is stored: Google's terms don't allow keeping it.
 */
class GoogleTrip(private val key: String, private val app: AppIdentity?) {
    /** What an Android-restricted key is checked against. */
    data class AppIdentity(val packageName: String, val sha1: String)

    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    private suspend fun post(url: String, fields: String, body: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("X-Goog-Api-Key", key)
            .header("X-Goog-FieldMask", fields)
            .apply { app?.let { header("X-Android-Package", it.packageName); header("X-Android-Cert", it.sha1) } }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            val json = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull()
            if (!r.isSuccessful) throw ApiException(null, errorText(r.code, json))
            json ?: throw ApiException(null, "Google sent a reply the app couldn't read.")
        }
    }

    /** The driving route with current traffic: the road and its encoded line. */
    suspend fun road(from: Pair<Double, Double>, to: Pair<Double, Double>, via: List<Pair<Double, Double>> = emptyList()): Road {
        fun waypoint(p: Pair<Double, Double>) = buildJsonObject {
            putJsonObject("location") { putJsonObject("latLng") { put("latitude", p.first); put("longitude", p.second) } }
        }
        return parseRoad(
            post(
                "https://routes.googleapis.com/directions/v2:computeRoutes",
                "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline,routes.legs.distanceMeters",
                buildJsonObject {
                    put("origin", waypoint(from))
                    put("destination", waypoint(to))
                    if (via.isNotEmpty()) put("intermediates", JsonArray(via.map { waypoint(it) }))
                    put("travelMode", "DRIVE")
                    put("routingPreference", "TRAFFIC_AWARE")
                    put("polylineQuality", "HIGH_QUALITY")
                },
            ),
        )
    }

    /** A suggestion for a half-typed address; its position is asked for only once it's picked. */
    data class Prediction(val placeId: String, val name: String, val detail: String?)

    /** Google's address suggestions. [session] ties one spell of typing to the pick that ends it. */
    suspend fun suggest(query: String, near: Pair<Double, Double>?, session: String): List<Prediction> = parsePredictions(
        post(
            "https://places.googleapis.com/v1/places:autocomplete",
            "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat",
            buildJsonObject {
                put("input", query)
                put("sessionToken", session)
                near?.let { p ->
                    putJsonObject("locationBias") {
                        putJsonObject("circle") {
                            putJsonObject("center") { put("latitude", p.first); put("longitude", p.second) }
                            put("radius", 50_000.0)
                        }
                    }
                }
            },
        ),
    )

    /** Names of restaurants like a half-typed one, for the list of favorites. */
    suspend fun restaurantNames(query: String, near: Pair<Double, Double>?): List<String> = parsePredictions(
        post(
            "https://places.googleapis.com/v1/places:autocomplete",
            "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat",
            buildJsonObject {
                put("input", query)
                put("includedPrimaryTypes", JsonArray(listOf("restaurant", "fast_food_restaurant", "hamburger_restaurant", "sandwich_shop", "coffee_shop").map(::JsonPrimitive)))
                near?.let { p ->
                    putJsonObject("locationBias") {
                        putJsonObject("circle") {
                            putJsonObject("center") { put("latitude", p.first); put("longitude", p.second) }
                            put("radius", 50_000.0)
                        }
                    }
                }
            },
        ),
    ).map { it.name }

    /** Where a picked place is. */
    suspend fun locate(placeId: String, session: String?): Pair<Double, Double> = withContext(Dispatchers.IO) {
        val url = "https://places.googleapis.com/v1/places/$placeId" + session?.let { "?sessionToken=$it" }.orEmpty()
        val request = Request.Builder().url(url)
            .header("X-Goog-Api-Key", key)
            .header("X-Goog-FieldMask", "location")
            .apply { app?.let { header("X-Android-Package", it.packageName); header("X-Android-Cert", it.sha1) } }
            .build()
        http.newCall(request).execute().use { r ->
            val json = runCatching { Json.parseToJsonElement(r.body?.string().orEmpty()) as JsonObject }.getOrNull()
            if (!r.isSuccessful) throw ApiException(null, errorText(r.code, json))
            val at = json?.get("location") as? JsonObject
            val lat = (at?.get("latitude") as? JsonPrimitive)?.doubleOrNull
            val lon = (at?.get("longitude") as? JsonPrimitive)?.doubleOrNull
            if (lat == null || lon == null) throw ApiException(null, "Google didn't say where that place is.")
            lat to lon
        }
    }

    /**
     * Fast chargers along the route. Google returns at most 20 a page and 60 a search, so a long
     * road is searched a stretch at a time, two pages each, to cover all of it.
     */
    suspend fun chargers(road: Road, minKw: Int): List<Station> {
        val found = LinkedHashMap<String, Station>()
        for (stretch in stretches(road)) {
            var page: String? = null
            for (n in 0 until 2) {
                val reply = post(
                    "https://places.googleapis.com/v1/places:searchText",
                    "places.id,places.displayName,places.formattedAddress,places.location,places.evChargeOptions,nextPageToken",
                    buildJsonObject {
                        put("textQuery", "EV fast charging station")
                        put("pageSize", 20)
                        putJsonObject("searchAlongRouteParameters") {
                            putJsonObject("polyline") { put("encodedPolyline", encode(stretch)) }
                        }
                        putJsonObject("evOptions") { put("minimumChargingRateKw", maxOf(50, minKw)) }
                        page?.let { put("pageToken", it) }
                    },
                )
                parseChargers(reply).forEach { found[it.id] = it }
                page = (reply["nextPageToken"] as? JsonPrimitive)?.contentOrNull ?: break
            }
        }
        return found.values.toList()
    }

    /**
     * Chargers of any speed within about ten miles of a point, nearest first. Level 2 posts far
     * outnumber fast ones, so fast chargers get a search of their own to be sure they show.
     */
    suspend fun nearby(lat: Double, lon: Double): List<Station> {
        val dLat = NEARBY_MILES / 69.0
        val dLon = NEARBY_MILES / (69.0 * kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.1))
        val found = LinkedHashMap<String, Station>()
        for (fast in listOf(true, false)) {
            val reply = post(
                "https://places.googleapis.com/v1/places:searchText",
                "places.id,places.displayName,places.formattedAddress,places.location,places.evChargeOptions",
                buildJsonObject {
                    put("textQuery", if (fast) "EV fast charging station" else "EV charging station")
                    put("pageSize", 20)
                    put("rankPreference", "DISTANCE")
                    putJsonObject("locationRestriction") {
                        putJsonObject("rectangle") {
                            putJsonObject("low") { put("latitude", lat - dLat); put("longitude", lon - dLon) }
                            putJsonObject("high") { put("latitude", lat + dLat); put("longitude", lon + dLon) }
                        }
                    }
                    if (fast) putJsonObject("evOptions") { put("minimumChargingRateKw", 50) }
                },
            )
            parseChargers(reply, fastOnly = false).forEach { found[it.id] = it }
        }
        return found.values
            .map { it.copy(distanceKm = TripMath.milesBetween(lat to lon, it.lat to it.lon) * 1.609344) }
            .sortedBy { it.distanceKm }
    }

    /** Places to eat within walking distance of a point, nearest first. */
    suspend fun eateries(lat: Double, lon: Double): List<Eatery> = parseEateries(
        post(
            "https://places.googleapis.com/v1/places:searchNearby",
            "places.id,places.displayName,places.location,places.types",
            buildJsonObject {
                // Every kind a favorite might be; only fast food and favorites are shown.
                put("includedTypes", JsonArray(listOf("restaurant", "fast_food_restaurant", "sandwich_shop", "meal_takeaway", "cafe", "coffee_shop").map(::JsonPrimitive)))
                put("maxResultCount", 20)
                put("rankPreference", "DISTANCE")
                putJsonObject("locationRestriction") {
                    putJsonObject("circle") {
                        putJsonObject("center") { put("latitude", lat); put("longitude", lon) }
                        put("radius", FoodMath.MAX_MILES * 1609.344)
                    }
                }
            },
        ),
    )

    companion object {
        private const val NEARBY_MILES = 10.0

        /** About this much road per search. */
        private const val STRETCH_MILES = 130.0

        fun identity(context: Context): AppIdentity? = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val cert = info.signingInfo!!.apkContentsSigners.first().toByteArray()
            AppIdentity(context.packageName, MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) })
        }.getOrNull()

        fun errorText(code: Int, body: JsonObject?): String {
            val said = ((body?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
            return when {
                code == 429 -> "Google says today's limit for your key is used up. Try again tomorrow."
                said != null -> "Google refused the request: $said"
                else -> "Google returned error $code."
            }
        }

        fun parseRoad(root: JsonObject): Road {
            val route = (root["routes"] as? JsonArray)?.firstOrNull() as? JsonObject
                ?: throw ApiException(null, "No driving route was found between those places.")
            val line = ((route["polyline"] as JsonObject)["encodedPolyline"] as JsonPrimitive).content
            val legs = (route["legs"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("distanceMeters") as? JsonPrimitive)?.content?.toDoubleOrNull()?.div(1609.344) }
            return Road(
                points = decode(line),
                miles = (route["distanceMeters"] as JsonPrimitive).content.toDouble() / 1609.344,
                minutes = (route["duration"] as JsonPrimitive).content.removeSuffix("s").toDouble() / 60,
                legs = legs.takeIf { it.size > 1 }.orEmpty(),
            )
        }

        fun parsePredictions(root: JsonObject): List<Prediction> =
            (root["suggestions"] as? JsonArray).orEmpty().mapNotNull { s ->
                val p = (s as? JsonObject)?.get("placePrediction") as? JsonObject ?: return@mapNotNull null
                val format = p["structuredFormat"] as? JsonObject
                fun text(k: String) = ((format?.get(k) as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
                Prediction(
                    placeId = (p["placeId"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                    name = text("mainText") ?: return@mapNotNull null,
                    detail = text("secondaryText"),
                )
            }

        fun parseEateries(root: JsonObject): List<Eatery> = (root["places"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val at = o["location"] as? JsonObject ?: return@mapNotNull null
            val types = (o["types"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            Eatery(
                placeId = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                name = (((o["displayName"] as? JsonObject)?.get("text")) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                lat = (at["latitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null,
                lon = (at["longitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null,
                fast = "fast_food_restaurant" in types || "sandwich_shop" in types,
            )
        }

        /** [fastOnly] leaves out every plug the car can't fast charge from; otherwise Level 2 counts too. */
        fun parseChargers(root: JsonObject, fastOnly: Boolean = true): List<Station> =
            (root["places"] as? JsonArray).orEmpty().mapNotNull { station(it, fastOnly) }

        private fun station(e: JsonElement, fastOnly: Boolean): Station? {
            val o = e as? JsonObject ?: return null
            val at = o["location"] as? JsonObject ?: return null
            fun number(from: JsonObject, k: String) = (from[k] as? JsonPrimitive)?.doubleOrNull
            val name = (((o["displayName"] as? JsonObject)?.get("text")) as? JsonPrimitive)?.contentOrNull ?: "Charging station"
            val plugs = ((o["evChargeOptions"] as? JsonObject)?.get("connectorAggregation") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            // Only the plugs this car can use.
            val usable = plugs.mapNotNull { p ->
                val type = when ((p["type"] as? JsonPrimitive)?.contentOrNull) {
                    "EV_CONNECTOR_TYPE_CCS_COMBO_1" -> "CCS"
                    "EV_CONNECTOR_TYPE_TESLA", "EV_CONNECTOR_TYPE_NACS" -> "Tesla (NACS)"
                    "EV_CONNECTOR_TYPE_J1772" -> if (fastOnly) return@mapNotNull null else "J1772"
                    else -> return@mapNotNull null
                }
                val kw = number(p, "maxChargeRateKw")
                if (fastOnly && kw != null && kw < 50) null else Triple(type, kw, p)
            }
            if (usable.isEmpty()) return null
            val free = usable.mapNotNull { number(it.third, "availableCount")?.toInt() }
            val total = usable.sumOf { number(it.third, "count")?.toInt() ?: 0 }
            val kw = usable.mapNotNull { it.second }.maxOrNull()
            val updated = usable.mapNotNull { (it.third["availabilityLastUpdateTime"] as? JsonPrimitive)?.contentOrNull }
                .mapNotNull { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }.maxOrNull()
            return Station(
                id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return null,
                name = name,
                address = (o["formattedAddress"] as? JsonPrimitive)?.contentOrNull,
                network = networkIn(name),
                lat = number(at, "latitude") ?: return null,
                lon = number(at, "longitude") ?: return null,
                distanceKm = null,
                maxKw = kw,
                speed = null,
                available = free.takeIf { it.isNotEmpty() }?.sum(),
                total = total.takeIf { it > 0 },
                outOfService = usable.sumOf { number(it.third, "outOfServiceCount")?.roundToInt() ?: 0 },
                price = null,
                phone = null,
                chargers = usable.map { (type, rate, p) ->
                    Charger(null, "${number(p, "count")?.toInt() ?: 1} × $type", listOf(Connector(listOf(type), rate, null, null)), null)
                },
                dc = fastOnly || (kw?.let { it >= 50 } ?: usable.any { it.first == "CCS" }),
                statusAt = updated,
            )
        }

        /** Google doesn't say which network a station is on, but its name usually does. */
        fun networkIn(name: String): String? {
            val words = " " + name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() + " "
            return TripMath.COMMON_NETWORKS.firstOrNull { network ->
                val plain = network.removeSuffix(" Network").lowercase()
                " $plain " in words || (plain.contains(' ') && " ${plain.replace(" ", "")} " in words) ||
                    (plain == "rivian adventure" && " rivian " in words)
            }
        }

        /** Cuts a long road into stretches, thinned so each fits in a request. */
        fun stretches(road: Road): List<List<Pair<Double, Double>>> {
            val count = kotlin.math.ceil(road.miles / STRETCH_MILES).toInt().coerceIn(1, 12)
            val dense = TripMath.sample(road, count * 200 + 1).map { it.second }
            return (0 until count).map { dense.subList(it * 200, it * 200 + 201) }
        }

        /** Google's encoded polyline format. */
        fun encode(points: List<Pair<Double, Double>>): String = buildString {
            var lastLat = 0
            var lastLon = 0
            fun write(delta: Int) {
                var v = if (delta < 0) (delta shl 1).inv() else delta shl 1
                while (v >= 0x20) {
                    append(((0x20 or (v and 0x1f)) + 63).toChar())
                    v = v shr 5
                }
                append((v + 63).toChar())
            }
            points.forEach { (lat, lon) ->
                val a = (lat * 1e5).roundToInt()
                val b = (lon * 1e5).roundToInt()
                write(a - lastLat)
                write(b - lastLon)
                lastLat = a
                lastLon = b
            }
        }

        fun decode(line: String): List<Pair<Double, Double>> {
            val out = mutableListOf<Pair<Double, Double>>()
            var i = 0
            var lat = 0
            var lon = 0
            fun read(): Int {
                var shift = 0
                var result = 0
                do {
                    val b = line[i++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                } while (b >= 0x20 && i < line.length)
                return if (result and 1 != 0) (result shr 1).inv() else result shr 1
            }
            while (i < line.length) {
                lat += read()
                lon += read()
                out += lat / 1e5 to lon / 1e5
            }
            return out
        }
    }
}
