package io.github.alamo3.openblue.api

import io.github.alamo3.openblue.data.SecureStore
import kotlinx.serialization.json.JsonObject

/** What the app needs from a US backend: Hyundai's telematics API or Kia's owners API. */
interface UsClient {
    /** A one-line account of the last reply, for failure notes. Never holds credentials. */
    var lastDiag: String?

    /** Where the last status said the car was. */
    val lastStatusCoord: CarLocation?

    suspend fun login(username: String, password: String): LoginResult
    suspend fun vehicles(): List<VehicleInfo>
    suspend fun capsFor(vehicle: VehicleInfo): VehicleCaps

    /** Status in the Canada shape StatusModel reads. */
    suspend fun cachedStatus(vehicleId: String): JsonObject
    suspend fun liveStatus(vehicleId: String): JsonObject
    suspend fun rawData(vehicleId: String): JsonObject
    suspend fun tripDetails(vehicleId: String): JsonObject
    suspend fun locate(vehicleId: String): CarLocation
    suspend fun requestSurroundView(vehicleId: String)
    suspend fun lastSurroundView(vehicleId: String): List<SvmCapture>

    suspend fun lock(vehicleId: String): String
    suspend fun unlock(vehicleId: String): String
    suspend fun startClimate(vehicle: VehicleInfo, s: ClimateSettings): String
    suspend fun stopClimate(vehicleId: String): String
    suspend fun startCharge(vehicleId: String): String
    suspend fun stopCharge(vehicleId: String): String
    suspend fun setChargeLimits(vehicleId: String, ac: Int, dc: Int): String
    suspend fun hornLights(vehicleId: String, horn: Boolean): String
    suspend fun awaitResult(vehicleId: String, transactionId: String, timeoutMs: Long = 120_000): CommandResult
}

/** The client for the brand the account was signed in with. */
fun usClient(store: SecureStore): UsClient =
    if (store.brand == Brand.KIA_USA) KiaUsaClient(store) else UsaBluelinkClient(store)
