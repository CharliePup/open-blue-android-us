package io.github.alamo3.openblue.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.api.CarLocation
import io.github.alamo3.openblue.api.ClimateFormat
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.VehicleCaps
import io.github.alamo3.openblue.api.VehicleInfo
import io.github.alamo3.openblue.api.int
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Everything is kept in EncryptedSharedPreferences (AES-256, key in the Android
 * Keystore). Nothing leaves the phone except the requests to mybluelink.ca.
 */
class SecureStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(encryptedPrefs(context)) {
        app = context.applicationContext
    }

    /** For notifications; null in tests. */
    private var app: Context? = null

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private const val KEY_DEVICE = "deviceId"

        /** Written while signing in; removed on sign-out. */
        private val SESSION_KEYS = listOf("username", "password", "pin", "accessToken", "refreshToken", "tokenExpiresAt")
        /** Also removed on sign-out, so nothing reaches or shows the car without a login. */
        private val CAR_ACCESS_KEYS = listOf("vehicle", "caps", "cachedStatus", "usDetails", "serverPresetsCache", "widgetPending", "widgetNote", "activeSession", "payCardId")
        /** Belong to this phone, not to an account. */
        private val SHARED_KEYS = listOf(KEY_DEVICE, "brand", "localPresets", "coolPreset", "warmPreset", "stationKey", "googleKey", "useGoogle")

        /**
         * Left out of backups besides the login: this install's own state, and the two unlock
         * protections, so a backup file can never switch one off.
         */
        private val NOT_BACKED_UP = setOf(
            KEY_DEVICE, "brand", "dataAccount", "dataCar", "lastLocation", "statusLocation", "askedCost", "watchMemory",
            "askedNotifications", "weatherPreview", "confirmUnlock", "watchUnlock", "developerMode", "googleKey",
        )

        private fun encryptedPrefs(context: Context): SharedPreferences {
            val key = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                "openblue_secure",
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }

    private fun read(k: String): String? = prefs.getString(k, null)
    private fun write(k: String, v: String?) = prefs.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply()

    /**
     * Stable per-install device ID. Bluelink asks for an emailed/SMS code the
     * first time it sees a device ID, so this must never change between logins.
     */
    val deviceId: String
        get() = read(KEY_DEVICE) ?: UUID.randomUUID().toString().also { write(KEY_DEVICE, it) }

    /** Which brand's service the account belongs to; chosen on the login screen. */
    var brand: Brand
        get() = Brand.entries.firstOrNull { it.name == read("brand") } ?: Brand.HYUNDAI
        set(v) = write("brand", v.name)
    /** The climate payload key that worked after Bluelink refused the other one (6452); Automatic only. */
    var learnedClimateKey: String?
        get() = read("learnedClimateKey")
        set(v) = write("learnedClimateKey", v)
    var username: String?
        get() = read("username")
        set(v) = write("username", v)
    var password: String?
        get() = read("password")
        set(v) = write("password", v)
    var pin: String?
        get() = read("pin")
        set(v) = write("pin", v)
    var accessToken: String?
        get() = read("accessToken")
        set(v) = write("accessToken", v)
    /** OAuth refresh token (USA client only; Canada re-logins instead). Rotates on every refresh. */
    var refreshToken: String?
        get() = read("refreshToken")
        set(v) = write("refreshToken", v)
    var tokenExpiresAt: Long
        get() = prefs.getLong("tokenExpiresAt", 0L)
        set(v) = prefs.edit().putLong("tokenExpiresAt", v).apply()
    var caps: VehicleCaps?
        get() = read("caps")?.let { runCatching { json.decodeFromString<VehicleCaps>(it) }.getOrNull() }
        set(v) = write("caps", v?.let { json.encodeToString(it) })

    /** Which JSON key climate settings go under; AUTO picks from the vehicle's genType. */
    var climateFormat: ClimateFormat
        get() = read("climateFormat")?.let { runCatching { ClimateFormat.valueOf(it) }.getOrNull() } ?: ClimateFormat.AUTO
        set(v) = write("climateFormat", v.name)

    /** Shows the floating developer panel. */
    var developerMode: Boolean
        get() = prefs.getBoolean("developerMode", false)
        set(v) = prefs.edit().putBoolean("developerMode", v).apply()

    /** Trip planning route option (22 Recommended, 21 Fastest, 23 Economical). */
    var routeStyle: Int
        get() = prefs.getInt("routeStyle", if (prefs.getBoolean("avoidTolls", false)) 23 else 22)
        set(v) = prefs.edit().putInt("routeStyle", v).apply()

    /** Ask for fingerprint/screen lock before unlocking the car. */
    var confirmUnlock: Boolean
        get() = prefs.getBoolean("confirmUnlock", true)
        set(v) = prefs.edit().putBoolean("confirmUnlock", v).apply()

    var vehicle: VehicleInfo?
        get() = read("vehicle")?.let { runCatching { json.decodeFromString<VehicleInfo>(it) }.getOrNull() }
        set(v) = write("vehicle", v?.let { json.encodeToString(it) })

    /** The two quick modes on the Climate tab, once the driver has changed them. */
    fun quickPreset(warm: Boolean): ClimateSettings? =
        read(if (warm) "warmPreset" else "coolPreset")?.let { runCatching { json.decodeFromString<ClimateSettings>(it) }.getOrNull() }

    fun saveQuickPreset(warm: Boolean, p: ClimateSettings) =
        write(if (warm) "warmPreset" else "coolPreset", json.encodeToString(p))

    var localPresets: List<ClimateSettings>
        get() = read("localPresets")?.let { runCatching { json.decodeFromString<List<ClimateSettings>>(it) }.getOrNull() } ?: emptyList()
        set(v) = write("localPresets", json.encodeToString(v))

    /** The presets Bluelink had last time they were loaded, so the widget can offer them without a request. */
    var serverPresetsCache: List<ClimateSettings>
        get() = read("serverPresetsCache")?.let { runCatching { json.decodeFromString<List<ClimateSettings>>(it) }.getOrNull() } ?: emptyList()
        set(v) = write("serverPresetsCache", json.encodeToString(v))

    var lastClimate: ClimateSettings?
        get() = read("lastClimate")?.let { runCatching { json.decodeFromString<ClimateSettings>(it) }.getOrNull() }
        set(v) = write("lastClimate", v?.let { json.encodeToString(it) })

    /** The car's last known location (kept encrypted like everything else here). */
    var lastLocation: CarLocation?
        get() = read("lastLocation")?.let { runCatching { json.decodeFromString<CarLocation>(it) }.getOrNull() }
        set(v) = write("lastLocation", v?.let { json.encodeToString(it) })

    /** A paid charge started from this phone, while it may still be running. */
    var activeSession: io.github.alamo3.openblue.api.ActiveSession?
        get() = read("activeSession")?.let { runCatching { json.decodeFromString<io.github.alamo3.openblue.api.ActiveSession>(it) }.getOrNull() }
        set(v) = write("activeSession", v?.let { json.encodeToString(it) })

    /** The card the user last charged with. */
    var payCardId: String?
        get() = read("payCardId")
        set(v) = write("payCardId", v)

    var cachedStatus: String?
        get() = read("cachedStatus")
        set(v) {
            write("cachedStatus", v)
            // Every status from the car passes through here, whoever asked for it.
            if (v != null) runCatching { logCharge(v) }
            if (v != null) runCatching { keepReading(v) }
        }

    /** Past reports from the car, oldest first, for the graphs. */
    var history: List<io.github.alamo3.openblue.work.Reading>
        get() = read("history")?.let { runCatching { json.decodeFromString<List<io.github.alamo3.openblue.work.Reading>>(it) }.getOrNull() } ?: emptyList()
        set(v) = write("history", json.encodeToString(v))

    private fun keepReading(raw: String) {
        val o = Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject ?: return
        val st = io.github.alamo3.openblue.ui.CarStatus.from(o, emptyList())
        val r = io.github.alamo3.openblue.work.History.reading(st) ?: return
        val before = history
        val after = io.github.alamo3.openblue.work.History.add(before, r)
        if (after !== before) history = after
    }

    var chargeLog: io.github.alamo3.openblue.work.ChargeLogState
        get() = read("chargeLog")?.let { runCatching { json.decodeFromString<io.github.alamo3.openblue.work.ChargeLogState>(it) }.getOrNull() }
            ?: io.github.alamo3.openblue.work.ChargeLogState()
        set(v) = write("chargeLog", json.encodeToString(v))

    var chargePrices: io.github.alamo3.openblue.work.ChargePrices
        get() = read("chargePrices")?.let { runCatching { json.decodeFromString<io.github.alamo3.openblue.work.ChargePrices>(it) }.getOrNull() }
            ?: io.github.alamo3.openblue.work.ChargePrices()
        set(v) = write("chargePrices", json.encodeToString(v))

    private fun logCharge(raw: String) {
        val o = Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject ?: return
        val st = io.github.alamo3.openblue.ui.CarStatus.from(o, emptyList())
        val before = chargeLog
        val after = io.github.alamo3.openblue.work.ChargeLog.add(
            before,
            io.github.alamo3.openblue.work.ChargeReading(
                at = st.updatedAt?.time ?: return, battery = st.battery ?: return,
                plugged = st.pluggedIn, charging = st.charging,
                dc = st.charging && o.int("evStatus.batteryPlugin") == 1,
                // Without a saved home, count charges as home ones; each can be changed by hand.
                home = if (carAtWork == true) false else carAtHome ?: true,
                // Public once both Home and Work are saved and the car is at neither.
                public = carAtHome == false && carAtWork == false,
                kw = st.chargeKw?.takeIf { st.charging },
                // Only away from home, and only to grade chargers in the trip planner.
                lat = lastLocation?.lat?.takeIf { carAtHome != true && it != 0.0 },
                lon = lastLocation?.lon?.takeIf { carAtHome != true && lastLocation?.lat != 0.0 },
            ),
            chargePrices,
        )
        if (after != before) chargeLog = after
        // Ask once for what a public charge cost, when it has stopped.
        val unpaid = after.sessions.lastOrNull { it.place == io.github.alamo3.openblue.work.ChargePlace.PUBLIC && it.paid == null } ?: return
        val context = app ?: return
        if (st.charging || read("askedCost") == unpaid.after.toString() || System.currentTimeMillis() - unpaid.end > 7 * 86_400_000L) return
        write("askedCost", unpaid.after.toString())
        io.github.alamo3.openblue.work.ChargeCostNotice.post(context, unpaid)
    }

    /** Climate starts timed for leaving. */
    var departures: List<io.github.alamo3.openblue.work.Departure>
        get() = read("departures")?.let { runCatching { json.decodeFromString<List<io.github.alamo3.openblue.work.Departure>>(it) }.getOrNull() } ?: emptyList()
        set(v) = write("departures", json.encodeToString(v))

    /** The paired watch may unlock the car (it asks to confirm, but can't check a fingerprint). */
    var watchUnlock: Boolean
        get() = prefs.getBoolean("watchUnlock", false)
        set(v) = prefs.edit().putBoolean("watchUnlock", v).apply()

    /** Hyundai USA's enrollment record per car, so background work doesn't fetch it every time. */
    var usDetails: String?
        get() = read("usDetails")
        set(v) = write("usDetails", v)

    /** The last weather the app fetched (for the home-screen widget and the seat check). */
    /** The user's own free key for the US government's charger list. */
    /** Trip planner choices: charge to keep on arrival, charge target, slowest charger and skipped networks. */
    var tripReserve: Int
        get() = prefs.getInt("tripReserve", 20)
        set(v) = prefs.edit().putInt("tripReserve", v).apply()
    var tripTo80: Boolean
        get() = prefs.getBoolean("tripTo80", false)
        set(v) = prefs.edit().putBoolean("tripTo80", v).apply()
    var tripMinKw: Int
        get() = prefs.getInt("tripMinKw", 0)
        set(v) = prefs.edit().putInt("tripMinKw", v).apply()
    var tripBackup: Set<String>
        get() = read("tripBackup")?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        set(v) = write("tripBackup", v.joinToString(",").ifEmpty { null })
    var tripFoodFirst: Boolean
        get() = prefs.getBoolean("tripFoodFirst", false)
        set(v) = prefs.edit().putBoolean("tripFoodFirst", v).apply()
    var tripFoodExtra: Int
        get() = prefs.getInt("tripFoodExtra", 20)
        set(v) = prefs.edit().putInt("tripFoodExtra", v).apply()
    /** Restaurants the driver would like to charge near, as typed. */
    var tripFavorites: List<String>
        get() = read("tripFavorites")?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        set(v) = write("tripFavorites", v.joinToString("\n").ifEmpty { null })
    var tripBackupSaves: Int
        get() = prefs.getInt("tripBackupSaves", 20)
        set(v) = prefs.edit().putInt("tripBackupSaves", v).apply()
    var tripReliableFirst: Boolean
        get() = prefs.getBoolean("tripReliableFirst", true)
        set(v) = prefs.edit().putBoolean("tripReliableFirst", v).apply()
    var tripSpeedOver: Int
        get() = prefs.getInt("tripSpeedOver", 0)
        set(v) = prefs.edit().putInt("tripSpeedOver", v).apply()
    var tripLoad: String
        get() = prefs.getString("tripLoad", null) ?: "NORMAL"
        set(v) = prefs.edit().putString("tripLoad", v).apply()
    var tripSkip: Set<String>
        get() = read("tripSkip")?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        set(v) = write("tripSkip", v.joinToString(",").ifEmpty { null })
    /** Recent destinations, one per line: name, latitude, longitude, separated by tabs. */

    /** The driver's own Google Maps Platform key, for the trip planner. Left out of backups: it's tied to billing. */
    /** Off: the free map and services are used even though a Google key is saved. */
    var useGoogle: Boolean
        get() = prefs.getBoolean("useGoogle", true)
        set(v) = prefs.edit().putBoolean("useGoogle", v).apply()
    /** The key to use right now, if Google is to be used at all. */
    val activeGoogleKey: String? get() = if (useGoogle) googleKey else null
    var googleKey: String?
        get() = read("googleKey")
        set(v) = write("googleKey", v?.trim()?.takeIf { it.isNotEmpty() })

    var stationKey: String?
        get() = read("stationKey")
        set(v) = write("stationKey", v?.trim()?.takeIf { it.isNotEmpty() })

    var lastWeather: io.github.alamo3.openblue.api.Weather?
        get() = read("lastWeather")?.let { runCatching { json.decodeFromString<io.github.alamo3.openblue.api.Weather>(it) }.getOrNull() }
        set(v) = write("lastWeather", v?.let { json.encodeToString(it) })

    /** A command sent from the home-screen widget and not answered yet: "ACTION|millis". */
    var widgetPending: String?
        get() = read("widgetPending")
        set(v) = write("widgetPending", v)

    var tempUnit: io.github.alamo3.openblue.ui.TempUnit
        get() = io.github.alamo3.openblue.ui.TempUnit.entries.firstOrNull { it.name == read("tempUnit") } ?: io.github.alamo3.openblue.ui.TempUnit.PHONE
        set(v) = write("tempUnit", v.name)
    var distanceUnit: io.github.alamo3.openblue.ui.DistanceUnit
        get() = io.github.alamo3.openblue.ui.DistanceUnit.entries.firstOrNull { it.name == read("distanceUnit") } ?: io.github.alamo3.openblue.ui.DistanceUnit.PHONE
        set(v) = write("distanceUnit", v.name)

    /** Where "Home" is, saved from the Location screen. Stays on the phone. */
    var homeLocation: CarLocation?
        get() = read("homeLocation")?.let { runCatching { json.decodeFromString<CarLocation>(it) }.getOrNull() }
        set(v) = write("homeLocation", v?.let { json.encodeToString(it) })

    /** Where "Work" is, saved the same way. */
    var workLocation: CarLocation?
        get() = read("workLocation")?.let { runCatching { json.decodeFromString<CarLocation>(it) }.getOrNull() }
        set(v) = write("workLocation", v?.let { json.encodeToString(it) })

    val carAtWork: Boolean?
        get() {
            val work = workLocation ?: return null
            return lastLocation?.let { it.metresTo(work) < 150 }
        }

    /** The car's last known location is at the saved home; null when either is unknown. */
    val carAtHome: Boolean?
        get() {
            val home = homeLocation ?: return null
            return lastLocation?.let { it.metresTo(home) < 150 }
        }

    /**
     * Takes a position that came along with a status, unless it's the same one as last time: a
     * repeat may be older than what "Locate" found since. True when it was taken.
     */
    fun takeStatusLocation(c: CarLocation): Boolean {
        val key = "${c.lat},${c.lon}"
        if (lastLocation != null && read("statusLocation") == key) return false
        write("statusLocation", key)
        lastLocation = c
        return true
    }

    /** How the last widget command went, shown until the next one or a refresh: "ok|millis|text". */
    var widgetNote: String?
        get() = read("widgetNote")
        set(v) = write("widgetNote", v)

    /** The widget's Climate button asks which settings to use instead of starting the last ones. */
    var widgetAskClimate: Boolean
        get() = prefs.getBoolean("widgetAskClimate", false)
        set(v) = prefs.edit().putBoolean("widgetAskClimate", v).apply()

    /** Rain, snow and sleet moving on the large widget. */
    var weatherAnimations: Boolean
        get() = prefs.getBoolean("weatherAnimations", false)
        set(v) = prefs.edit().putBoolean("weatherAnimations", v).apply()
    /** An effect picked in Settings to see how it looks; null follows the real weather. */
    var weatherPreview: String?
        get() = read("weatherPreview")
        set(v) = write("weatherPreview", v)

    /** When the car last confirmed a climate start sent from the widget (0 after a stop). */
    var climateStartedAt: Long
        get() = prefs.getLong("climateStartedAt", 0L)
        set(v) = prefs.edit().putLong("climateStartedAt", v).apply()

    /** Notify when a command finishes after you've left the app. */
    var notifyCommands: Boolean
        get() = prefs.getBoolean("notifyCommands", true)
        set(v) = prefs.edit().putBoolean("notifyCommands", v).apply()

    /** Engine sound: which engine, how loud, and whether revs hold while cruising. */
    var engineSound: String?
        get() = read("engineSound")
        set(v) = write("engineSound", v)
    var soundVolume: Float
        get() = prefs.getFloat("soundVolume", 0.8f)
        set(v) = prefs.edit().putFloat("soundVolume", v).apply()
    /** How far ahead the engine sound predicts, to hide speaker delay (ms). */
    var soundLookaheadMs: Int
        get() = prefs.getInt("soundLookaheadMs", 0)
        set(v) = prefs.edit().putInt("soundLookaheadMs", v).apply()
    /** The phone mount learned for the engine sound (tilt and which way is forward). */
    var soundMount: String?
        get() = read("soundMount")
        set(v) = write("soundMount", v)
    /** Start the engine sound when the car's Bluetooth connects, stop when it disconnects. */
    /** Where the phone sits: 1 on the charging pad top to the front, -1 top to the back, 0 elsewhere. */
    var soundPlacement: Int
        get() = prefs.getInt("soundPlacement", 0)
        set(v) = prefs.edit().putInt("soundPlacement", v).apply()
    var autoSound: Boolean
        get() = prefs.getBoolean("autoSound", false)
        set(v) = prefs.edit().putBoolean("autoSound", v).apply()
    var soundCarAddress: String?
        get() = read("soundCarAddress")
        set(v) = write("soundCarAddress", v)
    var soundCarName: String?
        get() = read("soundCarName")
        set(v) = write("soundCarName", v)
    var gearshifts: Boolean
        get() = prefs.getBoolean("gearshifts", false)
        set(v) = prefs.edit().putBoolean("gearshifts", v).apply()
    var holdRevs: Boolean
        get() = prefs.getBoolean("holdRevs", false)
        set(v) = prefs.edit().putBoolean("holdRevs", v).apply()

    var askedNotifications: Boolean
        get() = prefs.getBoolean("askedNotifications", false)
        set(v) = prefs.edit().putBoolean("askedNotifications", v).apply()

    /** Check the car's last reported status in the background and alert on changes. */
    var watchEnabled: Boolean
        get() = prefs.getBoolean("watchEnabled", brand.isUsa)
        set(v) = prefs.edit().putBoolean("watchEnabled", v).apply()

    /** Minutes between background checks (Android's minimum is 15). */
    var watchMinutes: Int
        get() = prefs.getInt("watchMinutes", if (brand.isUsa) 180 else 30)
        set(v) = prefs.edit().putInt("watchMinutes", v).apply()

    fun alertOn(alert: String): Boolean = prefs.getBoolean("alert.$alert", true)
    fun setAlertOn(alert: String, on: Boolean) = prefs.edit().putBoolean("alert.$alert", on).apply()

    /** Background-check memory, so each alert fires once per occurrence. */
    var watchMemory: io.github.alamo3.openblue.work.WatchMemory
        get() = read("watchMemory")?.let { runCatching { json.decodeFromString<io.github.alamo3.openblue.work.WatchMemory>(it) }.getOrNull() }
            ?: io.github.alamo3.openblue.work.WatchMemory()
        set(v) = write("watchMemory", json.encodeToString(v))

    // ---------------------------------------------------------------- appearance and layout

    var themeMode: io.github.alamo3.openblue.ui.ThemeMode
        get() = io.github.alamo3.openblue.ui.ThemeMode.entries.firstOrNull { it.name == read("themeMode") } ?: io.github.alamo3.openblue.ui.ThemeMode.PHONE
        set(v) = write("themeMode", v.name)

    var accentFromPaint: Boolean
        get() = prefs.getBoolean("accentFromPaint", true)
        set(v) = prefs.edit().putBoolean("accentFromPaint", v).apply()

    /** A saved, ordered choice of things to show, by name; [all] until the user changes it. */
    private fun <T : Enum<T>> choice(key: String, all: List<T>): List<T> =
        read(key)?.split(',')?.mapNotNull { n -> all.firstOrNull { it.name == n } } ?: all

    var homeTiles: List<io.github.alamo3.openblue.ui.HomeTile>
        get() {
            read("homeTiles")?.takeIf { "LEAVE_BY" in it }?.let { write("homeTiles", it.replace("LEAVE_BY", "CHARGED")) }
            return choice("homeTiles", io.github.alamo3.openblue.ui.HomeTile.entries)
        }
        set(v) = write("homeTiles", v.joinToString(",") { it.name })

    var homeButtons: List<io.github.alamo3.openblue.ui.HomeButton>
        get() {
            // Find my car came later: add it once to a saved choice, after which it can be removed.
            val saved = read("homeButtons")
            if (saved != null && read("findButtonAdded") == null) write("homeButtons", "$saved,FIND")
            if (read("findButtonAdded") == null) write("findButtonAdded", "1")
            return choice("homeButtons", io.github.alamo3.openblue.ui.HomeButton.entries)
        }
        set(v) = write("homeButtons", v.joinToString(",") { it.name })

    var widgetButtons: List<io.github.alamo3.openblue.ui.WidgetButton>
        get() = choice("widgetButtons", io.github.alamo3.openblue.ui.WidgetButton.entries)
        set(v) = write("widgetButtons", v.joinToString(",") { it.name })

    /** For "saved over gas" in the monthly report: price per gallon and the gas car's mpg. */
    var gasPrice: Double?
        get() = read("gasPrice")?.toDoubleOrNull()
        set(v) = write("gasPrice", v?.toString())
    /** The government's weekly average, used while no price has been typed in. */
    var autoGasPrice: Double?
        get() = read("autoGasPrice")?.toDoubleOrNull()
        set(v) = write("autoGasPrice", v?.toString())
    var autoGasWeek: String?
        get() = read("autoGasWeek")
        set(v) = write("autoGasWeek", v)
    var autoGasAt: Long
        get() = read("autoGasAt")?.toLongOrNull() ?: 0L
        set(v) = write("autoGasAt", v.toString())
    var gasMpg: Double?
        get() = read("gasMpg")?.toDoubleOrNull()
        set(v) = write("gasMpg", v?.toString())

    /** The car's Bluetooth, for saving where you parked. */
    var parkCarAddress: String?
        get() = read("parkCarAddress")
        set(v) = write("parkCarAddress", v)
    var parkCarName: String?
        get() = read("parkCarName")
        set(v) = write("parkCarName", v)
    /** When the phone last saved the parking spot (it is then the car's location too). */
    var parkedAt: Long
        get() = prefs.getLong("parkedAt", 0L)
        set(v) = prefs.edit().putLong("parkedAt", v).apply()

    var chargingNotice: Boolean
        get() = prefs.getBoolean("chargingNotice", true)
        set(v) = prefs.edit().putBoolean("chargingNotice", v).apply()

    /**
     * Signs out: the login and everything that lets this phone reach the car go. History, the
     * charging log and settings stay for the next sign-in by the same account.
     */
    fun signOut() {
        val account = username?.let { accountId(brand, it) }
        val car = vehicle?.id
        prefs.edit().apply {
            (SESSION_KEYS + CAR_ACCESS_KEYS).forEach { remove(it) }
            account?.let { putString("dataAccount", it) }
            car?.let { putString("dataCar", it) }
        }.apply()
    }

    /** Call once a sign-in succeeds: data left behind by a different account is erased. */
    fun claimData(brand: Brand, user: String) {
        val owner = read("dataAccount") ?: return
        val same = owner == accountId(brand, user)
        prefs.edit().apply {
            if (!same) prefs.all.keys.filterNot { it in SESSION_KEYS || it in SHARED_KEYS }.forEach { remove(it) }
            remove("dataAccount")
        }.apply()
    }

    /** The car the kept data belongs to, between signing out and choosing a car again. */
    val keptCarId: String? get() = read("dataCar")

    // ---------------------------------------------------------------- backup

    /** Names the signed-in account without saying who it is; null when signed out. */
    val accountKey: String? get() = username?.let { accountId(brand, it) }

    /** Everything a backup carries: no login, nothing that reaches the car, nothing tied to this install. */
    fun backupValues(): Map<String, Any> = prefs.all.entries
        .mapNotNull { (k, v) -> if (v == null || !inBackup(k)) null else k to (v as Any) }
        .toMap()

    /**
     * Brings a backup's values in. The charging log and history are added to what's here; other
     * settings take the backup's value.
     */
    fun restoreValues(values: Map<String, Any>) {
        val readingsNow = history
        val chargesNow = chargeLog
        val presetsNow = localPresets
        val edit = prefs.edit()
        for ((k, v) in values) {
            if (!inBackup(k)) continue
            @Suppress("UNCHECKED_CAST")
            when (v) {
                is String -> edit.putString(k, v)
                is Boolean -> edit.putBoolean(k, v)
                is Int -> edit.putInt(k, v)
                is Long -> edit.putLong(k, v)
                is Float -> edit.putFloat(k, v)
                is Set<*> -> edit.putStringSet(k, v as Set<String>)
            }
        }
        edit.commit()
        history = io.github.alamo3.openblue.work.History.merge(readingsNow, history)
        chargeLog = io.github.alamo3.openblue.work.ChargeLog.merge(chargesNow, chargeLog)
        localPresets = (presetsNow + localPresets).distinct()
    }

    private fun inBackup(k: String) =
        k !in SESSION_KEYS && k !in CAR_ACCESS_KEYS && k !in NOT_BACKED_UP && !k.startsWith("__androidx")

    private fun accountId(brand: Brand, user: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest("${brand.name}|${user.trim().lowercase(java.util.Locale.ROOT)}".toByteArray())
            .joinToString("") { "%02x".format(it) }

}
