package io.github.alamo3.openblue.api

import io.github.alamo3.openblue.data.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Client for the Hyundai USA Bluelink API (https://api.telematics.hyundaiusa.com).
 *
 * This is a completely different backend from the Canadian "tods" API in [BluelinkClient]:
 * OAuth token login at /v2/ac/oauth/token, vehicles from enrollment/details, commands under
 * /ac/v2/rcs/... and /ac/v2/evc/..., and the account PIN sent as a plain header
 * (there is no vrfypin/pAuth exchange in the US). Behaviour mirrors the USA implementation
 * of hyundai_kia_connect_api, cross-checked against the BlueDeck Android app.
 *
 * Status responses are translated into the Canada-shaped JSON that the app's UI parser
 * (StatusModel) already understands, so no UI changes are needed to display them.
 *
 * Gemini-drafted 2026-11-09 from US_CLIENT_SPEC_FOR_GEMINI.md; reviewed and corrected by Muse
 * (auth error codes, refresh fallback rules, gen-2 seat key names, climate body shapes,
 * polling service types, removal of shadow JSON helpers that clashed with JsonUtil).
 */
class UsaBluelinkClient(private val store: SecureStore) {

    companion object {
        // Public client credentials embedded in the official MyHyundai app, as published in
        // hyundai_kia_connect_api (HyundaiBlueLinkApiUSA.API_HEADERS) and BlueDeck
        // (BluelinkConstants.CLIENT_ID / CLIENT_SECRET). Not user credentials.
        private const val US_CLIENT_ID = "m66129Bb-em93-SPAHYN-bZ91-am4540zp19920"
        private const val US_CLIENT_SECRET = "v558o935-6nne-423i-baa8"

        // Mobile-app identity the US gateway expects on API calls (from BlueDeck's working
        // Android client, BluelinkConstants.APP_ID). Without it, rcs/* calls are rejected
        // with "Please check to see that all required fields are populated and try again."
        private const val US_APP_ID = "14d5efbe-c194-4a5c-af66-e0ba8c8f4c80"

        private const val HOST = "https://api.telematics.hyundaiusa.com"
        private const val TOKEN_URL = "$HOST/v2/ac/oauth/token"
        private const val API_BASE = "$HOST/ac/v2/"

        // "400" included: the OAuth endpoint answers bad grants/credentials with HTTP 400
        // (error/error_description body, no errorCode), which request() surfaces as code "400".
        private val HARD_AUTH_CODES = setOf("400", "401", "403", "invalid_grant", "invalid_token")
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json".toMediaType()

    /** regid -> vehicleDetails object from the last enrollment fetch. */
    private val detailsCache = ConcurrentHashMap<String, JsonObject>().apply {
        runCatching {
            store.usDetails?.let { raw ->
                Json.parseToJsonElement(raw).jsonObject.forEach { (id, d) -> (d as? JsonObject)?.let { put(id, it) } }
            }
        }
    }

    /** Whether [detailsCache] was fetched by this client, not just read back from the last time. */
    @Volatile private var detailsFresh = false

    /** transactionId -> getRunningStatus service_type, set when a command is sent. */
    private val serviceTypes = ConcurrentHashMap<String, String>()

    /**
     * Diagnostic breadcrumb (v2): a one-line summary of the most recent status fetch or
     * command poll, including the server's own fields. The ViewModel appends it to failure
     * notes so a screenshot shows what Hyundai actually answered. Never holds credentials.
     */
    @Volatile var lastDiag: String? = null

    /** Coordinates captured from a status envelope, when Hyundai includes them. */
    @Volatile var lastStatusCoord: CarLocation? = null
        private set

    private fun diag(tag: String, body: JsonObject) {
        val keys = body.keys.take(14).joinToString(",")
        val bits = listOfNotNull(
            body.str("errorCode")?.let { "errorCode=$it" },
            body.str("errorMessage")?.let { "errorMessage=$it" },
            body.str("status")?.let { "status=$it" },
            body.str("isBlueLinkServicePinValid")?.let { "pinValid=$it" },
        ).joinToString(" ")
        lastDiag = "$tag keys=[$keys] $bits".take(400)
    }

    private class Reply(val body: JsonObject, val headers: Headers)

    private fun offsetHours(): String =
        (TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000).toString()

    /**
     * One HTTP call. Throws ApiException on the US error envelope ({errorCode, errorMessage,...})
     * or on a non-2xx HTTP status (code = the HTTP status as a string). A 200 with an empty
     * body is success and parses to an empty JsonObject — several US commands answer that way.
     */
    private suspend fun request(
        method: String,
        fullUrl: String,
        body: JsonObject?,
        extraHeaders: Map<String, String>,
    ): Reply = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(fullUrl)
            .header("Content-Type", "application/json")
            .header("client_id", US_CLIENT_ID)
            .header("clientSecret", US_CLIENT_SECRET)
            .header("appId", US_APP_ID)
            .header("deviceType", "Android")
            .header("from", "SPA")
            .header("to", "ISS")
            .header("language", "0")
            .header("brandIndicator", "H")
            .header("encryptFlag", "false")
            .header("offset", offsetHours())
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        if (method == "GET") {
            builder.get()
        } else {
            // A null body means "send no body at all" (e.g. charge start/stop), like the
            // reference clients do; an empty {} would be a different request.
            builder.post(body?.toString()?.toRequestBody(jsonMedia) ?: ByteArray(0).toRequestBody(null))
        }

        try {
            executeCall(builder)
        } catch (e: java.io.IOException) {
            // Transport-level failure (timeout, reset, DNS): record the exact cause so the
            // failure note can name it instead of a generic "couldn't reach".
            lastDiag = "io ${e.javaClass.simpleName}: ${e.message}"
            throw e
        }
    }

    private fun executeCall(builder: Request.Builder): Reply {
        val resp = http.newCall(builder.build()).execute()
        try {
            val text = resp.body?.string().orEmpty()
            val parsed = if (text.isBlank()) {
                JsonObject(emptyMap())
            } else {
                try {
                    Json.parseToJsonElement(text).jsonObject
                } catch (e: Exception) {
                    JsonObject(emptyMap())
                }
            }
            checkError(parsed)
            if (!resp.isSuccessful) {
                throw ApiException(resp.code.toString(), "Hyundai USA request failed (HTTP ${resp.code})")
            }
            return Reply(parsed, resp.headers)
        } finally {
            resp.close()
        }
    }

    /** The US error envelope; 502 is a transient HATA backend failure, never an auth failure. */
    private fun checkError(body: JsonObject) {
        // A refused PIN comes back in the command body, sometimes without an errorCode.
        if ((body["isBlueLinkServicePinValid"] as? JsonPrimitive)?.contentOrNull == "false") {
            val msg = body.str("invalidAttemptMessage") ?: "That PIN wasn't accepted"
            val left = body.int("remainingAttemptCount")
            throw ApiException("pin", if (left != null) "$msg ($left attempts left)" else msg)
        }
        val raw = body["errorCode"] as? JsonPrimitive ?: return
        val code = raw.contentOrNull ?: return
        if (code.isBlank() || code == "0") return
        val desc = body.str("errorMessage") ?: body.str("errorSubMessage") ?: "Request failed"
        val where = listOfNotNull(body.str("systemName"), body.str("functionName"))
            .joinToString("/").takeIf { it.isNotBlank() }
        val full = if (where != null) "$desc [$where]" else desc
        if (code == "502") throw ApiException("502", "$full (temporary server problem — try again)")
        throw ApiException(code, full)
    }

    private fun authedHeaders(): Map<String, String> {
        val h = mutableMapOf(
            "username" to (store.username.orEmpty()),
            "accessToken" to (store.accessToken.orEmpty()),
            // BlueDeck (the working Android client) names this header with an underscore;
            // the Python client uses accessToken. Send both — the gateway reads one of them.
            "access_token" to (store.accessToken.orEmpty()),
        )
        store.pin?.takeIf { it.isNotBlank() }?.let { h["blueLinkServicePin"] = it }
        return h
    }

    private fun vehicleHeaders(vehicleId: String): Map<String, String> {
        val details = detailsCache[vehicleId]
        val vin = details?.str("vin") ?: store.vehicle?.takeIf { it.id == vehicleId }?.vin.orEmpty()
        val gen = details?.str("vehicleGeneration") ?: "2"
        return authedHeaders() + mapOf(
            "registrationId" to vehicleId,
            "gen" to gen,
            "vin" to vin,
            "APPCLOUD-VIN" to vin,
        )
    }

    // ------------------------------------------------------------------ auth

    /**
     * POST /v2/ac/oauth/token with username+password. Stores the access/refresh tokens.
     * The US flow has no OTP step of its own; if Hyundai demands device verification we
     * surface the official-app workaround instead of an OTP screen.
     */
    suspend fun login(username: String, password: String): LoginResult {
        val reply = try {
            request(
                "POST", TOKEN_URL,
                buildJsonObject { put("username", username); put("password", password) },
                emptyMap(),
            )
        } catch (e: ApiException) {
            throw when (e.code) {
                "400", "401" -> ApiException("auth", "Wrong email or password for MyHyundai")
                "403" -> ApiException("auth", "This MyHyundai account is locked — unlock it in the official app, then try again")
                "429" -> ApiException("auth", "Too many sign-in attempts — wait a while and try again")
                else -> {
                    val m = e.message.orEmpty()
                    if (m.contains("otp", true) || m.contains("verification", true)) {
                        ApiException("otp", "Hyundai wants a one-time verification for this account. Sign in once in the official MyHyundai app, then try again here.")
                    } else {
                        e
                    }
                }
            }
        }
        val body = reply.body
        if (body["otpKey"] != null) {
            throw ApiException("otp", "Hyundai wants a one-time verification for this account. Sign in once in the official MyHyundai app, then try again here.")
        }
        saveTokens(body)
        store.username = username
        store.password = password
        return LoginResult.Success
    }

    private fun saveTokens(body: JsonObject) {
        val token = body.str("access_token") ?: throw ApiException("auth", "Login response had no access token")
        store.accessToken = token
        body.str("refresh_token")?.let { store.refreshToken = it }
        val expiresIn = body.int("expires_in") ?: 1800
        store.tokenExpiresAt = System.currentTimeMillis() + (expiresIn - 60) * 1000L
    }

    /**
     * Refresh at the same token endpoint. The US endpoint 400s unless ALL FOUR fields are
     * sent (username + password + grant_type + refresh_token). The refresh token rotates.
     * Hard auth failures fall back to one full login; network/5xx errors keep the session.
     */
    private suspend fun refresh() {
        val u = store.username ?: throw ApiException("auth", "Not signed in")
        val p = store.password ?: throw ApiException("auth", "Not signed in")
        val rt = store.refreshToken ?: throw ApiException("auth", "No refresh token stored")
        try {
            val reply = request(
                "POST", TOKEN_URL,
                buildJsonObject {
                    put("username", u)
                    put("password", p)
                    put("grant_type", "refresh_token")
                    put("refresh_token", rt)
                },
                emptyMap(),
            )
            saveTokens(reply.body)
        } catch (e: ApiException) {
            if (e.code in HARD_AUTH_CODES) {
                login(u, p)
            } else {
                throw e
            }
        }
    }

    private suspend fun <T> authed(block: suspend () -> T): T {
        if (store.accessToken.isNullOrBlank() || store.tokenExpiresAt <= System.currentTimeMillis()) {
            if (!store.refreshToken.isNullOrBlank()) {
                refresh()
            } else {
                val u = store.username ?: throw ApiException("auth", "Not signed in")
                val p = store.password ?: throw ApiException("auth", "Not signed in")
                login(u, p)
            }
        }
        try {
            return block()
        } catch (e: ApiException) {
            if (e.code == "401") {
                refresh()
                return block()
            }
            throw e
        }
    }

    // ------------------------------------------------------------------ vehicles

    /** GET enrollment/details/{username}: the US vehicle list (id = the server regid). */
    suspend fun vehicles(): List<VehicleInfo> = authed {
        val u = store.username ?: throw ApiException("auth", "Not signed in")
        val reply = request("GET", "${API_BASE}enrollment/details/$u", null, authedHeaders())
        if (reply.body["enrolledVehicleDetails"] == null) {
            throw ApiException("auth", "Hyundai USA didn't return any vehicles for this account")
        }
        val result = mutableListOf<VehicleInfo>()
        for (item in reply.body.arr("enrolledVehicleDetails")) {
            val details = (item as? JsonObject)?.get("vehicleDetails") as? JsonObject ?: continue
            if (details.str("enrollmentStatus") == "CANCELLED") continue
            val regid = details.str("regid") ?: continue
            detailsCache[regid] = details
            result += VehicleInfo(
                id = regid,
                nickname = details.str("nickName").orEmpty(),
                model = details.str("modelCode") ?: details.str("series").orEmpty(),
                year = details.str("modelYear").orEmpty(),
                vin = details.str("vin").orEmpty(),
                fuelKindCode = details.str("evStatus") ?: "N",
                kindCode = details.str("modelCode"),
            )
        }
        store.usDetails = JsonObject(detailsCache.toMap()).toString()
        detailsFresh = true
        result
    }

    /** Cached vehicleDetails for [vehicleId], refetching enrollment once if unknown. */
    private suspend fun detailsFor(vehicleId: String): JsonObject {
        detailsCache[vehicleId]?.let { return it }
        vehicles()
        return detailsCache[vehicleId] ?: throw ApiException("vehicle", "That vehicle isn't on this account")
    }

    /** A VehicleInfo rebuilt from cached enrollment details (no network when cached). */
    private suspend fun infoFor(vehicleId: String): VehicleInfo {
        val d = detailsFor(vehicleId)
        return VehicleInfo(
            id = vehicleId,
            nickname = d.str("nickName").orEmpty(),
            model = d.str("modelCode") ?: d.str("series").orEmpty(),
            year = d.str("modelYear").orEmpty(),
            vin = d.str("vin").orEmpty(),
            fuelKindCode = d.str("evStatus") ?: "N",
            kindCode = d.str("modelCode"),
        )
    }

    /** Capabilities from enrollment details, in the shape the UI expects. */
    suspend fun capsFor(vehicle: VehicleInfo): VehicleCaps {
        // The odometer lives here too, so don't settle for the stored copy.
        if (!detailsFresh) vehicles()
        val d = detailsFor(vehicle.id)
        val seatConfigs = d.at("seatConfigurations.seatConfigs") as? kotlinx.serialization.json.JsonArray
        val seatOptions: List<Int?> = if (seatConfigs == null) {
            listOf(null, null, null, null)
        } else {
            (1..4).map { loc ->
                val seat = seatConfigs.firstOrNull {
                    (it as? JsonObject)?.int("seatLocationID") == loc
                } as? JsonObject ?: return@map null
                usSeatOption(seat)
            }
        }
        return VehicleCaps(
            genType = d.str("vehicleGeneration") ?: "2",
            genHeader = null,
            hvacTempType = if (vehicle.fuelKindCode == "E") 1 else 0,
            strgWhlHeatingOption = if (d.bool("steeringWheelHeatCapable") == true) 1 else 0,
            seatOptions = seatOptions,
            photoUrl = null,
            trim = null,
            odometer = d.dbl("odometer"),
            odometerUnit = 3,
            hasSvm = true,
            modelCode = d.str("modelCode"),
            listsStore = false,
            storeUrlEn = null,
            storeUrlFr = null,
        )
    }

    // ------------------------------------------------------------------ status

    /** GET rcs/rvs/vehicleStatus (cached copy), translated to the Canada status shape. */
    suspend fun cachedStatus(vehicleId: String): JsonObject = authed { fetchStatus(vehicleId, refresh = false) }

    /**
     * For Settings > Show raw vehicle data: the stored status exactly as Hyundai USA sends it,
     * before translation, so fields the app doesn't read yet are visible. Doesn't wake the car.
     * The caller must pass it through [Redact] before showing it.
     */
    suspend fun rawData(vehicleId: String): JsonObject = authed {
        val details = detailsFor(vehicleId)
        val headers = vehicleHeaders(vehicleId) + mapOf("REFRESH" to "false")
        val reply = request("GET", "${API_BASE}rcs/rvs/vehicleStatus", null, headers)
        shareableData(reply.body, details)
    }

    /** Recent drives with the energy each used (EVs only). */
    suspend fun tripDetails(vehicleId: String): JsonObject = authed {
        detailsFor(vehicleId)
        val headers = vehicleHeaders(vehicleId) + mapOf("userId" to store.username.orEmpty())
        request("GET", "${API_BASE}ts/alerts/maintenance/evTripDetails", null, headers).body
    }

    /** GET rcs/rvs/vehicleStatus with REFRESH: true (wakes the car — use sparingly). */
    suspend fun liveStatus(vehicleId: String): JsonObject = authed { fetchStatus(vehicleId, refresh = true) }

    private suspend fun fetchStatus(vehicleId: String, refresh: Boolean): JsonObject {
        // After a process restart the details cache is empty and the vin/gen headers would
        // go out blank; enrollment is one call and is cached for the process lifetime.
        if (!detailsCache.containsKey(vehicleId)) detailsFor(vehicleId)
        val vh0 = vehicleHeaders(vehicleId)
        lastDiag = "sent vinLen=${vh0["vin"]?.length ?: 0} gen=${vh0["gen"]} regLen=${vh0["registrationId"]?.length ?: 0} pinSet=${!store.pin.isNullOrBlank()} tokSet=${!store.accessToken.isNullOrBlank()}"
        val headers = vh0 + mapOf("REFRESH" to if (refresh) "true" else "false")
        val reply = request("GET", "${API_BASE}rcs/rvs/vehicleStatus", null, headers)
        diag(if (refresh) "liveStatus" else "cachedStatus", reply.body)
        val vs = (reply.body["vehicleStatus"] as? JsonObject) ?: reply.body
        // Coordinates can ride outside vehicleStatus (a locationAccessInfo
        // block). Capture them so the view model can seed the map without
        // spending a rate-limited findMyCar call.
        extractCoord(reply.body)?.let { lastStatusCoord = it }
        (reply.body["locationAccessInfo"] as? JsonObject)?.let { lai ->
            lastDiag = (lastDiag ?: "") + " | lai keys=[${lai.keys.take(10).joinToString(",")}]"
        }
        val out = translateStatus(vs, infoFor(vehicleId))
        val ev = out["evStatus"] as? JsonObject
        if (ev?.int("batteryStatus") == null) {
            lastDiag = (lastDiag ?: "") + " | translated evKeys=[${ev?.keys?.take(14)?.joinToString(",")}] batteryStatus missing"
        }
        return out
    }

    /**
     * US vehicleStatus -> the shape StatusModel parses. Most fields pass through untouched;
     * the patches are: doorLock normalised to a boolean, lastStatusDate in yyyyMMddHHmmss,
     * gen-2 seat block renamed to seatHeaterVentInfo (fl/fr -> drv/ast), tire warnings renamed
     * from tirePressureWarningLamp* to tirePressureLamp*, and airTemp converted from a
     * Fahrenheit string to the Canada hex-table encoding the UI decodes.
     */
    private fun translateStatus(vs: JsonObject, vehicle: VehicleInfo): JsonObject {
        val out = vs.toMutableMap()

        val locked = vs.bool("doorLock")
            ?: when (vs.str("doorLockStatus")?.uppercase()) {
                "TRUE", "LOCKED", "1" -> true
                "FALSE", "UNLOCKED", "0" -> false
                else -> null
            }
        if (locked != null) out["doorLock"] = JsonPrimitive(locked)

        vs.str("dateTime")?.let { dt ->
            val cleaned = dt.filter { it.isDigit() }
            if (cleaned.length >= 14) out["lastStatusDate"] = JsonPrimitive(cleaned.substring(0, 14))
        }

        if (vs["seatHeaterVentInfo"] == null) {
            (vs["seatHeaterVentState"] as? JsonObject)?.let { seats ->
                out["seatHeaterVentInfo"] = buildJsonObject {
                    seats["flSeatHeatState"]?.let { put("drvSeatHeatState", it) }
                    seats["frSeatHeatState"]?.let { put("astSeatHeatState", it) }
                    seats["rlSeatHeatState"]?.let { put("rlSeatHeatState", it) }
                    seats["rrSeatHeatState"]?.let { put("rrSeatHeatState", it) }
                }
            }
        }

        (vs["tirePressureLamp"] as? JsonObject)?.let { lamp ->
            fun warn(name: String) = lamp.bool("tirePressureWarningLamp$name") == true
            val fl = warn("FrontLeft")
            val fr = warn("FrontRight")
            val rl = warn("RearLeft")
            val rr = warn("RearRight")
            val all = warn("All") || fl || fr || rl || rr
            out["tirePressureLamp"] = buildJsonObject {
                put("tirePressureLampAll", if (all) 1 else 0)
                put("tirePressureLampFL", if (fl) 1 else 0)
                put("tirePressureLampFR", if (fr) 1 else 0)
                put("tirePressureLampRL", if (rl) 1 else 0)
                put("tirePressureLampRR", if (rr) 1 else 0)
            }
        }

        val table = TempTables.forVehicle(1, vehicle.model, vehicle.fuelKindCode)
        when (val raw = vs.str("airTemp.value")?.uppercase()) {
            null, "OFF" -> out.remove("airTemp")
            "LO" -> table.minByOrNull { it.celsiusValue ?: Double.MAX_VALUE }?.let { e ->
                out["airTemp"] = buildJsonObject { put("value", e.hex); put("unit", 0); put("hvacTempType", 1) }
            }
            "HI" -> table.maxByOrNull { it.celsiusValue ?: Double.MIN_VALUE }?.let { e ->
                out["airTemp"] = buildJsonObject { put("value", e.hex); put("unit", 0); put("hvacTempType", 1) }
            }
            else -> raw.toDoubleOrNull()?.let { f ->
                val entry = table.firstOrNull { it.fahrenheit == f.roundToInt().toString() }
                    ?: TempTables.nearest(table, (f - 32.0) * 5.0 / 9.0)
                out["airTemp"] = buildJsonObject { put("value", entry.hex); put("unit", 0); put("hvacTempType", 1) }
            }
        }

        if (vs["defrost"] == null) {
            vs.str("defrostStatus")?.let { out["defrost"] = JsonPrimitive(it.equals("true", true) || it == "1") }
        }

        return JsonObject(out)
    }

    /**
     * Location: coordinates already inside the status when present, else
     * GET rcs/rfc/findMyCar (rate-limited server-side; errors surface as ApiException).
     */
    suspend fun locate(vehicleId: String): CarLocation = authed {
        val status = fetchStatus(vehicleId, refresh = false)
        val loc = status["vehicleLocation"] as? JsonObject
        val coord = (loc?.get("coord") as? JsonObject) ?: loc
        val lat = coord?.dbl("lat")
        val lon = coord?.dbl("lon")
        if (lat != null && lon != null && !(lat == 0.0 && lon == 0.0)) {
            return@authed CarLocation(
                lat = lat,
                lon = lon,
                heading = loc?.dbl("head") ?: loc?.dbl("heading"),
                time = loc?.str("time"),
                fetchedAt = System.currentTimeMillis(),
            )
        }
        val reply = request("GET", "${API_BASE}rcs/rfc/findMyCar", null, vehicleHeaders(vehicleId))
        val c = (reply.body["coord"] as? JsonObject) ?: reply.body
        val flat = c.dbl("lat") ?: throw ApiException("location", "Hyundai USA didn't return a location")
        val flon = c.dbl("lon") ?: throw ApiException("location", "Hyundai USA didn't return a location")
        // Hyundai answers with a (0, 0) placeholder when find-my-car is
        // rate-limited; never save it as the car's position.
        if (flat == 0.0 && flon == 0.0) {
            throw ApiException("location", "Hyundai USA returned a placeholder location — try again in a bit")
        }
        CarLocation(
            lat = flat,
            lon = flon,
            heading = reply.body.dbl("head") ?: reply.body.dbl("heading"),
            time = null,
            fetchedAt = System.currentTimeMillis(),
        )
    }

    /**
     * Best-effort coordinate probe over a status envelope: vehicleStatus.coord,
     * vehicleStatus.vehicleLocation.coord, or the locationAccessInfo block.
     * (0, 0) placeholders are rejected.
     */
    private fun extractCoord(env: JsonObject): CarLocation? {
        val vs = (env["vehicleStatus"] as? JsonObject) ?: env
        val candidates = listOfNotNull(
            vs["coord"] as? JsonObject,
            (vs["vehicleLocation"] as? JsonObject)?.get("coord") as? JsonObject,
            vs["vehicleLocation"] as? JsonObject,
            (env["locationAccessInfo"] as? JsonObject)?.get("coord") as? JsonObject,
            env["locationAccessInfo"] as? JsonObject,
        )
        for (cand in candidates) {
            val lat = cand.dbl("lat") ?: cand.dbl("latitude")
            val lon = cand.dbl("lon") ?: cand.dbl("lng") ?: cand.dbl("longitude")
            if (lat != null && lon != null && !(lat == 0.0 && lon == 0.0)) {
                return CarLocation(lat, lon, heading = cand.dbl("head") ?: cand.dbl("heading"),
                    time = cand.str("time"), fetchedAt = System.currentTimeMillis())
            }
        }
        return null
    }

    // ------------------------------------------------------------------ surround view

    /** Asks the car for new surround-view photos (svm/findMyCarSVM); they arrive a minute or so later. */
    suspend fun requestSurroundView(vehicleId: String) {
        val pin = store.pin ?: throw ApiException(null, "No Bluelink PIN saved")
        authed {
            val details = detailsFor(vehicleId)
            val body = buildJsonObject {
                put("vin", details.str("vin").orEmpty())
                put("username", store.username.orEmpty())
                put("gen", details.str("vehicleGeneration") ?: "2")
                put("blueLinkServicePin", pin)
            }
            request("POST", "${API_BASE}svm/findMyCarSVM", body, vehicleHeaders(vehicleId))
        }
    }

    /** The latest photos Hyundai is holding for the car (svm/getSVMDetails). */
    suspend fun lastSurroundView(vehicleId: String): List<SvmCapture> = authed {
        detailsFor(vehicleId)
        val reply = request("GET", "${API_BASE}svm/getSVMDetails", null, vehicleHeaders(vehicleId))
        parseSurroundView(reply.body) { runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }.getOrNull() }
    }

    // ------------------------------------------------------------------ commands

    /** The transaction id rides in response headers, not the body (and may be absent). */
    private fun extractTid(headers: Headers): String {
        for (name in listOf("tmsTid", "transactionId", "Xid")) {
            headers[name]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return ""
    }

    private suspend fun command(
        vehicleId: String,
        path: String,
        body: JsonObject?,
        serviceType: String = "REMOTE_POLL",
    ): String {
        // The gen and vin headers come from enrollment. Without this, a command sent from a fresh
        // process (the widget) that didn't look them up itself went out as a gen-2 car's.
        detailsFor(vehicleId)
        val reply = request("POST", API_BASE + path, body, vehicleHeaders(vehicleId))
        diag("cmd $path", reply.body)
        val tid = extractTid(reply.headers)
        if (tid.isNotBlank()) serviceTypes[tid] = serviceType
        return tid
    }

    private suspend fun userVinBody(vehicleId: String): JsonObject = buildJsonObject {
        put("userName", store.username.orEmpty())
        put("vin", detailsFor(vehicleId).str("vin").orEmpty())
    }

    /** POST rcs/rdo/off — lock. */
    suspend fun lock(vehicleId: String): String = authed { command(vehicleId, "rcs/rdo/off", userVinBody(vehicleId)) }

    /** POST rcs/rdo/on — unlock. */
    suspend fun unlock(vehicleId: String): String = authed { command(vehicleId, "rcs/rdo/on", userVinBody(vehicleId)) }

    /**
     * Climate start: EV -> POST evc/fatc/start, ICE/PHEV -> POST rcs/rsc/start.
     * Gen-2 EVs take a minimal body (no duration, no seat block — the car rejects them);
     * gen-3 EVs add duration + seats; ICE always takes the full body with a numeric temp.
     */
    suspend fun startClimate(vehicle: VehicleInfo, s: ClimateSettings): String = authed {
        val gen = detailsFor(vehicle.id).str("vehicleGeneration") ?: "2"
        val isEv = vehicle.fuelKindCode == "E"
        // The same °F label the app shows for this step (74 for 23 °C; converting exactly gives 73).
        val table = TempTables.forVehicle(if (isEv) 1 else 0, vehicle.model, vehicle.fuelKindCode)
        val tempF = TempTables.fahrenheitFor(s.tempC, table).toInt().coerceIn(62, 82)
        val body = when {
            isEv && gen == "2" -> buildJsonObject {
                put("airCtrl", if (s.climateOn) 1 else 0)
                putJsonObject("airTemp") { put("value", tempF.toString()); put("unit", 1) }
                put("defrost", s.defrost)
                put("heating1", s.heating)
            }
            isEv -> buildJsonObject {
                put("airCtrl", if (s.climateOn) 1 else 0)
                putJsonObject("airTemp") { put("value", tempF.toString()); put("unit", 1) }
                put("defrost", s.defrost)
                put("heating1", s.heating)
                put("igniOnDuration", s.durationMin)
                putJsonObject("seatHeaterVentInfo") {
                    put("drvSeatHeatState", s.driverSeat)
                    put("astSeatHeatState", s.passengerSeat)
                    put("rlSeatHeatState", s.rearLeftSeat)
                    put("rrSeatHeatState", s.rearRightSeat)
                }
            }
            else -> buildJsonObject {
                put("Ims", 0)
                put("airCtrl", if (s.climateOn) 1 else 0)
                putJsonObject("airTemp") { put("unit", 1); put("value", tempF) }
                put("defrost", s.defrost)
                put("heating1", s.heating)
                put("igniOnDuration", s.durationMin)
                putJsonObject("seatHeaterVentInfo") {
                    put("drvSeatHeatState", s.driverSeat)
                    put("astSeatHeatState", s.passengerSeat)
                    put("rlSeatHeatState", s.rearLeftSeat)
                    put("rrSeatHeatState", s.rearRightSeat)
                }
                put("username", store.username.orEmpty())
                put("vin", vehicle.id)
            }
        }
        command(vehicle.id, if (isEv) "evc/fatc/start" else "rcs/rsc/start", body)
    }

    /** Climate stop: EV -> POST evc/fatc/stop, ICE/PHEV -> POST rcs/rsc/stop. No body. */
    suspend fun stopClimate(vehicleId: String): String = authed {
        val isEv = detailsFor(vehicleId).str("evStatus") == "E"
        command(vehicleId, if (isEv) "evc/fatc/stop" else "rcs/rsc/stop", null)
    }

    /** POST evc/charge/start — no body. */
    suspend fun startCharge(vehicleId: String): String = authed { command(vehicleId, "evc/charge/start", null) }

    /** POST evc/charge/stop — no body. */
    suspend fun stopCharge(vehicleId: String): String = authed { command(vehicleId, "evc/charge/stop", null) }

    /** POST evc/charge/targetsoc/set (plugType 0 = DC, 1 = AC in this list only). */
    suspend fun setChargeLimits(vehicleId: String, ac: Int, dc: Int): String = authed {
        command(
            vehicleId, "evc/charge/targetsoc/set",
            buildJsonObject {
                putJsonArray("targetSOClist") {
                    add(buildJsonObject { put("plugType", 0); put("targetSOClevel", dc) })
                    add(buildJsonObject { put("plugType", 1); put("targetSOClevel", ac) })
                }
            },
        )
    }

    /** What Hyundai answered to the last charge-port attempt, to share when it doesn't work. */
    var portReport: String? = null
        private set

    /**
     * Experimental: no US charge-port request is documented. Tries the likely addresses in turn
     * (the first is what Hyundai Canada uses), stops at the first one accepted and notes each answer.
     * A refused PIN or sign-in stops it at once, so it can't use up PIN attempts.
     */
    suspend fun chargePort(vehicleId: String, open: Boolean): String = authed {
        val paths = if (open) listOf("evc/chportopn", "evc/charge/portdoor/open", "rcs/rcp/open")
        else listOf("evc/chportcls", "evc/charge/portdoor/close", "rcs/rcp/close")
        val lines = mutableListOf<String>()
        portReport = null
        for (path in paths) {
            try {
                val tid = command(vehicleId, path, userVinBody(vehicleId))
                lines += "$path: accepted" + if (tid.isBlank()) " (nothing to track)" else ""
                portReport = lines.joinToString("\n")
                return@authed tid
            } catch (e: ApiException) {
                lines += "$path: ${e.code ?: "?"} ${e.message}".take(200)
                portReport = lines.joinToString("\n")
                if (e.code == "pin" || e.code == "401" || e.code == "502") throw e
            }
        }
        throw ApiException(null, "Hyundai USA didn't accept any of the charge-port requests")
    }

    /** POST rcs/rhl/hnl (horn + lights) or rcs/rhl/light (lights only). */
    suspend fun hornLights(vehicleId: String, horn: Boolean): String = authed {
        command(
            vehicleId,
            if (horn) "rcs/rhl/hnl" else "rcs/rhl/light",
            userVinBody(vehicleId),
            serviceType = if (horn) "HORN_AND_LIGHTS" else "LIGHTS_ONLY",
        )
    }

    /**
     * Polls GET rmt/getRunningStatus every 2 s until the car reports SUCCESS/ERROR or the
     * timeout passes. An empty transaction id means the command was accepted with an
     * empty-body 200 and there is nothing to poll — reported as SUCCESS, and the caller's
     * status refresh shows the result.
     */
    suspend fun awaitResult(vehicleId: String, transactionId: String, timeoutMs: Long = 120_000): CommandResult {
        if (transactionId.isBlank()) return CommandResult.SUCCESS
        val serviceType = serviceTypes.remove(transactionId) ?: "REMOTE_POLL"
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            delay(2_000)
            val headers = vehicleHeaders(vehicleId) + mapOf(
                "tid" to transactionId,
                "login_id" to store.username.orEmpty(),
                "service_type" to serviceType,
            )
            var pollBody: JsonObject? = null
            val status = try {
                val r = authed { request("GET", "${API_BASE}rmt/getRunningStatus", null, headers) }
                pollBody = r.body
                r.body.str("status")?.uppercase()
            } catch (e: ApiException) {
                lastDiag = "poll threw code=${e.code} msg=${e.message}".take(400)
                if (e.code == "pin" || e.code == "auth") return CommandResult.FAILED
                null // transient poll failures (incl. HATA 502) just keep waiting
            }
            if (status == "ERROR" && pollBody != null) diag("poll", pollBody)
            when (status) {
                "SUCCESS" -> return CommandResult.SUCCESS
                "ERROR" -> return CommandResult.FAILED
            }
        }
        return CommandResult.TIMEOUT
    }
}

/**
 * The seatHeatVent option for one entry of the USA seatConfigs. Capabilities arrive as "YES"/"NO",
 * and supportedLevels lists the seat codes it takes ("2,6,8"; 2 is the car's own "off").
 */
internal fun usSeatOption(seat: JsonObject): Int {
    fun yes(key: String) = seat.str(key).equals("YES", ignoreCase = true) || seat.bool(key) == true
    val levels = seat.str("supportedLevels").orEmpty().split(',')
        .mapNotNull { it.trim().toIntOrNull() }.filter { it in 3..8 }.toSet()
    when (levels) {
        setOf(6, 8) -> return 1
        setOf(6, 7, 8) -> return 2
        setOf(3, 5) -> return 3
        setOf(3, 4, 5) -> return 4
        setOf(3, 5, 6, 8) -> return 5
        setOf(3, 4, 5, 6, 7, 8) -> return 6
        setOf(8) -> return 8
        setOf(5, 8) -> return 9
    }
    val heat = yes("heatingCapable")
    val vent = yes("ventCapable")
    return when {
        heat && vent -> 6
        heat -> 2
        vent -> 3
        else -> 0
    }
}

/** The vehicle details worth sharing: what kind of car it is, nothing about its owner. */
private val SHARED_DETAILS = listOf(
    "modelCode", "modelYear", "series", "trim", "color", "evStatus", "vehicleGeneration",
    "odometer", "steeringWheelHeatCapable", "seatConfigurations",
)

/** The status reply plus a short list of vehicle details. The VIN is included so [Redact] can mask it everywhere. */
internal fun shareableData(status: JsonObject, details: JsonObject): JsonObject = buildJsonObject {
    put("vehicleStatusReply", status)
    put("vehicleDetails", JsonObject(details.filterKeys { it in SHARED_DETAILS || it == "vin" }))
}

/** svmDetails[].svmDetail: the JPEG strip (base64), when it was taken and the sizes of its parts. */
internal fun parseSurroundView(body: JsonObject, decode: (String) -> ByteArray?): List<SvmCapture> =
    (body["svmDetails"] as? JsonArray).orEmpty().mapNotNull { entry ->
        val detail = (entry as? JsonObject)?.get("svmDetail") as? JsonObject ?: return@mapNotNull null
        val image = (detail["svmImage"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val bytes = decode(image) ?: return@mapNotNull null
        val time = ((detail["gpsDetail"] as? JsonObject)?.get("time") as? JsonPrimitive)?.contentOrNull
        SvmCapture(
            // Photos are filed by this, so one without a readable time is told apart by its content.
            utcTime = surroundTime(time) ?: "x${bytes.contentHashCode()}",
            jpeg = bytes,
            imageSize = (detail["imageSize"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() },
        )
    }.sortedByDescending { it.utcTime.orEmpty() }

/** To yyyyMMddHHmmss (UTC) from "2026-06-23T12:34:56Z", "Tue, 23 Jun 2026 12:34:56 GMT" or the compact form. */
private fun surroundTime(raw: String?): String? {
    if (raw == null) return null
    runCatching {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val from = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US).apply { timeZone = utc }
        val to = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).apply { timeZone = utc }
        return to.format(from.parse(raw)!!)
    }
    return raw.filter { it.isDigit() }.takeIf { it.length >= 14 }?.take(14)
}
