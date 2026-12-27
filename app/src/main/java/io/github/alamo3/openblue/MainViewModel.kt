package io.github.alamo3.openblue

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.alamo3.openblue.api.ApiException
import io.github.alamo3.openblue.api.BluelinkClient
import io.github.alamo3.openblue.api.ChargeWindow
import io.github.alamo3.openblue.api.ClimateFormat
import io.github.alamo3.openblue.api.ClimateSchedule
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.Heating
import io.github.alamo3.openblue.api.CommandResult
import io.github.alamo3.openblue.api.LoginResult
import io.github.alamo3.openblue.api.OtpChallenge
import io.github.alamo3.openblue.api.OtpRequiredException
import io.github.alamo3.openblue.api.ServerPreset
import io.github.alamo3.openblue.api.SvmCapture
import io.github.alamo3.openblue.api.ActiveSession
import io.github.alamo3.openblue.api.ChargeHistory
import io.github.alamo3.openblue.api.ChargeOffer
import io.github.alamo3.openblue.api.Charger
import io.github.alamo3.openblue.api.SessionStatus
import io.github.alamo3.openblue.api.ChargePlan
import io.github.alamo3.openblue.api.ChargeService
import io.github.alamo3.openblue.api.Station
import io.github.alamo3.openblue.work.ChargePlace
import io.github.alamo3.openblue.work.ChargeSession
import io.github.alamo3.openblue.data.Gallery
import io.github.alamo3.openblue.data.SvmArchive
import io.github.alamo3.openblue.data.SvmShot
import io.github.alamo3.openblue.api.TempTables
import io.github.alamo3.openblue.api.VehicleCaps
import io.github.alamo3.openblue.api.VehicleInfo
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.debug.DebugState
import io.github.alamo3.openblue.sound.EngineSound
import io.github.alamo3.openblue.sound.EngineSoundService
import io.github.alamo3.openblue.sound.SoundController
import io.github.alamo3.openblue.sound.SoundReadout
import io.github.alamo3.openblue.work.AlertKind
import io.github.alamo3.openblue.work.CommandWorker
import io.github.alamo3.openblue.work.StatusWatchWorker
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.alamo3.openblue.api.forCar
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException

sealed interface Screen {
    data object Login : Screen
    data class Otp(val challenge: OtpChallenge) : Screen
    data class PickVehicle(val vehicles: List<VehicleInfo>) : Screen
    data object Main : Screen
}

/** A remote command in flight, shown as a progress strip until the car answers. */
data class CommandProgress(val action: Action, val stage: Stage, val note: String? = null) {
    enum class Stage { SENDING, WAITING, DONE, FAILED }

    enum class Action(val doing: String, val done: String) {
        LOCK("Locking", "Locked"),
        UNLOCK("Unlocking", "Unlocked"),
        CLIMATE_START("Starting climate", "Climate is on"),
        CLIMATE_STOP("Stopping climate", "Climate is off"),
        WAKE("Asking the car for its status", "Status updated"),
        CAMERA("Asking the car for photos", "New photos are in"),
        HORN("Sounding the horn and flashing the lights", "Horn and lights done"),
        LIGHTS("Flashing the lights", "Lights flashed"),
        PORT_OPEN("Opening the charge port", "Charge port open"),
        PORT_CLOSE("Closing the charge port", "Charge port closed"),
        PRECONDITION_ON("Turning on battery preconditioning", "Battery preconditioning on"),
        PRECONDITION_OFF("Turning off battery preconditioning", "Battery preconditioning off"),
        CHARGE_START("Starting charging", "Charging started"),
        CHARGE_STOP("Stopping charging", "Charging stopped"),
        CHARGE_LIMITS("Saving charge limits", "Charge limits saved"),
        LOCATE("Asking the car where it is", "Found the car"),
        SCHEDULE_CLIMATE("Saving the climate schedule", "Climate schedule saved"),
        SCHEDULE_CHARGE("Saving the charging schedule", "Charging schedule saved"),
    }
}

private const val US_STATION_MILES = 10

/**
 * [online] = false keeps the ViewModel from making network calls on its own (used by the
 * screenshot tests, which render screens from stored demo data).
 */
class MainViewModel(
    app: Application,
    private val store: SecureStore,
    private val online: Boolean,
    private val archive: SvmArchive? = null,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, SecureStore(app), online = true, archive = SvmArchive(java.io.File(app.filesDir, "svm")))

    private val api = BluelinkClient(store)
    /** The US clients (different backends), used instead of [api] for US accounts. */
    private val hyundaiUs = io.github.alamo3.openblue.api.UsaBluelinkClient(store)
    private val kia = io.github.alamo3.openblue.api.KiaUsaClient(store)
    private val usa: io.github.alamo3.openblue.api.UsClient
        get() = if (store.brand == io.github.alamo3.openblue.api.Brand.KIA_USA) kia else hyundaiUs
    /** Mileage for the service schedule, in miles. */
    val odometerMiles: Int? get() = run { status; io.github.alamo3.openblue.ui.odometerMiles(store) }
    val isUs: Boolean get() = store.brand.isUsa

    val isKia: Boolean get() = store.brand == io.github.alamo3.openblue.api.Brand.KIA_USA

    /** Cached status from whichever backend the account belongs to. */
    private suspend fun fetchCached(id: String) = if (isUs) usa.cachedStatus(id) else api.cachedStatus(id)

    private val prettyJson = Json { prettyPrint = true }

    val surround3d = Surround3dModel(app, store, online, viewModelScope) { message = it }
    val updates = UpdateModel(app, online, viewModelScope)
    val sound = SoundModel(app, store, online, viewModelScope) { message = it }


    var screen by mutableStateOf<Screen>(Screen.Login)
        private set

    /** Non-null while a foreground request (sign-in, loading) runs. Blocks other actions. */
    var busy by mutableStateOf<String?>(null)
        private set
    var progress by mutableStateOf<CommandProgress?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    var vehicle by mutableStateOf(store.vehicle)
        private set
    var caps by mutableStateOf(store.caps ?: VehicleCaps())
        private set
    /** The last status Bluelink reported. Screens read [status], which developer mode can override. */
    private var realStatus by mutableStateOf(store.cachedStatus?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() })

    var developerMode by mutableStateOf(store.developerMode)
        private set
    var debug by mutableStateOf(DebugState())
        private set

    /** What the UI shows: Bluelink's status, or the simulated car when developer mode says so. */
    val status: JsonObject?
        get() = if (developerMode && debug.simulate) debug.toStatusJson(tempTable) else realStatus
    var serverPresets by mutableStateOf<List<ServerPreset>>(emptyList())
        private set
    var localPresets by mutableStateOf(store.localPresets)
        private set
    var editor by mutableStateOf(store.lastClimate ?: ClimateSettings())
        private set
    var climateFormat by mutableStateOf(store.climateFormat)
        private set
    var confirmUnlock by mutableStateOf(store.confirmUnlock)
        private set
    /** Surround-view photos, newest first: everything archived on this phone plus Bluelink's latest. */
    var svm by mutableStateOf<List<SvmShot>>(emptyList())
        private set
    var svmLoaded by mutableStateOf(false)
        private set
    var diagnostics by mutableStateOf<String?>(null)


    val username: String? get() = store.username

    /** True when no command or blocking request is running. */
    val canAct: Boolean
        get() = busy == null && progress.let {
            it == null || it.stage == CommandProgress.Stage.DONE || it.stage == CommandProgress.Stage.FAILED
        }

    // Credentials typed on the login screen, held until login fully succeeds.
    private var pendingUser: String? = null
    private var pendingPass: String? = null
    private var pendingPin: String? = null
    private var clearProgressJob: Job? = null

    init {
        val v = store.vehicle
        if (store.username != null && store.password != null && v != null) {
            screen = Screen.Main
        }
        if (online && screen == Screen.Main && v != null) {
            startBackgroundWork()
            refreshing = true
            launchSafely(onDone = { refreshing = false }) {
                loadVehicle(v)
                serverPresets = if (isUs) emptyList() else api.serverPresets(v.id, tempTable)
            }
        }
    }

    val tempTable: List<TempTables.Entry>
        get() {
            val v = vehicle
            val type = caps.hvacTempType ?: if (v?.fuelKindCode.equals("E", true)) 1 else 0
            return TempTables.forVehicle(type, v?.model.orEmpty(), v?.fuelKindCode.orEmpty())
        }

    /** The JSON key the next climate start will use, for display. */
    val climateKey: String get() = api.climateKey()

    // ---------------------------------------------------------------- plumbing

    private fun describe(e: Throwable): String = when (e) {
        is ApiException -> e.message ?: "${brand.serviceName} returned an error"
        is IOException -> "Couldn't reach ${brand.serviceName}. Check your connection and try again." +
            if (isUs) usa.lastDiag?.let { " [$it]" } ?: "" else ""
        else -> e.message ?: e.toString()
    }

    /** Runs [block], routing errors to [onError] and device re-verification to the code screen. */
    private fun launchSafely(
        onDone: () -> Unit = {},
        onError: (Throwable) -> Unit = { message = describe(it) },
        block: suspend () -> Unit,
    ): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: OtpRequiredException) {
            pendingUser = store.username
            pendingPass = store.password
            pendingPin = store.pin
            screen = Screen.Otp(e.challenge)
            message = "${brand.serviceName} wants to verify this phone again"
            progress = null
        } catch (e: Exception) {
            onError(e)
        } finally {
            onDone()
        }
    }

    private fun task(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        launchSafely(onDone = { busy = null }, block = block)
    }

    // ------------------------------------------------------------------ auth

    /** The brand the account belongs to (Hyundai unless chosen otherwise at sign-in). */
    val brand: io.github.alamo3.openblue.api.Brand get() = store.brand

    fun login(user: String, pass: String, pin: String, brand: io.github.alamo3.openblue.api.Brand) = task("Signing in") {
        store.brand = brand
        pendingUser = user.trim()
        pendingPass = pass
        pendingPin = pin.trim()
        when (val r = if (brand.isUsa) usa.login(user.trim(), pass) else api.login(user.trim(), pass)) {
            is LoginResult.NeedsOtp -> screen = Screen.Otp(r.challenge)
            LoginResult.Success -> finishLogin()
        }
    }

    fun sendOtp(bySms: Boolean) {
        val s = screen as? Screen.Otp ?: return
        task("Sending code") {
            screen = Screen.Otp(if (isKia) kia.sendOtp(s.challenge, bySms) else api.sendOtp(s.challenge, bySms))
            message = if (bySms) "Code sent by text message" else "Code sent to ${s.challenge.email}"
        }
    }

    fun verifyOtp(code: String) {
        val s = screen as? Screen.Otp ?: return
        val user = pendingUser ?: return
        task("Checking code") {
            if (isKia) kia.verifyOtp(user, pendingPass ?: store.password.orEmpty(), code, s.challenge)
            else api.verifyOtp(user, code, s.challenge)
            finishLogin()
        }
    }

    fun cancelOtp() {
        screen = if (store.vehicle != null && store.username != null) Screen.Main else Screen.Login
    }

    /** Picks up what's in the store, which signing in or out may have changed. */
    private fun reloadSavedData() {
        departures = store.departures
        chargeLog = store.chargeLog.sessions
        history = store.history
        chargePrices = store.chargePrices
        home = store.homeLocation
        location = store.lastLocation?.takeUnless { it.lat == 0.0 && it.lon == 0.0 }
        watchUnlock = store.watchUnlock
        notifyCommands = store.notifyCommands
        watchEnabled = store.watchEnabled
        watchMinutes = store.watchMinutes
        alertsOn = AlertKind.entries.associateWith { store.alertOn(it.key) }
    }

    /** Background checks, reminders and Leave by, for a signed-in car. */
    private fun startBackgroundWork() {
        if (!online) return
        runCatching {
            io.github.alamo3.openblue.work.Notifier.createChannels(getApplication())
            StatusWatchWorker.sync(getApplication(), store)
            io.github.alamo3.openblue.work.ServiceReminderWorker.sync(getApplication())
            // Don't wait for the daily check if a month has just ended.
            val app = getApplication<Application>()
            viewModelScope.launch(Dispatchers.IO) { runCatching { io.github.alamo3.openblue.work.ReportArchive.makeDue(app) } }
            io.github.alamo3.openblue.work.LeaveBy.schedule(getApplication(), store)
            io.github.alamo3.openblue.widget.WeatherWorker.sync(getApplication(), store)
        }
    }

    private suspend fun finishLogin() {
        (pendingUser ?: store.username)?.let { store.claimData(store.brand, it) }
        reloadSavedData()
        pendingUser?.let { store.username = it }
        pendingPass?.let { store.password = it }
        pendingPin?.takeIf { it.isNotEmpty() }?.let { store.pin = it }
        pendingPass = null
        if (store.vehicle != null) {
            // Re-verification while already set up: just go back.
            screen = Screen.Main
            return
        }
        val list = if (isUs) usa.vehicles() else api.vehicles()
        when {
            list.isEmpty() -> message = "This Bluelink account has no vehicles"
            list.size == 1 -> chooseVehicleNow(list.first())
            else -> screen = Screen.PickVehicle(list)
        }
    }

    fun changeVehicle() = task("Loading vehicles") {
        screen = Screen.PickVehicle(if (isUs) usa.vehicles() else api.vehicles())
    }

    fun chooseVehicle(v: VehicleInfo) = task("Loading ${v.nickname}") { chooseVehicleNow(v) }

    private suspend fun chooseVehicleNow(v: VehicleInfo) {
        if ((store.vehicle?.id ?: store.keptCarId) != v.id) {
            store.learnedClimateKey = null
            store.lastLocation = null
            location = null
            chargeService = null
            stations = emptyList()
            chargeHistory = null
        }
        store.vehicle = v
        vehicle = v
        refreshLook()
        startBackgroundWork()
        svm = emptyList()
        svmLoaded = false
        try {
            loadVehicle(v)
        } catch (e: ApiException) {
            message = describe(e)
        }
        screen = Screen.Main
        try {
            serverPresets = if (isUs) emptyList() else api.serverPresets(v.id, tempTable)
        } catch (e: ApiException) {
            // Presets are optional; the Climate tab offers a reload.
        }
    }

    /** sltvhcl: capabilities + status in one call; falls back to the plain status call. */
    private suspend fun loadVehicle(v: VehicleInfo) {
        if (isUs) {
            // USA: capabilities come from enrollment details; status from vehicleStatus.
            val c = usa.capsFor(v)
            store.caps = c
            caps = c
            try {
                applyStatus(usa.cachedStatus(v.id))
            } catch (e: Exception) {
                message = "${describe(e)} [${usa.lastDiag ?: "no diag"}]"
                return
            }
            // Diagnostic (v2): if the status arrived but carries no battery reading, say so
            // on screen with the server's reply shape instead of silently showing dashes.
            val evNow = realStatus?.get("evStatus") as? JsonObject
            if (evNow?.get("batteryStatus") == null) {
                message = "Status arrived without battery data. [${usa.lastDiag ?: "no diag"}]"
            }
            return
        }
        val selected = api.selectVehicle(v.id)
        val c = api.capsFrom(selected)
        store.caps = c
        caps = c
        val s = selected["status"] as? JsonObject ?: api.cachedStatus(v.id)
        applyStatus(s)
    }

    fun signOut() {
        if (online) {
            StatusWatchWorker.stop(getApplication())
            departures.forEach { io.github.alamo3.openblue.work.LeaveBy.cancel(getApplication(), it.id) }
        }
        store.signOut()
        reloadSavedData()
        location = null
        updateWidgets()
        vehicle = null
        realStatus = null
        caps = VehicleCaps()
        serverPresets = emptyList()
        svm = emptyList()
        svmLoaded = false
        location = null
        chargeService = null
        stations = emptyList()
        chargeHistory = null
        progress = null
        screen = Screen.Login
    }

    /** US accounts have nowhere to upload a car photo to, so theirs is kept on this phone. */
    private var photoChanges by mutableStateOf(0)

    private fun photoDir() = java.io.File(getApplication<Application>().filesDir, "car_photos")

    private fun savedPhotos(vehicleId: String) =
        photoDir().listFiles { f -> f.name.startsWith("${vehicleId.hashCode()}-") }.orEmpty()

    /** The photo chosen on this phone for the current car, if any. */
    val localPhoto: java.io.File?
        get() {
            photoChanges // read so the picture redraws when it changes
            // The screenshot tests have no real phone storage behind them.
            return vehicle?.let { v -> runCatching { savedPhotos(v.id).maxByOrNull { it.name } }.getOrNull() }
        }

    fun removeCarPhoto() {
        val v = vehicle ?: return
        savedPhotos(v.id).forEach { it.delete() }
        photoChanges++
    }

    private suspend fun saveLocalPhoto(vehicleId: String, uri: Uri) {
        withContext(Dispatchers.IO) {
            val old = savedPhotos(vehicleId)
            // A new name each time, so the image loader doesn't show the previous picture.
            val file = java.io.File(photoDir().apply { mkdirs() }, "${vehicleId.hashCode()}-${System.currentTimeMillis()}.jpg")
            val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IOException("Couldn't read that photo")
            input.use { from -> file.outputStream().use { from.copyTo(it) } }
            old.forEach { it.delete() }
        }
        photoChanges++
    }

    /** Replaces the car photo: on Bluelink like the official app, or on this phone for US accounts. */
    fun changeCarPhoto(uri: Uri) {
        val v = vehicle ?: return
        task("Saving photo") {
            if (isUs) {
                saveLocalPhoto(v.id, uri)
                message = "Car photo updated"
                return@task
            }
            val b64 = withContext(Dispatchers.IO) { encodePhoto(uri) }
            val url = api.uploadVehiclePhoto(v.id, b64)
            if (url != null) {
                val c = caps.copy(photoUrl = url)
                store.caps = c
                caps = c
            }
            message = "Car photo updated"
        }
    }

    /** Downscale to ~800 px wide and compress to under 100 KB, as the official app does. */
    private fun encodePhoto(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val sample = if (bounds.outWidth >= 800) bounds.outWidth / 800 else 1
        val bmp = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IOException("Couldn't read that photo")
        var quality = 90
        var bytes: ByteArray
        do {
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            quality -= 10
        } while (bytes.size > 100 * 1024 && quality > 20)
        return android.util.Base64.encodeToString(bytes, android.util.Base64.DEFAULT)
    }

    fun updatePin(pin: String) {
        store.pin = pin.trim()
        message = "PIN updated"
    }

    // ---------------------------------------------------------------- status

    private fun applyStatus(s: JsonObject) {
        realStatus = s
        // USA: if the status envelope carried the car's coordinates, take them first, so a
        // charge is filed under the right place. No rate-limited findMyCar call needed.
        if (isUs) usa.lastStatusCoord?.let { if (store.takeStatusLocation(it)) location = it }
        store.cachedStatus = s.toString()
        chargeLog = store.chargeLog.sessions
        history = store.history
        updateWidgets()
    }

    private fun updateWidgets() {
        if (!online) return
        val ctx = getApplication<Application>()
        viewModelScope.launch { runCatching { io.github.alamo3.openblue.widget.CarWidget.updateAll(ctx) } }
    }

    /** Pull-to-refresh: reloads what Bluelink has stored. Doesn't wake the car. */
    fun refresh() {
        val v = vehicle ?: return
        if (refreshing) return
        refreshing = true
        launchSafely(onDone = { refreshing = false }) {
            applyStatus(fetchCached(v.id))
        }
        refreshWeather()
    }

    /** Asks the car itself for fresh status. Slower and wakes the car's modem. */
    fun wakeCar() {
        val v = vehicle ?: return
        if (!canAct) return
        if (developerMode && debug.dryRun) {
            dryRun(CommandProgress.Action.WAKE) { it }
            return
        }
        val action = CommandProgress.Action.WAKE
        showProgress(CommandProgress(action, CommandProgress.Stage.WAITING, "This can take up to a minute."))
        launchSafely(onError = { finish(action, false, describe(it)) }) {
            applyStatus(if (isUs) usa.liveStatus(v.id) else api.liveStatus(v.id))
            finish(action, true)
        }
    }

    // -------------------------------------------------------------- commands

    private fun showProgress(p: CommandProgress) {
        clearProgressJob?.cancel()
        progress = p
    }

    private fun finish(action: CommandProgress.Action, ok: Boolean, note: String? = null) {
        showProgress(CommandProgress(action, if (ok) CommandProgress.Stage.DONE else CommandProgress.Stage.FAILED, note))
        clearProgressJob = viewModelScope.launch {
            delay(if (ok) 3_500 else 10_000)
            progress = null
        }
    }

    fun dismissProgress() {
        val stage = progress?.stage
        if (stage == CommandProgress.Stage.DONE || stage == CommandProgress.Stage.FAILED) progress = null
    }

    private fun command(
        action: CommandProgress.Action,
        simulate: (DebugState) -> DebugState = { it },
        send: suspend (VehicleInfo) -> String,
    ) {
        val v = vehicle ?: return
        if (!canAct) return
        if (developerMode && debug.dryRun) {
            dryRun(action, simulate)
            return
        }
        showProgress(CommandProgress(action, CommandProgress.Stage.SENDING))
        launchSafely(onError = { finish(action, false, describe(it)) }) {
            val tx = send(v)
            showProgress(CommandProgress(action, CommandProgress.Stage.WAITING))
            when (awaitCommand(v, tx, action)) {
                CommandResult.SUCCESS -> finish(action, true)
                CommandResult.FAILED -> finish(action, false, "The car didn't accept the command." + if (isUs) usa.lastDiag?.let { "\n[$it]" } ?: "" else "")
                CommandResult.TIMEOUT -> finish(action, false, "No answer from the car yet. It may still go through, so check again in a minute.")
            }
        }
    }

    /**
     * Waits for the car's answer. The waiting itself runs as background work, so it carries on
     * (and ends in a notification) if the app is closed; the app just follows along while open.
     * Leaves the latest status in [status] either way.
     */
    private suspend fun awaitCommand(v: VehicleInfo, tx: String, action: CommandProgress.Action): CommandResult {
        if (isUs) {
            // USA v1: poll in the foreground (no CommandWorker path yet); an empty tx means
            // the command was accepted with an empty-body 200 and returns SUCCESS at once.
            val r = usa.awaitResult(v.id, tx)
            val cmdDiag = usa.lastDiag
            runCatching { applyStatus(usa.cachedStatus(v.id)) }
            // The status refresh overwrites lastDiag; the failure note must show the
            // command/poll diag, not the (successful) status fetch that followed it.
            if (r != CommandResult.SUCCESS) usa.lastDiag = cmdDiag
            return r
        }
        if (!online) {
            val r = api.awaitResult(v.id, tx)
            runCatching { applyStatus(api.cachedStatus(v.id)) }
            return r
        }
        val ctx = getApplication<Application>()
        CommandWorker.watching += tx
        try {
            val id = CommandWorker.enqueue(ctx, v.id, tx, action, v.nickname.ifBlank { "Your car" })
            val info = WorkManager.getInstance(ctx).getWorkInfoByIdFlow(id).first { it?.state?.isFinished == true }
            store.cachedStatus?.let { raw -> runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() }?.let { realStatus = it }
            return info?.outputData?.getString(CommandWorker.KEY_RESULT)
                ?.let { runCatching { CommandResult.valueOf(it) }.getOrNull() }
                ?: CommandResult.TIMEOUT
        } finally {
            CommandWorker.watching -= tx
        }
    }

    fun lock() = command(CommandProgress.Action.LOCK, { it.copy(locked = true) }) { if (isUs) usa.lock(it.id) else api.lock(it.id) }
    fun unlock() = command(CommandProgress.Action.UNLOCK, { it.copy(locked = false) }) { if (isUs) usa.unlock(it.id) else api.unlock(it.id) }
    fun stopClimate() = command(CommandProgress.Action.CLIMATE_STOP, {
        it.copy(climateOn = false, defrost = false, wheelHeat = false, seats = listOf(2, 2, 2, 2))
    }) { if (isUs) usa.stopClimate(it.id) else api.stopClimate(it.id) }

    /** Climate settings waiting for the user to confirm seats that don't suit the weather. */
    var pendingClimate by mutableStateOf<ClimateSettings?>(null)
        private set

    /** Why [settings]' seats don't suit the weather right now, or null. */
    fun seatWarning(settings: ClimateSettings = editor): String? =
        io.github.alamo3.openblue.api.SeatWeather.warning(settings.seats, weather?.takeIf { fresh(it.fetchedAt, 3 * 60) }, units.fahrenheit)

    /**
     * Starts climate, unless the seats don't suit the weather (heated on a warm day, cooled on a
     * cold one): then it asks first ([pendingClimate]); [confirmed] skips that.
     */
    fun startClimate(settings: ClimateSettings = editor, confirmed: Boolean = false) {
        if (!confirmed && seatWarning(settings) != null) {
            pendingClimate = settings
            return
        }
        pendingClimate = null
        val fixed = settings.forCar(caps)
        command(CommandProgress.Action.CLIMATE_START, {
            it.copy(
                climateOn = fixed.climateOn, tempC = fixed.tempC, defrost = fixed.defrost,
                wheelHeat = fixed.heating != 0, seats = fixed.seats.map { s -> if (s == 0) 2 else s },
            )
        }) { if (isUs) usa.startClimate(it, fixed) else api.startClimate(it, fixed) }
    }

    // ------------------------------------------------- public charging (read-only)

    var chargeService by mutableStateOf<ChargeService?>(null)
        private set
    var chargeServiceError by mutableStateOf<String?>(null)
        private set
    /** What was sent and received the last time the service was asked, for troubleshooting. */
    val chargeServiceDetails: String? get() = api.lastExchange

    fun loadChargeService(force: Boolean = false) {
        val v = vehicle ?: return
        if (!online || (chargeService != null && !force)) return
        chargeServiceError = null
        launchSafely(onError = { chargeServiceError = describe(it) }) {
            // The service identifies the car by its vehicleKindCode from the vehicle list, as the
            // official app does; sltvhcl may not carry it, so fetch the list if we don't have it.
            var code = v.kindCode
            if (code == null) {
                api.vehicles().firstOrNull { it.id == v.id }?.let { fresh ->
                    store.vehicle = fresh
                    vehicle = fresh
                    code = fresh.kindCode
                }
            }
            if (code == null) code = caps.modelCode
            val r = api.iacServiceInfo(v.id, code, v.year)
            var service = ChargeService.from(r)
            if (service.plans.isEmpty()) {
                // Plans may only come from the subscription call.
                runCatching { api.iacSubscriptions(v.id, code, v.year) }.getOrNull()?.let { list ->
                    service = service.copy(plans = list.map { ChargePlan.from(it) })
                }
            }
            chargeService = service
        }
    }

    /** Stations found around [stationsCenter], nearest first. */
    var stations by mutableStateOf<List<Station>>(emptyList())
        private set
    var stationsLoading by mutableStateOf(false)
        private set
    var stationsError by mutableStateOf<String?>(null)
        private set
    var stationsCenter by mutableStateOf<Pair<Double, Double>?>(null)
        private set
    /** Bumped on every search, so the map reframes around the results. */
    var stationsSearch by mutableStateOf(0)
        private set

    private val afdc = io.github.alamo3.openblue.api.AfdcClient()
    var stationKeySet by mutableStateOf(store.stationKey != null)
        private set

    fun saveStationKey(key: String) {
        store.stationKey = key
        stationKeySet = store.stationKey != null
        stationsError = null
        val c = stationsCenter ?: location?.let { it.lat to it.lon } ?: return
        searchStations(c.first, c.second)
    }

    /** Finds stations of every speed (the screen filters AC/DC itself; the server's speed filter isn't reliable). */
    fun searchStations(lat: Double, lon: Double, speeds: String? = null, radiusKm: Int = 15) {
        val v = vehicle ?: return
        if (!online) return
        // A driver's own Google key takes over from the government list.
        val google = if (isUs) store.activeGoogleKey else null
        val key = if (isUs && google == null) store.stationKey ?: return else store.stationKey.takeIf { isUs }
        stationsLoading = true
        stationsError = null
        stationsCenter = lat to lon
        val failed = { e: Throwable ->
            stationsError = if (isUs && e is IOException) "Couldn't reach the charger list. Check your connection and try again." else describe(e)
        }
        launchSafely(onDone = { stationsLoading = false }, onError = failed) {
            stations = if (google != null) {
                io.github.alamo3.openblue.api.GoogleTrip(google, planner.identity).nearby(lat, lon)
            } else if (key != null) {
                afdc.nearest(key, lat, lon, US_STATION_MILES)
            } else {
                api.iacStations(v.id, lat, lon, radiusKm, speeds)
                    .mapNotNull { Station.from(it) }
                    .sortedBy { it.distanceKm ?: Double.MAX_VALUE }
            }
            stationsFromGoogle = google != null
            stationsSearch++
        }
    }

    /** Whether [stations] came from Google, which may only be mapped on Google's own map. */
    var stationsFromGoogle by mutableStateOf(false)
        private set

    /** Full details for one station (chargers and connectors), merged into the list. */
    fun loadStation(id: String) {
        val v = vehicle ?: return
        if (!online || isUs) return // The US list already has everything.
        launchSafely(onError = { }) {
            val detail = api.iacStation(v.id, id)?.let { Station.from(it) } ?: return@launchSafely
            stations = stations.map { if (it.id == id) detail.copy(distanceKm = it.distanceKm ?: detail.distanceKm) else it }
        }
    }

    /**
     * Developer mode and screenshots: made-up stations around the car (or downtown Toronto),
     * a plan, a card and a month of history, to see the charging screens without the service.
     */
    fun showDemoCharging() {
        val (lat, lon) = location?.let { it.lat to it.lon } ?: (43.6534 to -79.3841)
        chargeService = ChargeService(
            inAppCharging = true, remoteStart = true, stationSearch = true, plugAndCharge = true, routePlanning = true,
            cardRegistered = true,
            cards = listOf(io.github.alamo3.openblue.api.PayCard("Visa", "Visa", "************4242")),
            plans = listOf(ChargePlan("Demo charging plan", "ACTIVE", "20260101", "20271231")),
        )
        fun st(i: Int, name: String, net: String, dLat: Double, dLon: Double, kw: Double, speed: String, free: Int, total: Int, down: Int = 0) = Station(
            id = "demo$i", name = name, address = "${100 + i * 7} Example Street", network = net,
            lat = lat + dLat, lon = lon + dLon, distanceKm = kotlin.math.sqrt(dLat * dLat + dLon * dLon) * 111,
            maxKw = kw, speed = io.github.alamo3.openblue.api.ChargeSpeed.of(speed), available = free, total = total, outOfService = down,
            price = if (speed == "slow") "\$2.00 per hour" else "\$0.45 per kWh", phone = null,
            chargers = (1..total).map { n ->
                io.github.alamo3.openblue.api.Charger(
                    "c$n", "Stall $n",
                    listOf(io.github.alamo3.openblue.api.Connector(listOf(if (speed == "slow") "J1772" else "CCS1"), kw, if (n <= free) "AVAILABLE" else if (n > total - down) "OUTOFORDER" else "CHARGING", null)),
                    null,
                )
            },
        )
        stations = listOf(
            st(1, "Market Square", "ChargePoint", 0.004, 0.003, 7.2, "slow", 2, 4),
            st(2, "Harbour Hub", "Electrify Canada", -0.012, 0.018, 350.0, "ultra", 3, 6),
            st(3, "Union Plaza", "FLO", 0.015, -0.01, 100.0, "rapid", 0, 2),
            st(4, "Library Garage", "ChargePoint", -0.02, -0.022, 7.2, "slow", 0, 2, down = 2),
            st(5, "Highway Services", "Petro-Canada", 0.03, 0.035, 200.0, "ultra", 1, 4),
        ).sortedBy { it.distanceKm }.let { list ->
            // The US list has no free/busy, and its own networks.
            if (!isUs) list else list.map {
                it.copy(
                    available = null, total = null, outOfService = 0, dc = it.isDc,
                    network = when (it.network) { "Electrify Canada" -> "Electrify America"; "FLO" -> "EVgo"; "Petro-Canada" -> "EVgo"; else -> it.network },
                )
            }
        }
        stationsCenter = lat to lon
        stationsSearch++
        chargeHistory = ChargeHistory(
            orders = listOf(
                io.github.alamo3.openblue.api.ChargeOrder("1", "20261024183000", "20261024190500", "Harbour Hub", "107 Example Street, Toronto", 41.6, 18.72, "CAD", "4242", null, "COMPLETE"),
                io.github.alamo3.openblue.api.ChargeOrder("2", "20261012120000", "20261012124000", "Highway Services", "135 Example Street, Toronto", 52.3, 23.54, "CAD", "4242", null, "COMPLETE"),
            ),
            kwh = 93.9, total = 42.26,
        )
    }

    // ------------------------------------------------- paid charging sessions

    var offer by mutableStateOf<ChargeOffer?>(null)
        private set
    var offerFor by mutableStateOf<String?>(null)
        private set
    var offerLoading by mutableStateOf(false)
        private set
    var offerError by mutableStateOf<String?>(null)
        private set
    val savedCardId: String? get() = store.payCardId

    /** Station ID the charge is addressed to (Tesla uses the charger's own station ID). */
    private fun poiFor(station: Station, charger: Charger) =
        if (station.isTesla) charger.stationId ?: station.id else station.id

    /** Price and payment details for one charger. */
    fun loadOffer(station: Station, charger: Charger) {
        val v = vehicle ?: return
        val chargerId = charger.id ?: return
        offer = null
        offerError = null
        offerFor = chargerId
        if (!online || dryRunning) {
            offer = demoOffer(charger)
            return
        }
        offerLoading = true
        launchSafely(onDone = { offerLoading = false }, onError = { offerError = describe(it) }) {
            val o = ChargeOffer.from(api.iacOffer(v.id, poiFor(station, charger), chargerId))
            if (offerFor == chargerId) offer = o
        }
    }

    fun clearOffer() {
        offer = null
        offerFor = null
        offerError = null
    }

    var session by mutableStateOf(store.activeSession)
        private set
    var sessionStatus by mutableStateOf<SessionStatus?>(null)
        private set
    var sessionBusy by mutableStateOf(false)
        private set

    /** Starts a paid charge at [charger]. The screen confirms the price and identity first. */
    fun startCharge(station: Station, charger: Charger, cardId: String?, onStarted: () -> Unit) {
        val v = vehicle ?: return
        val o = offer ?: return
        val paymentId = o.paymentId ?: run { message = "The charging service didn't give a payment ID"; return }
        if (sessionBusy) return
        val poi = poiFor(station, charger)
        sessionBusy = true
        launchSafely(onDone = { sessionBusy = false }) {
            val (code, err) = if (dryRunning) { delay(1_200); 0 to null } else api.iacStartCharge(v.id, paymentId, poi, cardId)
            if (code == 0 || code == null && err == null) {
                cardId?.let { store.payCardId = it }
                val s = ActiveSession(paymentId, poi, station.name, charger.reference, System.currentTimeMillis(), o.remoteStop)
                store.activeSession = s
                session = s
                sessionStatus = null
                clearOffer()
                message = "Charging requested at ${station.name}"
                onStarted()
            } else {
                message = "The charger didn't start" + (err?.let { " ($it)" } ?: "")
            }
        }
    }

    /** Fetches live numbers for the running session. */
    fun refreshSession(refresh: Boolean = false) {
        val v = vehicle ?: return
        val s = session ?: return
        if (!online || dryRunning) {
            sessionStatus = demoSessionStatus(s)
            return
        }
        launchSafely(onError = { }) {
            sessionStatus = SessionStatus.from(api.iacSessionStatus(v.id, v.vin, s.paymentId, refresh))
        }
    }

    fun stopCharge() {
        val v = vehicle ?: return
        val s = session ?: return
        if (sessionBusy) return
        sessionBusy = true
        launchSafely(onDone = { sessionBusy = false }) {
            val (code, err) = if (dryRunning) { delay(1_000); 0 to null } else api.iacStopCharge(v.id, s.paymentId, s.poiId)
            if (code == 0 || code == null && err == null) {
                message = "Charging stopped"
                refreshSession(true)
            } else {
                message = "The charger didn't stop" + (err?.let { " ($it)" } ?: "") + ". Unplug or use the charger's screen."
            }
        }
    }

    /** Developer mode's dry run, which also covers paid charging. */
    private val dryRunning get() = developerMode && debug.dryRun

    private fun demoOffer(charger: Charger) = ChargeOffer(
        paymentId = "demo-payment", productId = "demo", productName = "Pay as you go",
        price = null, description = "Demo prices; nothing is charged in a dry run.",
        priceLines = if ((charger.maxKw ?: 0.0) >= 25) listOf("\$0.45 per kWh", "\$0.40 per minute idle after 10 minutes") else listOf("\$2.00 per hour"),
        remoteStart = true, remoteStop = true,
        cards = listOf(io.github.alamo3.openblue.api.PayCardRef("demo-card", io.github.alamo3.openblue.api.PayCard("Visa", "Visa", "************4242"))),
        resultCode = 0, message = null,
    )

    private fun demoSessionStatus(s: ActiveSession): SessionStatus {
        val minutes = ((System.currentTimeMillis() - s.startedAt) / 60_000.0).coerceAtLeast(1.0)
        val kwh = minutes * 2.3
        return SessionStatus(kwh = kwh, powerKw = 138.0, cost = kwh * 0.45, currency = "CAD", battery = (42 + minutes).toInt().coerceAtMost(80), charging = true, minutesLeft = 24)
    }

    /** Screenshots: a session in progress. */
    fun showDemoSession() {
        val s = ActiveSession("demo-payment", "demo2", "Harbour Hub", "Stall 3", System.currentTimeMillis() - 12 * 60_000, true)
        session = s
        sessionStatus = demoSessionStatus(s)
    }

    /** Stops showing the session (it's finished, or was started elsewhere). */
    fun dismissSession() {
        store.activeSession = null
        session = null
        sessionStatus = null
    }

    // ------------------------------------------------- trip planning (iac/rp)

    /** A place to drive to, from the phone's geocoder. */
    data class Place(
        val name: String,
        val detail: String?,
        val lat: Double,
        val lon: Double,
        /** Google's id, for a place Google suggested. */
        val placeId: String? = null,
        /** What the user typed to find it: theirs to keep, where Google's own name for it isn't. */
        val typed: String? = null,
    )

    /** The US trip planner. */
    val planner by lazy { TripModel(store, viewModelScope, io.github.alamo3.openblue.api.GoogleTrip.identity(getApplication())) }

    /** Miles per kWh from the last 30 days of driving, or a typical figure until there's enough. */
    fun drivingEfficiency(): Double {
        val recent = history.filter { System.currentTimeMillis() - it.at <= 30L * 24 * 3600_000 }
        return io.github.alamo3.openblue.work.History.efficiency(io.github.alamo3.openblue.work.History.drives(recent, chargePrices.packKwh))
            ?.coerceIn(1.8, 5.0) ?: 3.1
    }

    /** Route option for trip planning: 22 Recommended, 21 Fastest, 23 Economical (no tolls). Remembered. */
    var routeStyle by mutableStateOf(store.routeStyle)
        private set

    fun changeRouteStyle(code: Int) {
        store.routeStyle = code
        routeStyle = code
    }

    var placeResults by mutableStateOf<List<Place>>(emptyList())
        private set
    var placeSearching by mutableStateOf(false)
        private set
    var tripDestination by mutableStateOf<Place?>(null)
    var trip by mutableStateOf<io.github.alamo3.openblue.api.TripPlan?>(null)
        private set
    var tripLoading by mutableStateOf(false)
        private set
    var tripError by mutableStateOf<String?>(null)
        private set

    /** Looks up places by name with Android's geocoder, biased toward the car. */
    fun searchPlaces(query: String) {
        if (query.isBlank()) return
        val context = getApplication<Application>()
        placeSearching = true
        viewModelScope.launch {
            placeResults = withContext(Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION")
                    val g = android.location.Geocoder(context, java.util.Locale.getDefault())
                    val near = location
                    val found = if (near != null) {
                        // About 300 km around the car first, then anywhere.
                        g.getFromLocationName(query, 6, near.lat - 3, near.lon - 4, near.lat + 3, near.lon + 4)?.takeIf { it.isNotEmpty() }
                            ?: g.getFromLocationName(query, 6)
                    } else {
                        g.getFromLocationName(query, 6)
                    }
                    found.orEmpty().map { a ->
                        val street = listOfNotNull(a.subThoroughfare, a.thoroughfare).joinToString(" ").ifBlank { null }
                        Place(
                            name = a.featureName?.takeIf { it != a.subThoroughfare } ?: street ?: a.locality ?: query,
                            detail = listOfNotNull(street, a.locality, a.adminArea).distinct().joinToString(", ").ifBlank { null },
                            lat = a.latitude,
                            lon = a.longitude,
                        )
                    }
                }.getOrDefault(emptyList())
            }
            placeSearching = false
            if (placeResults.isEmpty()) message = "No places found for \"$query\""
        }
    }

    fun clearPlaces() {
        placeResults = emptyList()
    }

    /** Plans a trip from the car to [tripDestination] with Hyundai's EV route planner. */
    fun planTrip(chargerSoc: Int, destinationSoc: Int, options: List<Int> = listOf(22)) {
        val v = vehicle ?: return
        val dest = tripDestination ?: return
        val from = location ?: run {
            tripError = "Locate the car first"
            locate()
            return
        }
        tripError = null
        trip = null
        if (!online || dryRunning) {
            demoOptions = options.ifEmpty { listOf(22) }
            showDemoTrip()
            return
        }
        tripLoading = true
        launchSafely(onDone = { tripLoading = false }, onError = { tripError = describe(it) }) {
            val plan = io.github.alamo3.openblue.api.TripPlan.from(
                api.iacRoute(v.id, v.vin, from.lat to from.lon, dest.lat to dest.lon, chargerSoc, destinationSoc, chargeService?.vendorNum ?: 0, options.ifEmpty { listOf(22) }),
            )
            trip = plan
            tripError = when {
                plan.status == 1 -> "The route planner rejected the request (status 1)"
                plan.status == 2 -> "The route planner had an error (status 2)"
                plan.status == 3 -> "No EV route found to there"
                plan.routes.isEmpty() -> "The route planner answered but sent no route"
                else -> null
            }
        }
    }

    /** One route option code tried on its own (developer scan). */
    data class OptionResult(val code: Int, val status: Int?, val route: io.github.alamo3.openblue.api.TripRoute?, val error: String?)

    var scanResults by mutableStateOf<List<OptionResult>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set

    /**
     * Developer: asks the planner for each code in [codes] separately (one bad code can fail a
     * whole request), then shows every route that came back so they can be compared.
     */
    fun scanRouteOptions(chargerSoc: Int, destinationSoc: Int, codes: List<Int>) {
        val v = vehicle ?: return
        val dest = tripDestination ?: return
        val from = location ?: run { tripError = "Locate the car first"; locate(); return }
        if (scanning || codes.isEmpty()) return
        tripError = null
        trip = null
        scanResults = emptyList()
        scanning = true
        viewModelScope.launch {
            val results = mutableListOf<OptionResult>()
            for (code in codes) {
                val r = try {
                    if (!online || dryRunning) {
                        delay(150)
                        demoOptions = listOf(code)
                        showDemoTrip()
                        OptionResult(code, 0, trip?.routes?.firstOrNull(), null)
                    } else {
                        val plan = io.github.alamo3.openblue.api.TripPlan.from(
                            api.iacRoute(v.id, v.vin, from.lat to from.lon, dest.lat to dest.lon, chargerSoc, destinationSoc, chargeService?.vendorNum ?: 0, listOf(code)),
                        )
                        OptionResult(code, plan.status, plan.routes.firstOrNull()?.copy(option = code), null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    OptionResult(code, null, null, describe(e))
                }
                results += r
                scanResults = results.toList()
            }
            trip = io.github.alamo3.openblue.api.TripPlan(0, results.mapNotNull { it.route }, null)
            if (trip?.routes.isNullOrEmpty()) tripError = "None of the codes returned a route"
            scanning = false
        }
    }

    /** Screenshots and dry run: a made-up trip with two charging stops. */
    fun showDemoTrip() {
        val (lat, lon) = location?.let { it.lat to it.lon } ?: (43.6534 to -79.3841)
        if (tripDestination == null) tripDestination = Place("Demo destination", "About 450 km away", lat + 0.8, lon - 4.5)
        val dest = tripDestination!!
        val pts = (0..40).map { i -> val f = i / 40.0; (lat + (dest.lat - lat) * f + 0.15 * kotlin.math.sin(f * 3)) to (lon + (dest.lon - lon) * f) }
        fun stop(i: Int, name: String, net: String, a: Int, b: Int, km: Int) = io.github.alamo3.openblue.api.TripStop(
            name, net, "demo$i", pts[i].first, pts[i].second, a, b, 22 * 60L, km * 40, km * 1000, 350,
        )
        trip = io.github.alamo3.openblue.api.TripPlan(
            status = 0,
            reachedDestination = true,
            routes = demoOptions.mapIndexed { n, opt ->
                io.github.alamo3.openblue.api.TripRoute(
                    option = opt,
                    distanceM = 452_000 + n * 23_000, seconds = 5 * 3600 + 20 * 60 + n * 900, fee = 31 - n * 2,
                    stops = listOf(stop(14, "Highway Services", "Electrify Canada", 18, 75, 160), stop(29, "Lakeside Plaza", "Petro-Canada", 21, 70, 325)),
                    line = listOf(0 to pts.take(15), 1 to pts.subList(14, 21), 0 to pts.drop(20)),
                    arriveSoc = 34, unreachable = 0,
                )
            },
        )
    }

    /** Route option codes the demo trip answers (dry run uses what the screen asked for). */
    private var demoOptions = listOf(22)

    var chargeHistory by mutableStateOf<ChargeHistory?>(null)
        private set
    var chargeHistoryMonth by mutableStateOf(java.time.YearMonth.now())
        private set
    var chargeHistoryLoading by mutableStateOf(false)
        private set
    var chargeHistoryError by mutableStateOf<String?>(null)
        private set

    fun loadChargeHistory(month: java.time.YearMonth = chargeHistoryMonth) {
        val v = vehicle ?: return
        chargeHistoryMonth = month
        if (!online) return
        val profile = store.username ?: return
        chargeHistoryLoading = true
        chargeHistoryError = null
        val f = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")
        launchSafely(onDone = { chargeHistoryLoading = false }, onError = { chargeHistoryError = describe(it) }) {
            val r = api.iacOrders(v.id, profile, month.atDay(1).format(f), month.atEndOfMonth().format(f))
            if (chargeHistoryMonth == month) chargeHistory = ChargeHistory.from(r)
        }
    }

    // ------------------------------------------------------- Bluelink Store

    /** The store page to open: where, and the token it takes as its cookie. */
    data class StorePage(val url: String?, val token: String, val expiresIn: String?, val otherHosts: List<String>)

    var storePage by mutableStateOf<StorePage?>(null)
        private set
    var storeLoading by mutableStateOf(false)
        private set
    var storeError by mutableStateOf<String?>(null)
        private set

    /**
     * Gets a store token for the car and works out the store's address: the one in the car's
     * details (English or French to match the phone), else the token's reroute address, else
     * Hyundai Canada's store (commerce.hyundai.com/ca/…, where Bluelink tokens sign in). The
     * official app hides the store unless the car lists "Fod"; this asks anyway.
     */
    fun openStore() {
        val v = vehicle ?: return
        storeError = null
        if (!online) {
            if (storePage == null) storeError = "The demo has no Bluelink account, so there's no store to open."
            return
        }
        storeLoading = true
        launchSafely(onDone = { storeLoading = false }, onError = { storePage = null; storeError = describe(it) }) {
            val access = api.storeAccess(v.id)
            val french = java.util.Locale.getDefault().language == "fr"
            fun pick(en: String?, fr: String?) = if (french) fr ?: en else en ?: fr
            val listed = pick(caps.storeUrlEn, caps.storeUrlFr)
                ?: runCatching { api.storeUrls(v.id) }.getOrNull()?.let { (en, fr) -> pick(en, fr) }
            // Hyundai Canada's store, which answers for cars it doesn't list it for too.
            val canada = "https://commerce.hyundai.com/ca/${if (french) "fr" else "en"}/commerce/fod"
            val url = listed ?: access.rerouteUrl ?: canada
            storePage = StorePage(url, access.token, access.expiresIn, listOfNotNull(access.rerouteUrl).filter { it != url })
        }
    }

    /** Opens the store at an address typed in by hand, with the token already fetched. */
    fun openStoreAt(url: String) {
        val p = storePage ?: return
        val u = url.trim().let { if (it.startsWith("http")) it else "https://$it" }
        storePage = p.copy(url = u)
    }

    /** Demo and screenshots: the store token came back without an address. */
    fun showDemoStoreWithoutAddress() {
        storeError = null
        storePage = StorePage(null, "demo", null, emptyList())
    }

    fun closeStore() {
        storePage = null
        storeError = null
        storeCheck = null
    }

    /** Developer mode: what Bluelink says about this car that decides what the store offers. */
    var storeCheck by mutableStateOf<List<Pair<String, String>>?>(null)
        private set

    fun loadStoreCheck() {
        val v = vehicle ?: return
        if (!online) return
        launchSafely {
            val raw = api.selectVehicle(v.id)
            val entry = runCatching { api.vehicleListEntry(v.id) }.getOrNull()
            val car = raw["vehicle"] as? JsonObject
            fun f(o: JsonObject?, k: String) = o?.get(k)?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }?.ifBlank { null }
            val featureNames = (raw["featuresModel"] as? JsonObject)?.get("features")?.let { it as? kotlinx.serialization.json.JsonArray }
                ?.flatMap { cat -> ((cat as? JsonObject)?.get("features") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { f(it as? JsonObject, "featureName") } }
                .orEmpty()
            val keywords = Regex("fod|store|theme|ota|update|profile|ccnc|digital|commerce", RegexOption.IGNORE_CASE)
            // Any field in the vehicle details or list entry whose name mentions the store.
            val storeFields = listOfNotNull(car, entry).flatMap { o ->
                o.entries.filter { (k, _) -> keywords.containsMatchIn(k) }
                    .map { (k, value) -> k to ((value as? kotlinx.serialization.json.JsonPrimitive)?.content ?: value.toString()) }
            }.distinct()
            val rows = mutableListOf<Pair<String, String>>()
            rows += "Car" to listOfNotNull(f(car, "modelName"), f(car, "modelYear"), f(car, "trim")).joinToString(" · ")
            rows += "Model code" to listOfNotNull(f(car, "modelCode"), f(car, "vehicleKindCode")).joinToString(" / ")
            rows += "Generation" to (f(car, "genType") ?: "?") + (caps.genHeader?.takeIf { it.isNotEmpty() }?.let { " (header $it)" } ?: "")
            rows += "Bluelink subscription" to "${f(car, "subscriptionStatus") ?: "?"}, ends ${f(car, "subscriptionEndDate") ?: "?"}"
            rows += "Enrollment status" to (f(car, "enrollmentStatus") ?: "?")
            rows += "Lists the store (Fod)" to if ("Fod" in featureNames) "yes" else "no"
            rows += "Store address (English)" to (f(car, "fodWebManualUrlEn") ?: f(entry, "fodWebManualUrlEn") ?: "none")
            rows += "Store address (French)" to (f(car, "fodWebManualUrlFr") ?: f(entry, "fodWebManualUrlFr") ?: "none")
            val page = storePage
            rows += "Opened" to (page?.url ?: "nothing yet")
            rows += "Store token" to (page?.let { "handed out, lasts ${it.expiresIn ?: "?"} s" } ?: "not asked for yet")
            val related = featureNames.filter { keywords.containsMatchIn(it) }
            rows += "Related features" to (related.joinToString(", ").ifEmpty { "none" })
            if (storeFields.isNotEmpty()) rows += "Related fields" to storeFields.joinToString("\n") { (k, value) -> "$k = ${value.take(120)}" }
            rows += "All features" to featureNames.joinToString(", ").ifEmpty { "none listed" }
            storeCheck = rows
        }
    }

    // ------------------------------------------------------- developer: endpoint probe

    var probeResults by mutableStateOf<List<BluelinkClient.ProbeResult>>(emptyList())
        private set
    var probing by mutableStateOf(false)
        private set

    /**
     * Posts a send-to-car style body to each path in turn and records what comes back.
     * The destination is the car's own location (or the CN Tower), so a hit is harmless.
     */
    fun probeEndpoints(paths: List<String>, authorise: Boolean) {
        val v = vehicle ?: return
        if (!online || probing || paths.isEmpty()) return
        val (lat, lon) = location?.let { it.lat to it.lon } ?: (43.6426 to -79.3871)
        val body = kotlinx.serialization.json.buildJsonObject {
            put("vin", kotlinx.serialization.json.JsonPrimitive(v.vin))
            put("userName", kotlinx.serialization.json.JsonPrimitive(store.username.orEmpty()))
            store.pin?.let { put("pin", kotlinx.serialization.json.JsonPrimitive(it)) }
            put("actionType", kotlinx.serialization.json.JsonPrimitive("SEND"))
            put("poiInfoList", kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.buildJsonObject {
                    put("name", kotlinx.serialization.json.JsonPrimitive("Open Blue test"))
                    put("addr", kotlinx.serialization.json.JsonPrimitive(""))
                    put("src", kotlinx.serialization.json.JsonPrimitive("HERE"))
                    put("waypointID", kotlinx.serialization.json.JsonPrimitive(0))
                    put("lang", kotlinx.serialization.json.JsonPrimitive(1))
                    put("coord", kotlinx.serialization.json.buildJsonObject {
                        put("lat", kotlinx.serialization.json.JsonPrimitive(lat))
                        put("lon", kotlinx.serialization.json.JsonPrimitive(lon))
                        put("alt", kotlinx.serialization.json.JsonPrimitive(0))
                        put("type", kotlinx.serialization.json.JsonPrimitive(0))
                    })
                })
            })
        }
        probing = true
        probeResults = emptyList()
        viewModelScope.launch {
            val out = mutableListOf<BluelinkClient.ProbeResult>()
            for (p in paths) {
                out += try {
                    api.probe(p, v.id, body, authorise)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BluelinkClient.ProbeResult(p, -1, null, null, describe(e), "")
                }
                probeResults = out.toList()
                delay(400)
            }
            probing = false
        }
    }

    /** The car's last known location; [locate] asks the car for a fresh one. */
    var location by mutableStateOf(store.lastLocation?.takeUnless { it.lat == 0.0 && it.lon == 0.0 })
        private set

    fun dismissPendingClimate() { pendingClimate = null }

    // ------------------------------------------------------------- weather and place

    /** The weather where the car was last seen (or, failing that, where the phone is). */
    var weather by mutableStateOf(store.lastWeather)
        private set
    /** Street and town of the car's last known location, when the phone can look it up. */
    var place by mutableStateOf<String?>(null)
        private set
    /** True when [weather] is for the phone's location, not the car's. */
    var weatherNearPhone by mutableStateOf(false)
        private set
    private val weatherClient by lazy { io.github.alamo3.openblue.api.WeatherClient() }
    private var weatherJob: Job? = null

    init {
        // (Here, after the properties it uses: initialisers run in order.)
        if (online && screen == Screen.Main) refreshWeather()
    }

    private fun fresh(at: Long, minutes: Int) = System.currentTimeMillis() - at < minutes * 60_000L

    /** Refreshes the weather (at most every 15 minutes unless [force]) and the place name. */
    fun refreshWeather(force: Boolean = false) {
        if (!online || weatherJob?.isActive == true) return
        val w = weather
        val car = location
        weatherJob = viewModelScope.launch {
            if (car != null) place = withContext(Dispatchers.IO) { placeName(car.lat, car.lon) }
            if (!force && w != null && fresh(w.fetchedAt, 15)) return@launch
            val (at, nearPhone) = when {
                car != null -> (car.lat to car.lon) to false
                else -> (withContext(Dispatchers.IO) { phoneLocation() } ?: return@launch) to true
            }
            runCatching { withContext(Dispatchers.IO) { weatherClient.current(at.first, at.second) } }
                .onSuccess { weather = it; weatherNearPhone = nearPhone; store.lastWeather = it; updateWidgets() }
                .onFailure { android.util.Log.w("OpenBlue", "Weather unavailable", it) }
        }
    }

    private fun placeName(lat: Double, lon: Double): String? {
        val ctx = getApplication<Application>()
        if (!android.location.Geocoder.isPresent()) return null
        return runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(ctx, java.util.Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { a ->
                listOfNotNull(
                    listOfNotNull(a.subThoroughfare, a.thoroughfare).joinToString(" ").takeIf { it.isNotBlank() },
                    a.locality,
                ).joinToString(", ").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /** The phone's last known position, only if location is already allowed (never asks). */
    @android.annotation.SuppressLint("MissingPermission")
    private fun phoneLocation(): Pair<Double, Double>? {
        val ctx = getApplication<Application>()
        val ok = listOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION).any {
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (!ok) return null
        val lm = ctx.getSystemService(android.location.LocationManager::class.java) ?: return null
        return runCatching {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }?.let { it.latitude to it.longitude }
        }.getOrNull()
    }

    /** Screenshots: a few made-up charges this month. */
    fun showDemoChargeLog() {
        val now = System.currentTimeMillis()
        val h = 3_600_000L
        chargePrices = io.github.alamo3.openblue.work.ChargePrices(0.15, 0.48)
        chargeLog = listOf(
            io.github.alamo3.openblue.work.ChargeSession(now - 9 * h, now - 3 * h, 42, 80, true, false, 84.0, 0.15),
            io.github.alamo3.openblue.work.ChargeSession(now - 2 * h, now - h, 30, 78, false, true, 84.0, public = true, paid = 22.87),
        )
    }

    /** Screenshots: a made-up weather reading. */
    fun showDemoWeather(tempC: Double, code: Int = 2) {
        weather = io.github.alamo3.openblue.api.Weather(tempC, tempC - 2, code, true, System.currentTimeMillis())
        place = "100 Queen St W, Toronto"
    }

    fun locate() {
        val v = vehicle ?: return
        if (!canAct || !online) return
        val action = CommandProgress.Action.LOCATE
        if (developerMode && debug.dryRun) {
            dryRun(action) { it }
            if (location == null) location = io.github.alamo3.openblue.api.CarLocation(43.6534, -79.3841, 90.0, fetchedAt = System.currentTimeMillis())
            return
        }
        showProgress(CommandProgress(action, CommandProgress.Stage.WAITING, "This can take up to a minute."))
        launchSafely(onError = { finish(action, false, describe(it)) }) {
            val loc = if (isUs) usa.locate(v.id) else api.locate(v.id, isEv = v.fuelKindCode.equals("E", ignoreCase = true))
            store.lastLocation = loc
            location = loc
            updateWidgets()
            finish(action, true)
            refreshWeather(force = true)
        }
    }

    fun hornLights(horn: Boolean) = command(if (horn) CommandProgress.Action.HORN else CommandProgress.Action.LIGHTS) {
        if (isUs) usa.hornLights(it.id, horn) else api.hornLights(it.id, horn)
    }

    fun chargePort(open: Boolean) = command(
        if (open) CommandProgress.Action.PORT_OPEN else CommandProgress.Action.PORT_CLOSE,
        { it.copy(chargePortOpen = open) },
    ) { if (isUs) throw ApiException(null, "Charge-port control isn't available for US accounts yet") else api.chargePort(it.id, open) }

    /** Starts or stops charging at whatever the car is plugged into (Hyundai USA only). */
    fun carCharging(on: Boolean) = command(
        if (on) CommandProgress.Action.CHARGE_START else CommandProgress.Action.CHARGE_STOP,
        { it.copy(charging = on) },
    ) {
        if (!isUs) throw ApiException(null, "Starting and stopping charging is only available for US accounts")
        if (on) usa.startCharge(it.id) else usa.stopCharge(it.id)
    }

    fun batteryPreconditioning(on: Boolean) = command(
        if (on) CommandProgress.Action.PRECONDITION_ON else CommandProgress.Action.PRECONDITION_OFF,
        { it.copy(preconditioning = on) },
    ) { if (isUs) throw ApiException(null, "Battery preconditioning isn't available for US accounts yet") else api.batteryPreconditioning(it.id, on) }

    /** Saves AC and DC charge limits (percent, steps of 10). */
    fun setChargeLimits(ac: Int, dc: Int) {
        val v = vehicle ?: return
        if (!canAct) return
        val action = CommandProgress.Action.CHARGE_LIMITS
        if (developerMode && debug.dryRun) {
            dryRun(action) { it.copy(limitAc = ac, limitDc = dc) }
            return
        }
        showProgress(CommandProgress(action, CommandProgress.Stage.SENDING))
        launchSafely(onError = { finish(action, false, describe(it)) }) {
            val tx: String? = if (isUs) usa.setChargeLimits(v.id, ac, dc) else api.setChargeLimits(v.id, ac, dc)
            if (tx != null) {
                showProgress(CommandProgress(action, CommandProgress.Stage.WAITING))
                when (awaitCommand(v, tx, action)) {
                    CommandResult.SUCCESS -> finish(action, true)
                    CommandResult.FAILED -> finish(action, false, "The car didn't accept the new limits.")
                    CommandResult.TIMEOUT -> finish(action, false, "No answer from the car yet. It may still go through, so check again in a minute.")
                }
            } else {
                finish(action, true, "The car picks them up next time it connects.")
                try {
                    applyStatus(fetchCached(v.id))
                } catch (e: ApiException) {
                    // The limits are saved; the status will catch up on the next refresh.
                }
            }
        }
    }

    // ------------------------------------------------------------ schedules

    /** Schedules kept on Bluelink's servers; null until loaded. */
    var climateSchedule by mutableStateOf<ClimateSchedule?>(null)
        private set
    var chargeSchedule by mutableStateOf<ChargeWindow?>(null)
        private set
    var schedulesLoading by mutableStateOf(false)
        private set
    /** Why the schedules couldn't be read, per kind (the car may not support one of them). */
    var climateScheduleError by mutableStateOf<String?>(null)
        private set
    var chargeScheduleError by mutableStateOf<String?>(null)
        private set

    val hasChargeSchedule: Boolean get() = vehicle?.fuelKindCode.equals("E", ignoreCase = true)

    fun loadSchedules() {
        val v = vehicle ?: return
        if (!online || schedulesLoading) return
        schedulesLoading = true
        viewModelScope.launch {
            try {
                try {
                    climateSchedule = api.climateSchedule(v.id, tempTable)
                    climateScheduleError = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    climateScheduleError = describe(e)
                }
                if (hasChargeSchedule) {
                    try {
                        chargeSchedule = api.chargeSchedule(v.id) ?: ChargeWindow()
                        chargeScheduleError = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        chargeScheduleError = describe(e)
                    }
                }
            } finally {
                schedulesLoading = false
            }
        }
    }

    fun saveClimateSchedule(schedule: ClimateSchedule) = saveSchedule(CommandProgress.Action.SCHEDULE_CLIMATE) { v ->
        val tx = api.saveClimateSchedule(v.id, schedule, tempTable)
        climateSchedule = schedule
        tx
    }

    fun saveChargeSchedule(window: ChargeWindow) = saveSchedule(CommandProgress.Action.SCHEDULE_CHARGE) { v ->
        val tx = api.saveChargeSchedule(v.id, window)
        chargeSchedule = window
        tx
    }

    private fun saveSchedule(action: CommandProgress.Action, send: suspend (VehicleInfo) -> String?) {
        val v = vehicle ?: return
        if (!canAct) return
        showProgress(CommandProgress(action, CommandProgress.Stage.SENDING))
        launchSafely(onError = { finish(action, false, describe(it)) }) {
            val tx = send(v)
            if (tx != null) {
                showProgress(CommandProgress(action, CommandProgress.Stage.WAITING))
                when (awaitCommand(v, tx, action)) {
                    CommandResult.SUCCESS -> finish(action, true)
                    CommandResult.FAILED -> finish(action, false, "The car didn't accept the schedule.")
                    CommandResult.TIMEOUT -> finish(action, false, "No answer from the car yet. It may still go through; reopen this screen in a minute to check.")
                }
            } else {
                finish(action, true)
            }
            loadSchedules()
        }
    }

    // ------------------------------------------------------------ developer mode

    /** Plays a command's progress locally and applies its effect to the simulated car. */
    private fun dryRun(action: CommandProgress.Action, effect: (DebugState) -> DebugState) {
        showProgress(CommandProgress(action, CommandProgress.Stage.SENDING, "Dry run: the car isn't contacted."))
        viewModelScope.launch {
            delay(900)
            showProgress(CommandProgress(action, CommandProgress.Stage.WAITING, "Dry run: the car isn't contacted."))
            delay(1_800)
            debug = effect(debug)
            finish(action, true, "Dry run")
        }
    }

    fun changeDeveloperMode(on: Boolean) {
        store.developerMode = on
        developerMode = on
        if (!on) debug = DebugState()
    }

    fun updateDebug(block: (DebugState) -> DebugState) {
        debug = block(debug)
    }

    /** Shows the progress strip in a given state, to check how it looks. */
    fun previewProgress(stage: CommandProgress.Stage) {
        val action = CommandProgress.Action.CLIMATE_START
        when (stage) {
            CommandProgress.Stage.DONE -> finish(action, true)
            CommandProgress.Stage.FAILED -> finish(action, false, "Preview of a failure message.")
            else -> showProgress(CommandProgress(action, stage))
        }
    }

    fun clearProgressPreview() {
        clearProgressJob?.cancel()
        progress = null
    }

    /** Map heating1 onto what this car accepts: split cars use 2/3/4, others a single on (1)/off (0). */
    fun updateEditor(block: (ClimateSettings) -> ClimateSettings) {
        editor = block(editor)
        store.lastClimate = editor
    }

    fun cycleSeat(index: Int) = updateEditor { e -> e.withSeat(index, caps.nextSeatLevel(index, e.seats[index]).code) }

    // --------------------------------------------------------- surround view

    fun loadSurroundView(force: Boolean = false) {
        val v = vehicle ?: return
        if (svmLoaded && !force) return
        // Archived photos show straight away, even offline.
        if (svm.isEmpty() && archive != null) {
            viewModelScope.launch { svm = withContext(Dispatchers.IO) { archive.list(v.id) } }
        }
        if (!online) {
            svmLoaded = true
            return
        }
        if (force) refreshing = true
        launchSafely(onDone = { svmLoaded = true; refreshing = false }) {
            keepSurroundView(v.id, fetchSurroundView(v.id))
        }
    }

    private suspend fun fetchSurroundView(id: String) = if (isUs) usa.lastSurroundView(id) else api.lastSurroundView(id)

    /** Archives [latest] and shows everything we have. */
    private suspend fun keepSurroundView(vehicleId: String, latest: List<SvmCapture>) {
        svm = if (archive != null) {
            withContext(Dispatchers.IO) {
                archive.add(vehicleId, latest)
                archive.list(vehicleId)
            }
        } else {
            latest.map { SvmShot.of(it) }
        }
    }

    /** Asks the car for new photos, then polls until a capture newer than the last one shows up. */
    fun captureSurroundView() {
        val v = vehicle ?: return
        if (!canAct) return
        if (developerMode && debug.dryRun) {
            dryRun(CommandProgress.Action.CAMERA) { it }
            return
        }
        val action = CommandProgress.Action.CAMERA
        showProgress(CommandProgress(action, CommandProgress.Stage.SENDING))
        launchSafely(onError = { finish(action, false, describe(it)) }) {
            // What Hyundai already holds, so an old set isn't taken for the new one.
            val held = try { fetchSurroundView(v.id).firstOrNull()?.utcTime } catch (e: ApiException) { null }
            val before = held ?: svm.firstOrNull()?.utcTime
            if (isUs) usa.requestSurroundView(v.id) else api.requestSurroundView(v.id)
            showProgress(CommandProgress(action, CommandProgress.Stage.WAITING, "This usually takes about a minute."))
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                delay(10_000)
                val latest = try {
                    fetchSurroundView(v.id)
                } catch (e: ApiException) {
                    continue
                }
                if (latest.isNotEmpty() && latest.first().utcTime != before) {
                    keepSurroundView(v.id, latest)
                    svmLoaded = true
                    finish(action, true)
                    return@launchSafely
                }
            }
            finish(action, false, "The car hasn't sent photos yet. Pull down on this screen in a minute to check again.")
        }
    }

    /** Removes a set of photos from this phone's archive (Bluelink keeps its own latest copy). */
    fun deleteSurroundView(shot: SvmShot) {
        val v = vehicle ?: return
        val time = shot.utcTime ?: return
        viewModelScope.launch {
            svm = withContext(Dispatchers.IO) {
                archive?.remove(v.id, time)
                archive?.list(v.id) ?: svm.filter { it !== shot }
            }
        }
    }

    /** Saves the photos (all views, or just [only]) to the phone's gallery. */
    fun exportSurroundView(shot: SvmShot, only: String? = null) {
        if (!Gallery.supported) {
            message = "Saving to the gallery needs Android 10 or newer"
            return
        }
        val context = getApplication<Application>()
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val views = shot.views().filter { only == null || it.first == only }
                    Gallery.save(context, shot.takenAt, views)
                }.getOrDefault(0)
            }
            message = when (saved) {
                0 -> "Couldn't save to the gallery"
                1 -> "Saved to Pictures/Open Blue"
                else -> "Saved $saved photos to Pictures/Open Blue"
            }
        }
    }

    // --------------------------------------------------------------- presets

    fun loadPresets() {
        val v = vehicle ?: return
        task("Loading presets") { serverPresets = if (isUs) emptyList() else api.serverPresets(v.id, tempTable) }
    }

    private var coolSaved by mutableStateOf(store.quickPreset(false))
    private var warmSaved by mutableStateOf(store.quickPreset(true))

    /** Cool-down or Warm-up mode: what the driver saved, else 62 °F for 10 min or 82 °F for 30 min. */
    fun quickPreset(warm: Boolean): ClimateSettings {
        (if (warm) warmSaved else coolSaved)?.let { return it }
        val target = if (warm) "82" else "62"
        val temp = tempTable.firstOrNull { !it.isLimit && it.fahrenheit == target }?.celsiusValue ?: if (warm) 27.0 else 17.0
        return if (!warm) {
            ClimateSettings(name = "Cool-down Mode", tempC = temp, durationMin = 10)
        } else {
            val heating = if (caps.splitHeating) Heating.STEERING_REAR_MIRRORS.code else Heating.ALL.code
            ClimateSettings(name = "Warm-up Mode", tempC = temp, durationMin = 30, heating = heating)
        }
    }

    fun saveQuickPreset(warm: Boolean, p: ClimateSettings) {
        val named = p.copy(name = p.name.trim().ifEmpty { if (warm) "Warm-up Mode" else "Cool-down Mode" })
        store.saveQuickPreset(warm, named)
        if (warm) warmSaved = named else coolSaved = named
        message = "Saved \"${named.name}\""
    }

    fun saveLocalPreset(name: String) {
        val p = editor.copy(name = name.trim().ifEmpty { "Preset ${localPresets.size + 1}" })
        localPresets = localPresets.filterNot { it.name == p.name } + p
        store.localPresets = localPresets
        message = "Saved \"${p.name}\""
    }

    fun deleteLocalPreset(p: ClimateSettings) {
        localPresets = localPresets - p
        store.localPresets = localPresets
        message = "Deleted \"${p.name}\""
    }

    fun editPreset(p: ClimateSettings) {
        updateEditor { p }
        message = "Loaded \"${p.name}\" into the controls above"
    }

    // -------------------------------------------------------------- settings

    fun setFormat(f: ClimateFormat) {
        store.climateFormat = f
        climateFormat = f
    }

    fun changeConfirmUnlock(on: Boolean) {
        store.confirmUnlock = on
        confirmUnlock = on
        updateWidgets()  // its Unlock button asks, or doesn't
    }

    /** Charges worked out from the car's reports, oldest first. */
    var chargeLog by mutableStateOf(store.chargeLog.sessions)
        private set
    var chargePrices by mutableStateOf(store.chargePrices)
        private set

    fun changeChargePrices(p: io.github.alamo3.openblue.work.ChargePrices) {
        // Charges logged before a price was set take the first one entered.
        fun fill(old: Double?, new: Double?, place: ChargePlace, l: List<ChargeSession>) =
            if (old == null && new != null) l.map { if (it.place == place && it.rate == null) it.copy(rate = new) else it } else l
        val filled = fill(chargePrices.away, p.away, ChargePlace.WORK, fill(chargePrices.home, p.home, ChargePlace.HOME, store.chargeLog.sessions))
        store.chargePrices = p
        chargePrices = p
        saveChargeLog(filled)
    }

    private fun saveChargeLog(sessions: List<ChargeSession>) {
        val before = store.chargeLog.sessions
        store.chargeLog = store.chargeLog.copy(sessions = sessions)
        chargeLog = sessions
        // Saved monthly PDFs include costs, so redo the ones this changed.
        if (!online) return
        val zone = java.time.ZoneId.systemDefault()
        val months = ((before - sessions.toSet()) + (sessions - before.toSet()))
            .map { java.time.YearMonth.from(java.time.Instant.ofEpochMilli(it.end).atZone(zone)) }.toSet()
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) { runCatching { io.github.alamo3.openblue.work.ReportArchive.rebuild(ctx, months) } }
    }

    /** Changes one charge, found by when it started. */
    private fun editCharge(s: ChargeSession, change: (ChargeSession) -> ChargeSession?) =
        saveChargeLog(store.chargeLog.sessions.mapNotNull { if (it.after == s.after) change(it) else it })

    /** Files a charge as home, work or public (with that price), or removes it ([place] = null). */
    fun changeCharge(s: ChargeSession, place: ChargePlace?) = editCharge(s) {
        if (place == null) null else it.copy(
            home = place == ChargePlace.HOME, public = place == ChargePlace.PUBLIC,
            rate = when (place) {
                ChargePlace.HOME -> chargePrices.home
                ChargePlace.WORK -> chargePrices.away
                ChargePlace.PUBLIC -> null
            },
        )
    }

    /** Corrects the battery levels of a charge the app only caught part of. */
    fun changeChargeLevels(s: ChargeSession, from: Int, to: Int) {
        if (from == s.from && to == s.to) return
        editCharge(s) { it.copy(from = from, to = to, fixed = true) }
    }

    /** What a public charge cost in total. */
    fun changeChargePaid(s: ChargeSession, paid: Double?) = editCharge(s) { it.copy(paid = paid) }

    /** Sets which kind of charger a charge used. */
    fun changeChargeLevel(s: ChargeSession, level: Int) = editCharge(s) { it.copy(set = level, dc = level == 3) }

    /** The charge the cost reminder was about, until the charging log has shown it. */
    var askCostFor by mutableStateOf<Long?>(null)

    fun openChargeCost(after: Long) {
        chargeLog = store.chargeLog.sessions
        askCostFor = after
    }

    /** Past reports from the car, for the graphs. */
    var history by mutableStateOf(store.history)
        private set

    var themeMode by mutableStateOf(store.themeMode)
        private set
    var accentFromPaint by mutableStateOf(store.accentFromPaint)
        private set
    var homeTiles by mutableStateOf(store.homeTiles)
        private set
    var homeButtons by mutableStateOf(store.homeButtons)
        private set
    var widgetButtons by mutableStateOf(store.widgetButtons)
        private set
    var gasPrice by mutableStateOf(store.gasPrice)
        private set
    var gasMpg by mutableStateOf(store.gasMpg)
        private set
    var autoGasPrice by mutableStateOf(store.autoGasPrice)
        private set
    var autoGasWeek by mutableStateOf(store.autoGasWeek)
        private set
    /** The typed price, or the weekly average. */
    val gasPriceUsed: Double? get() = gasPrice ?: autoGasPrice

    fun changeThemeMode(m: io.github.alamo3.openblue.ui.ThemeMode) {
        store.themeMode = m
        themeMode = m
        io.github.alamo3.openblue.ui.Look.mode = m
    }

    var iconEmblem by mutableStateOf(online && io.github.alamo3.openblue.ui.AppIcon.emblem(getApplication()))
        private set

    fun changeIconEmblem(on: Boolean) {
        iconEmblem = on
        if (!online) return
        io.github.alamo3.openblue.ui.AppIcon.setEmblem(getApplication(), on)
        io.github.alamo3.openblue.ui.AppIcon.apply(getApplication())
    }

    fun changeAccentFromPaint(on: Boolean) {
        store.accentFromPaint = on
        accentFromPaint = on
        io.github.alamo3.openblue.ui.Look.accent = if (on) carPaint.swatch else null
    }

    fun changeHomeTiles(l: List<io.github.alamo3.openblue.ui.HomeTile>) {
        store.homeTiles = l
        homeTiles = l
    }

    fun changeHomeButtons(l: List<io.github.alamo3.openblue.ui.HomeButton>) {
        store.homeButtons = l
        homeButtons = l
    }

    fun changeWidgetButtons(l: List<io.github.alamo3.openblue.ui.WidgetButton>) {
        store.widgetButtons = l
        widgetButtons = l
        updateWidgets()
    }

    fun refreshGasPrice() {
        if (!online) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { io.github.alamo3.openblue.api.GasPrices.refresh(store) }
            autoGasPrice = store.autoGasPrice
            autoGasWeek = store.autoGasWeek
        }
    }

    /** Screenshots. */
    fun showDemoGasPrice() {
        autoGasPrice = 3.124
        autoGasWeek = "12/21/26"
    }

    fun changeGas(price: Double?, mpg: Double?) {
        store.gasPrice = price
        store.gasMpg = mpg
        gasPrice = price
        gasMpg = mpg
    }

    /** Screenshots: made-up drives across this month. */
    fun showDemoMonthTrips() {
        val month = java.time.YearMonth.now()
        trips = (1..month.lengthOfMonth() step 2).map {
            io.github.alamo3.openblue.api.EvTrip(
                start = "%s-%02d 08:10:00".format(month, it), miles = 14.0 + it % 9, totalWh = 5200.0, driveWh = 3900.0 + it % 7 * 200,
                climateWh = 900.0 + it % 5 * 100, accessoriesWh = 250.0, batteryCareWh = 180.0, regenWh = 800.0 + it % 4 * 90,
            )
        }
    }

    /** Screenshots: two months of made-up reports. */
    fun showDemoHistory() {
        val now = System.currentTimeMillis()
        val day = 24 * 3_600_000L
        var odo = 1000.0
        var level = 80
        history = (60 downTo 0).flatMap { d ->
            val used = 6 + (d * 7) % 11
            val miles = used * 2.6 + d % 4
            if (level - used < 25) level = 80
            val morning = level
            level -= used
            odo += miles
            listOf(
                io.github.alamo3.openblue.work.Reading(now - d * day - 12 * 3_600_000L, morning, morning * 2.8 - d % 5, odo - miles, 88 - d % 6, tires = listOf(37, 37, 36, 37)),
                io.github.alamo3.openblue.work.Reading(now - d * day - 3 * 3_600_000L, level, level * 2.8, odo, 86 - d % 5, tires = listOf(37 - d % 2, 37, 36 - (d % 9) / 8, 37)),
                io.github.alamo3.openblue.work.Reading(now - d * day, level - 1, (level - 1) * 2.8, odo, 85 - d % 4, tires = listOf(37, 37, 36, 37)),
            )
        }
        val h = 3_600_000L
        chargePrices = io.github.alamo3.openblue.work.ChargePrices(0.15, 0.20)
        chargeLog = (11 downTo 0).flatMap { m ->
            (0..3).map { i ->
                val end = now - m * 30 * day - i * 7 * day - 5 * h
                io.github.alamo3.openblue.work.ChargeSession(end - 6 * h, end, 30 + (m + i) % 4 * 5, 80, i == 0 || i == 2, i == 3, 84.0, if (i == 3) null else if (i == 1) 0.20 else 0.15, kw = if (i == 3) 120.0 else if (i == 1) 1.4 else 7.2, public = i == 3, paid = if (i == 3) 19.75 + m % 3 else null)
            }
        }.sortedBy { it.end }
    }

    var parkCarName by mutableStateOf(store.parkCarName)
        private set
    var parkedAt by mutableStateOf(store.parkedAt)
        private set
    var chargingNotice by mutableStateOf(store.chargingNotice)
        private set

    fun setParkCar(address: String?, name: String?) {
        store.parkCarAddress = address
        store.parkCarName = name
        parkCarName = name
    }

    fun changeChargingNotice(on: Boolean) {
        store.chargingNotice = on
        chargingNotice = on
        updateWidgets()
    }

    var departures by mutableStateOf(store.departures)
        private set

    fun saveDeparture(d: io.github.alamo3.openblue.work.Departure) =
        saveDepartures(if (departures.any { it.id == d.id }) departures.map { if (it.id == d.id) d else it } else departures + d)

    fun deleteDeparture(id: Int) {
        if (online) io.github.alamo3.openblue.work.LeaveBy.cancel(getApplication(), id)
        saveDepartures(departures.filter { it.id != id })
    }

    private fun saveDepartures(l: List<io.github.alamo3.openblue.work.Departure>) {
        store.departures = l
        departures = l
        if (online) io.github.alamo3.openblue.work.LeaveBy.schedule(getApplication(), store)
    }

    var watchUnlock by mutableStateOf(store.watchUnlock)
        private set

    fun changeWatchUnlock(on: Boolean) {
        store.watchUnlock = on
        watchUnlock = on
        updateWidgets()
    }

    var tempUnit by mutableStateOf(store.tempUnit)
        private set
    var distanceUnit by mutableStateOf(store.distanceUnit)
        private set
    /** Units for the whole app; read on every draw, so a change on the phone is picked up too. */
    val units: io.github.alamo3.openblue.ui.Units get() = io.github.alamo3.openblue.ui.Units.of(tempUnit, distanceUnit)

    fun changeTempUnit(u: io.github.alamo3.openblue.ui.TempUnit) {
        store.tempUnit = u
        tempUnit = u
        updateWidgets()
    }

    fun changeDistanceUnit(u: io.github.alamo3.openblue.ui.DistanceUnit) {
        store.distanceUnit = u
        distanceUnit = u
        updateWidgets()
    }

    var home by mutableStateOf(store.homeLocation)
        private set
    /** Whether the car's last known location is the saved home (null when either is unknown). */
    val carAtHome: Boolean? get() = home?.let { h -> location?.let { it.metresTo(h) < 150 } }

    /** Saves the car's current location as home, or forgets it. */
    fun changeHome(set: Boolean) {
        val h = if (set) location ?: return else null
        store.homeLocation = h
        home = h
        updateWidgets()
    }

    var work by mutableStateOf(store.workLocation)
        private set
    val carAtWork: Boolean? get() = work?.let { w -> location?.let { it.metresTo(w) < 150 } }

    /** Saves the car's current location as work, or forgets it. */
    fun changeWork(set: Boolean) {
        val w = if (set) location ?: return else null
        store.workLocation = w
        work = w
    }

    var weatherAnimations by mutableStateOf(store.weatherAnimations)
        private set
    var weatherPreview by mutableStateOf(store.weatherPreview)
        private set

    fun changeWeatherAnimations(on: Boolean) {
        store.weatherAnimations = on
        weatherAnimations = on
        if (!on) changeWeatherPreview(null)
        if (online) io.github.alamo3.openblue.widget.WeatherWorker.sync(getApplication(), store, now = true)
        updateWidgets()
    }

    fun changeWeatherPreview(name: String?) {
        store.weatherPreview = name
        weatherPreview = name
        updateWidgets()
    }

    var widgetAskClimate by mutableStateOf(store.widgetAskClimate)
        private set

    fun changeWidgetAskClimate(on: Boolean) {
        store.widgetAskClimate = on
        widgetAskClimate = on
        updateWidgets()
    }

    // ------------------------------------------------------------- the car's look

    /** Settings' choice of 3D model (null = from the car's model name). */
    var carBodyOverride by mutableStateOf(if (online) io.github.alamo3.openblue.ui.CarBody.override(app) else null)
        private set
    val carBody: io.github.alamo3.openblue.ui.CarBody
        get() = carBodyOverride ?: io.github.alamo3.openblue.ui.CarBody.forModel(vehicle?.model)
    private var paintChoice by mutableStateOf(if (online) io.github.alamo3.openblue.ui.CarPaint.chosen(app) else null)
    val carPaint: io.github.alamo3.openblue.ui.CarPaint
        get() = io.github.alamo3.openblue.ui.CarPaint.effective(paintChoice, carBody)

    fun changeCarBody(body: io.github.alamo3.openblue.ui.CarBody?) {
        carBodyOverride = body
        if (online) io.github.alamo3.openblue.ui.CarBody.setOverride(getApplication(), body)
        refreshLook()
        updateWidgets()
    }

    fun changeCarPaint(paint: io.github.alamo3.openblue.ui.CarPaint) {
        paintChoice = paint
        if (online) io.github.alamo3.openblue.ui.CarPaint.set(getApplication(), paint)
        refreshLook()
        updateWidgets()
    }

    /** The accent colour and launcher icon follow the car's model and paint. */
    private fun refreshLook() {
        if (accentFromPaint) io.github.alamo3.openblue.ui.Look.accent = carPaint.swatch
        if (online) {
            io.github.alamo3.openblue.ui.AppIcon.apply(getApplication())
            iconEmblem = io.github.alamo3.openblue.ui.AppIcon.emblem(getApplication())
        }
    }

    /** Screenshots: show another body and colour. */
    fun showDemoLook(body: io.github.alamo3.openblue.ui.CarBody?, paint: io.github.alamo3.openblue.ui.CarPaint) {
        carBodyOverride = body
        paintChoice = paint
    }

    // ------------------------------------------------------------- drives and energy
    var trips by mutableStateOf<List<io.github.alamo3.openblue.api.EvTrip>>(emptyList())
        private set
    var tripsLoading by mutableStateOf(false)
        private set
    var tripsError by mutableStateOf<String?>(null)
        private set

    private var tripsAsked = 0L

    fun refreshTripsIfOld() {
        if (System.currentTimeMillis() - tripsAsked > 30 * 60_000) loadTrips()
    }

    fun loadTrips() {
        val v = vehicle ?: return
        if (!online || !isUs || isKia || tripsLoading) return
        val disk = io.github.alamo3.openblue.data.TripStore(getApplication(), v.id)
        tripsLoading = true
        tripsAsked = System.currentTimeMillis()
        tripsError = null
        viewModelScope.launch {
            trips = withContext(Dispatchers.IO) { disk.load() }
            runCatching { usa.tripDetails(v.id) }
                .onSuccess { body ->
                    trips = io.github.alamo3.openblue.api.Trips.merge(trips, io.github.alamo3.openblue.api.Trips.parse(body))
                    withContext(Dispatchers.IO) { disk.save(trips) }
                }
                .onFailure { tripsError = "Couldn't get your drives: ${it.message}" }
            tripsLoading = false
        }
    }

    /** Range in miles from your own recent driving. */
    fun yourRange(): Int? = io.github.alamo3.openblue.work.History.yourRange(
        history, chargePrices.packKwh, status?.let { io.github.alamo3.openblue.ui.CarStatus.from(it, tempTable).battery }, System.currentTimeMillis(),
    )

    /** Screenshots: a week of drives. */
    fun showDemoTrips() {
        trips = (0..6).map {
            io.github.alamo3.openblue.api.EvTrip(
                start = "2026-12-%02d 08:1%d:00".format(22 - it, it), miles = 12.0 + it * 3, totalWh = 3900.0 + it * 700,
                driveWh = 2900.0 + it * 600, climateWh = 700.0 + it * 60, accessoriesWh = 210.0 + it * 30, batteryCareWh = 90.0 + it * 10, regenWh = 500.0 + it * 80,
            )
        }
    }

    /** Looks for a newer build; [quiet] only mentions it if there is one. */
    /** Hidden for an IONIQ 5 that isn't an N; a sound that's already playing can still be stopped. */
    val showEngineSound: Boolean
        get() = sound.soundOn || sound.autoSound || !io.github.alamo3.openblue.ui.CarBody.isPlainIoniq5(vehicle?.model, vehicle?.nickname, caps.trim)

    override fun onCleared() {
        sound.release()
        super.onCleared()
    }

    // ---------------------------------------------------------- notifications

    var notifyCommands by mutableStateOf(store.notifyCommands)
        private set
    var watchEnabled by mutableStateOf(store.watchEnabled)
        private set
    var watchMinutes by mutableStateOf(store.watchMinutes)
        private set
    var alertsOn by mutableStateOf(AlertKind.entries.associateWith { store.alertOn(it.key) })
        private set

    /** True the first time it's asked (per sign-in), so the app requests notification permission once. */
    fun takeNotificationPrompt(): Boolean {
        if (!online || store.askedNotifications) return false
        store.askedNotifications = true
        return true
    }

    fun changeNotifyCommands(on: Boolean) {
        store.notifyCommands = on
        notifyCommands = on
    }

    fun changeWatch(on: Boolean) {
        store.watchEnabled = on
        watchEnabled = on
        // Start fresh, so a state that was already there doesn't count as a change.
        if (on) store.watchMemory = io.github.alamo3.openblue.work.WatchMemory()
        if (online) StatusWatchWorker.sync(getApplication(), store, replace = true)
    }

    fun changeWatchMinutes(minutes: Int) {
        store.watchMinutes = minutes
        watchMinutes = minutes
        if (online) StatusWatchWorker.sync(getApplication(), store, replace = true)
    }

    fun changeAlert(kind: AlertKind, on: Boolean) {
        store.setAlertOn(kind.key, on)
        alertsOn = alertsOn + (kind to on)
    }

    fun loadDiagnostics() {
        val v = vehicle ?: return
        task("Fetching vehicle data") {
            if (isUs) {
                diagnostics = prettyJson.encodeToString(
                    JsonElement.serializer(),
                    io.github.alamo3.openblue.api.Redact.json(usa.rawData(v.id)),
                )
                return@task
            }
            val raw = api.selectVehicle(v.id)
            // What the climate start depends on: the vehicle list entry (vehicleGeneration), the
            // key chosen from it, and the last command sent with its answer.
            val extra = buildJsonObject {
                put("climateKey", api.climateKey())
                put("climateFormatSetting", store.climateFormat.name)
                put("genTypeHeader", caps.genHeader?.ifEmpty { "(absent)" } ?: "(not fetched)")
                store.learnedClimateKey?.let { put("learnedClimateKey", it) }
                runCatching { api.vehicleListEntry(v.id) }.getOrNull()?.let { put("vhcllst", it) }
                api.lastCommand?.let { put("lastCommand", it) }
            }
            // Shown for copying and sharing, so nothing that identifies the car or its owner.
            val shared = JsonObject(raw + ("openBlueDebug" to extra))
            diagnostics = prettyJson.encodeToString(JsonElement.serializer(), io.github.alamo3.openblue.api.Redact.json(shared))
        }
    }
}
