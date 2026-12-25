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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.ConnectionSpec
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.TlsVersion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Client for Kia Connect in the US (https://api.owners.kia.com), following KiaUvoApiUSA in
 * hyundai_kia_connect_api. Sign-in gives a session id (kept where the other clients keep the access
 * token) and, after a one-time code, an "rmtoken" that lets this phone sign in again without one
 * (kept as the refresh token). Each car has a key that only works with the session it came from.
 * Status is translated into the Canada shape the rest of the app reads. No PIN is used.
 */
class KiaUsaClient(private val store: SecureStore) : UsClient {

    private companion object {
        const val HOST = "api.owners.kia.com"
        const val API = "https://$HOST/apigw/v1/"
        // The public values the official app sends, as published in hyundai_kia_connect_api.
        const val CLIENT_ID = "SPACL716-APL"
        const val SECRET_KEY = "sydnat-9kykci-Kuhtep-h5nK"
        const val SESSION_MS = 23 * 60 * 60 * 1000L
    }

    private class SessionExpired : Exception("Kia Connect session expired")
    private class Reply(val body: JsonObject, val headers: Headers)

    // Kia's gateway only speaks TLS 1.2, with older cipher suites than OkHttp offers by default.
    private val http = OkHttpClient.Builder()
        .connectionSpecs(
            listOf(
                ConnectionSpec.Builder(ConnectionSpec.COMPATIBLE_TLS)
                    .tlsVersions(TlsVersion.TLS_1_2)
                    .allEnabledCipherSuites()
                    .build(),
            ),
        )
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json;charset=utf-8".toMediaType()

    @Volatile override var lastDiag: String? = null

    @Volatile override var lastStatusCoord: CarLocation? = null
        private set

    // ------------------------------------------------------------------ transport

    private fun headers(): Map<String, String> {
        // Kia asks for a new code whenever it sees a new device id, so it never changes.
        val device = store.deviceId.uppercase(Locale.US)
        val now = System.currentTimeMillis()
        val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now))
        return mapOf(
            "content-type" to "application/json;charset=utf-8",
            "accept" to "application/json",
            "accept-language" to "en-US,en;q=0.9",
            "accept-charset" to "utf-8",
            "apptype" to "L",
            "appversion" to "7.22.0",
            "clientid" to CLIENT_ID,
            "clientuuid" to kiaClientUuid(device),
            "from" to "SPA",
            "host" to HOST,
            "language" to "0",
            "offset" to (TimeZone.getDefault().getOffset(now) / 3_600_000).toString(),
            "ostype" to "iOS",
            "osversion" to "15.8.5",
            "phonebrand" to "iPhone",
            "secretkey" to SECRET_KEY,
            "to" to "APIGW",
            "tokentype" to "A",
            "user-agent" to "KIAPrimo_iOS/37 CFNetwork/1335.0.3.4 Darwin/21.6.0",
            "date" to date,
            "deviceid" to device,
        )
    }

    /** One call. [body] null means GET. Kia's own error block is left for the caller to read. */
    private suspend fun send(path: String, body: JsonObject?, extra: Map<String, String>): Reply =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(API + path)
            (headers() + extra).forEach { (k, v) -> builder.header(k, v) }
            if (body == null) builder.get() else builder.post(body.toString().toRequestBody(jsonMedia))
            try {
                http.newCall(builder.build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val parsed = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
                    val summary = "$path HTTP ${resp.code} status=${parsed.str("status.statusCode")} " +
                        "type=${parsed.str("status.errorType")} code=${parsed.str("status.errorCode")} " +
                        "message=${parsed.str("status.errorMessage")} payload=${(parsed?.get("payload") as? JsonObject)?.keys?.take(12)} " +
                        "sid=${resp.headers["sid"] != null}"
                    lastDiag = KiaLog.scrub(summary).take(300)
                    KiaLog.add(summary)
                    if (!resp.isSuccessful) {
                        throw ApiException(resp.code.toString(), "Kia Connect request failed (HTTP ${resp.code})")
                    }
                    Reply(parsed ?: JsonObject(emptyMap()), resp.headers)
                }
            } catch (e: java.io.IOException) {
                lastDiag = "$path ${e.javaClass.simpleName}"
                KiaLog.add("$path ${e.javaClass.simpleName}: ${e.message}")
                throw e
            }
        }

    private fun check(reply: Reply): Reply {
        val code = reply.body.int("status.statusCode") ?: 0
        if (code == 0) return reply
        val error = reply.body.int("status.errorCode")
        if (reply.body.int("status.errorType") == 1 && (error == 1003 || error == 1005)) throw SessionExpired()
        throw ApiException(error?.toString(), reply.body.str("status.errorMessage") ?: "Kia Connect refused the request")
    }

    // ------------------------------------------------------------------ sign-in

    private fun credentials(username: String, password: String, terms: Boolean) = buildJsonObject {
        put("deviceKey", store.deviceId.uppercase(Locale.US))
        put("deviceType", 2)
        putJsonObject("userCredential") { put("userId", username); put("password", password) }
        if (terms) put("tncFlag", 1)
    }

    override suspend fun login(username: String, password: String): LoginResult {
        val remembered = store.refreshToken?.takeIf { store.username.equals(username, ignoreCase = true) }
        val extra = if (remembered != null) mapOf("rmtoken" to remembered) else emptyMap()
        val reply = send("prof/authUser", credentials(username, password, terms = true), extra)
        reply.headers["sid"]?.let { sid ->
            saveSession(sid)
            store.username = username
            store.password = password
            return LoginResult.Success
        }
        val key = reply.body.str("payload.otpKey")
        if (key != null) {
            return LoginResult.NeedsOtp(
                OtpChallenge(
                    // The request id and the code's key, both needed for the next two calls.
                    userInfoUuid = "${reply.headers["xid"].orEmpty()}|$key",
                    account = username,
                    email = reply.body.str("payload.email").orEmpty()
                        .takeIf { reply.body.bool("payload.hasEmail") != false }.orEmpty(),
                    phone = reply.body.str("payload.phone").takeIf { reply.body.bool("payload.hasPhone") == true },
                ),
            )
        }
        if (reply.body.int("status.errorCode") == 1001) {
            throw ApiException("auth", "Wrong email or password for Kia Connect")
        }
        throw ApiException("auth", reply.body.str("status.errorMessage") ?: "Kia Connect didn't start a session")
    }

    private fun otpHeaders(challenge: OtpChallenge): Map<String, String> = mapOf(
        "xid" to challenge.userInfoUuid.substringBefore('|'),
        "otpkey" to challenge.userInfoUuid.substringAfter('|'),
    )

    suspend fun sendOtp(challenge: OtpChallenge, bySms: Boolean): OtpChallenge {
        check(send("cmm/sendOTP", JsonObject(emptyMap()), otpHeaders(challenge) + ("notifytype" to if (bySms) "SMS" else "EMAIL")))
        return challenge.copy(otpKey = challenge.userInfoUuid.substringAfter('|'))
    }

    suspend fun verifyOtp(username: String, password: String, code: String, challenge: OtpChallenge) {
        val verified = check(send("cmm/verifyOTP", buildJsonObject { put("otp", code.trim()) }, otpHeaders(challenge)))
        val sid = verified.headers["sid"]
        val rmtoken = verified.headers["rmtoken"]
        if (sid == null || rmtoken == null) throw ApiException("otp", "Kia didn't accept that code")
        val done = send("prof/authUser", credentials(username, password, terms = false), mapOf("sid" to sid, "rmtoken" to rmtoken))
        val session = done.headers["sid"] ?: throw ApiException("auth", "Kia Connect didn't finish signing in")
        saveSession(session)
        store.refreshToken = rmtoken
        store.username = username
        store.password = password
    }

    private fun saveSession(sid: String) {
        store.accessToken = sid
        store.tokenExpiresAt = System.currentTimeMillis() + SESSION_MS
        store.usDetails = null // Car keys belong to the old session.
    }

    private suspend fun signInAgain() {
        val user = store.username ?: throw ApiException("auth", "Not signed in")
        val pass = store.password ?: throw ApiException("auth", "Not signed in")
        store.accessToken = null
        when (val r = login(user, pass)) {
            is LoginResult.NeedsOtp -> throw OtpRequiredException(r.challenge)
            LoginResult.Success -> Unit
        }
    }

    private suspend fun <T> authed(block: suspend () -> T): T {
        if (store.accessToken.isNullOrBlank() || store.tokenExpiresAt <= System.currentTimeMillis()) signInAgain()
        return try {
            block()
        } catch (e: SessionExpired) {
            signInAgain()
            try {
                block()
            } catch (again: SessionExpired) {
                throw ApiException("auth", "Kia Connect keeps ending the session. Sign out and in again.")
            }
        }
    }

    private fun sid(): Map<String, String> = mapOf("sid" to store.accessToken.orEmpty())

    // ------------------------------------------------------------------ vehicles

    private suspend fun fetchSummary(): List<JsonObject> {
        val reply = check(send("ownr/gvl", null, sid()))
        val list = reply.body.arr("payload.vehicleSummary").filterIsInstance<JsonObject>()
        store.usDetails = JsonObject(list.associateBy { it.str("vehicleIdentifier").orEmpty() }).toString()
        KiaLog.add("vehicles=${list.size} fields=${list.firstOrNull()?.keys} models=${list.map { it.str("modelName") }}")
        return list
    }

    /** This car's entry, with the key for the current session. */
    private suspend fun entry(vehicleId: String): JsonObject {
        val saved = store.usDetails?.let { runCatching { Json.parseToJsonElement(it).jsonObject[vehicleId] as? JsonObject }.getOrNull() }
        return saved
            ?: fetchSummary().firstOrNull { it.str("vehicleIdentifier") == vehicleId }
            ?: throw ApiException("vehicle", "That vehicle isn't on this account")
    }

    private suspend fun carHeaders(vehicleId: String): Map<String, String> =
        sid() + ("vinkey" to entry(vehicleId).str("vehicleKey").orEmpty())

    override suspend fun vehicles(): List<VehicleInfo> = authed { fetchSummary().mapNotNull(::kiaVehicle) }

    override suspend fun capsFor(vehicle: VehicleInfo): VehicleCaps {
        val odometer = authed { info(vehicle.id) }.dbl("vehicleConfig.vehicleDetail.vehicle.mileage")
        return VehicleCaps(
            genType = "3",
            hvacTempType = if (vehicle.fuelKindCode == "E") 1 else 0,
            strgWhlHeatingOption = 1,
            // Front seats: not reported, so everything is offered. Rear seats only heat.
            seatOptions = listOf(null, null, 2, 2),
            odometer = odometer,
            odometerUnit = 3,
            modelCode = vehicle.model,
        )
    }

    // ------------------------------------------------------------------ status

    /** cmm/gvi: what Kia last heard from the car. */
    private suspend fun infoReply(vehicleId: String): Reply {
        val car = carHeaders(vehicleId) // May fetch the key, so before the body is built.
        val body = buildJsonObject {
            putJsonObject("vehicleConfigReq") {
                put("airTempRange", "0"); put("maintenance", "1"); put("seatHeatCoolOption", "0")
                put("vehicle", "1"); put("vehicleFeature", "0")
            }
            putJsonObject("vehicleInfoReq") {
                put("drivingActivty", "0"); put("dtc", "1"); put("enrollment", "1"); put("functionalCards", "0")
                put("location", "1"); put("vehicleStatus", "1"); put("weather", "0")
            }
            putJsonArray("vinKey") { add(JsonPrimitive(car["vinkey"])) }
        }
        return check(send("cmm/gvi", body, car))
    }

    private suspend fun info(vehicleId: String): JsonObject =
        infoReply(vehicleId).body.at("payload.vehicleInfoList.0") as? JsonObject
            ?: throw ApiException(null, "Kia Connect sent no status for this car")

    private suspend fun status(vehicleId: String, fresher: JsonArray?): JsonObject {
        val info = info(vehicleId)
        val entry = entry(vehicleId)
        var targets = fresher
            ?: info.at("lastVehicleInfo.vehicleStatusRpt.vehicleStatus.evStatus.targetSOC") as? JsonArray
        if (targets == null && entry.int("fuelType") == 4) {
            // Some cars only give their charge limits here.
            targets = runCatching {
                check(send("evc/gts", null, carHeaders(vehicleId))).body.at("payload.targetSOClist") as? JsonArray
            }.getOrNull()
        }
        kiaCoord(info)?.let { lastStatusCoord = it }
        val table = TempTables.forVehicle(1, entry.str("modelName").orEmpty(), if (entry.int("fuelType") == 4) "E" else "N")
        return kiaStatus(info, targets, table).also {
            val vs = info.at("lastVehicleInfo.vehicleStatusRpt.vehicleStatus") as? JsonObject
            KiaLog.add("status fields=${vs?.keys} ev=${(vs?.get("evStatus") as? JsonObject)?.keys}")
        }
    }

    override suspend fun cachedStatus(vehicleId: String): JsonObject = authed { status(vehicleId, null) }

    /** rems/rvs wakes the car; the fresh report is then read the usual way. */
    override suspend fun liveStatus(vehicleId: String): JsonObject = authed {
        val reply = check(send("rems/rvs", buildJsonObject { put("requestType", 0) }, carHeaders(vehicleId)))
        val targets = reply.body.at("payload.vehicleStatusRpt.vehicleStatus.evStatus.targetSOC") as? JsonArray
        status(vehicleId, targets)
    }

    override suspend fun rawData(vehicleId: String): JsonObject = authed {
        val reply = infoReply(vehicleId)
        val car = entry(vehicleId)
        buildJsonObject {
            put("vehicleStatusReply", reply.body)
            put("vehicleDetails", JsonObject(car.filterKeys { it in setOf("modelName", "modelYear", "fuelType", "trim", "vin") }))
        }
    }

    override suspend fun locate(vehicleId: String): CarLocation = authed {
        kiaCoord(info(vehicleId)) ?: throw ApiException("location", "Kia Connect didn't report a location")
    }

    // ------------------------------------------------------------------ not offered by Kia here

    private fun missing(what: String): Nothing = throw ApiException(null, "$what isn't available for Kia yet")
    override suspend fun tripDetails(vehicleId: String): JsonObject = missing("Trip energy")
    override suspend fun requestSurroundView(vehicleId: String): Unit = missing("The camera view")
    override suspend fun lastSurroundView(vehicleId: String): List<SvmCapture> = emptyList()
    override suspend fun hornLights(vehicleId: String, horn: Boolean): String = missing("Horn and lights")

    // ------------------------------------------------------------------ commands

    /** Commands answer with an id in the Xid header, which is then polled. */
    private suspend fun command(vehicleId: String, path: String, body: JsonObject?): String = authed {
        val reply = check(send(path, body, carHeaders(vehicleId)))
        reply.headers["Xid"] ?: throw ApiException(null, "Kia Connect didn't accept the command")
    }

    override suspend fun lock(vehicleId: String): String = command(vehicleId, "rems/door/lock", null)
    override suspend fun unlock(vehicleId: String): String = command(vehicleId, "rems/door/unlock", null)
    override suspend fun stopClimate(vehicleId: String): String = command(vehicleId, "rems/stop", null)
    override suspend fun stopCharge(vehicleId: String): String = command(vehicleId, "evc/cancel", null)

    override suspend fun startCharge(vehicleId: String): String =
        command(vehicleId, "evc/charge", buildJsonObject { put("chargeRatio", 100) })

    override suspend fun startClimate(vehicle: VehicleInfo, s: ClimateSettings): String {
        val table = TempTables.forVehicle(if (vehicle.fuelKindCode == "E") 1 else 0, vehicle.model, vehicle.fuelKindCode)
        val tempF = TempTables.fahrenheitFor(s.tempC, table).toInt()
        return command(vehicle.id, "rems/start", kiaClimateBody(s, tempF))
    }

    override suspend fun setChargeLimits(vehicleId: String, ac: Int, dc: Int): String = command(
        vehicleId, "evc/sts",
        buildJsonObject {
            putJsonArray("targetSOClist") {
                add(buildJsonObject { put("plugType", 0); put("targetSOClevel", dc) })
                add(buildJsonObject { put("plugType", 1); put("targetSOClevel", ac) })
            }
        },
    )

    override suspend fun awaitResult(vehicleId: String, transactionId: String, timeoutMs: Long): CommandResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            delay(3_000)
            val done = try {
                authed {
                    val reply = check(send("cmm/gts", buildJsonObject { put("xid", transactionId) }, carHeaders(vehicleId)))
                    kiaCommandDone(reply.body["payload"] as? JsonObject)
                }
            } catch (e: ApiException) {
                if (e.code == "auth") return CommandResult.FAILED
                false // A passing refusal; keep asking.
            } catch (e: java.io.IOException) {
                false
            }
            if (done) return CommandResult.SUCCESS
        }
        return CommandResult.TIMEOUT
    }
}

/** The id Kia derives from the device id (a name-based, version 5 UUID in the DNS namespace). */
internal fun kiaClientUuid(device: String): String {
    val dns = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
    val ns = java.nio.ByteBuffer.allocate(16).putLong(dns.mostSignificantBits).putLong(dns.leastSignificantBits).array()
    val h = java.security.MessageDigest.getInstance("SHA-1").digest(ns + device.toByteArray())
    h[6] = ((h[6].toInt() and 0x0f) or 0x50).toByte()
    h[8] = ((h[8].toInt() and 0x3f) or 0x80).toByte()
    val b = java.nio.ByteBuffer.wrap(h)
    return UUID(b.long, b.long).toString()
}

internal fun kiaVehicle(entry: JsonObject): VehicleInfo? {
    val id = entry.str("vehicleIdentifier") ?: return null
    return VehicleInfo(
        id = id,
        nickname = entry.str("nickName").orEmpty(),
        model = entry.str("modelName").orEmpty(),
        year = entry.str("modelYear").orEmpty(),
        vin = entry.str("vin").orEmpty(),
        fuelKindCode = if (entry.int("fuelType") == 4) "E" else "N",
    )
}

internal fun kiaCoord(info: JsonObject): CarLocation? {
    val lat = info.dbl("lastVehicleInfo.location.coord.lat") ?: return null
    val lon = info.dbl("lastVehicleInfo.location.coord.lon") ?: return null
    if (lat == 0.0 && lon == 0.0) return null
    return CarLocation(lat, lon, heading = info.dbl("lastVehicleInfo.location.head"), fetchedAt = System.currentTimeMillis())
}

/** cmm/gts counts what is still pending; all zeros means the car has answered. */
internal fun kiaCommandDone(payload: JsonObject?): Boolean =
    !payload.isNullOrEmpty() && payload.values.all { (it as? JsonPrimitive)?.content == "0" }

internal fun kiaClimateBody(s: ClimateSettings, tempF: Int): JsonObject = buildJsonObject {
    val rear = s.heating == 1 || s.heating == 2 || s.heating == 4
    val wheel = s.heating == 1 || s.heating == 3 || s.heating == 4
    putJsonObject("remoteClimate") {
        putJsonObject("airTemp") {
            put("unit", 1)
            put("value", if (tempF < 62) "LOW" else if (tempF > 82) "HIGH" else tempF.toString())
        }
        put("airCtrl", s.climateOn)
        put("defrost", s.defrost)
        putJsonObject("heatingAccessory") {
            put("rearWindow", if (rear) 1 else 0)
            put("sideMirror", if (rear) 1 else 0)
            put("steeringWheel", if (wheel) 1 else 0)
            put("steeringWheelStep", if (wheel) 1 else 0)
        }
        putJsonObject("ignitionOnDuration") { put("unit", 4); put("value", s.durationMin.coerceIn(1, 10)) }
        // Cars without seat controls refuse the block, so it is only sent when a seat is set.
        if (s.seats.any { it != 0 }) {
            putJsonObject("heatVentSeat") {
                listOf("driverSeat", "passengerSeat", "rearLeftSeat", "rearRightSeat").zip(s.seats).forEach { (name, code) ->
                    put(name, kiaSeat(code))
                }
            }
        }
    }
}

/** The app's seat codes (3–5 cool, 6–8 heat) in Kia's terms. */
private fun kiaSeat(code: Int): JsonObject = buildJsonObject {
    val on = code in 3..8
    val level = if (!on) 1 else (if (code >= 6) code - 4 else code - 1)
    put("heatVentType", if (!on) 0 else if (code >= 6) 1 else 2)
    put("heatVentLevel", level)
    put("heatVentStep", if (on) 5 - level else 0)
}

/** Kia's status, renamed to the Canada fields StatusModel reads. */
internal fun kiaStatus(info: JsonObject, targets: JsonArray?, table: List<TempTables.Entry>): JsonObject {
    val vs = info.at("lastVehicleInfo.vehicleStatusRpt.vehicleStatus") as? JsonObject ?: JsonObject(emptyMap())
    val climate = vs["climate"] as? JsonObject
    val out = vs.toMutableMap()
    fun copy(to: String, from: kotlinx.serialization.json.JsonElement?) {
        if (from != null && from !is kotlinx.serialization.json.JsonNull) out[to] = from
    }

    vs.str("syncDate.utc")?.filter { it.isDigit() }?.takeIf { it.length >= 14 }
        ?.let { out["lastStatusDate"] = JsonPrimitive(it.take(14)) }
    copy("odometer", info.at("vehicleConfig.vehicleDetail.vehicle.mileage"))
    copy("doorOpen", vs["doorStatus"])
    copy("trunkOpen", vs.at("doorStatus.trunk"))
    copy("hoodOpen", vs.at("doorStatus.hood"))
    copy("airCtrlOn", climate?.get("airCtrl"))
    copy("defrost", climate?.get("defrost"))
    copy("steerWheelHeat", climate.at("heatingAccessory.steeringWheel"))
    copy("sideBackWindowHeat", climate.at("heatingAccessory.rearWindow"))
    copy("sideMirrorHeat", climate.at("heatingAccessory.sideMirror"))
    vs.int("batteryStatus.stateOfCharge")?.takeIf { it in 1..100 }
        ?.let { out["battery"] = buildJsonObject { put("batSoc", it) } } ?: out.remove("battery")
    vs.int("tirePressure.all")?.let { out["tirePressureLamp"] = buildJsonObject { put("tirePressureLampAll", it) } }
    out.remove("tirePressure")

    val temp = climate.str("airTemp.value")?.uppercase()
    val entry = when (temp) {
        null, "OFF" -> null
        "LOW" -> table.minByOrNull { it.celsiusValue ?: Double.MAX_VALUE }
        "HIGH" -> table.maxByOrNull { it.celsiusValue ?: Double.MIN_VALUE }
        else -> temp.toDoubleOrNull()?.let { f ->
            table.firstOrNull { it.fahrenheit == f.roundToInt().toString() } ?: TempTables.nearest(table, (f - 32.0) * 5.0 / 9.0)
        }
    }
    if (entry != null) out["airTemp"] = buildJsonObject { put("value", entry.hex); put("unit", 0) }

    (vs["evStatus"] as? JsonObject)?.let { ev ->
        val e = ev.toMutableMap()
        (ev.at("remainChargeTime.0") as? JsonObject)?.let { t ->
            e["remainTime2"] = JsonObject(buildMap {
                t["timeInterval"]?.let { put("atc", it) }
                listOf("etc1", "etc2", "etc3").forEach { k -> t[k]?.let { put(k, it) } }
            })
        }
        if (targets != null) {
            // Zero means Kia hasn't learned the limit yet.
            val known = targets.filter { (it.int("targetSOClevel") ?: 0) > 0 }
            e["reservChargeInfos"] = buildJsonObject { put("targetSOClist", JsonArray(known)) }
        }
        out["evStatus"] = JsonObject(e)
    }
    return JsonObject(out)
}
