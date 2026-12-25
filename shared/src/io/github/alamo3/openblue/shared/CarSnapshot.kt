package io.github.alamo3.openblue.shared

import kotlinx.serialization.Serializable

/** What the phone sends the watch: the widget's contents and where the car is. No account details. */
@Serializable
data class CarSnapshot(
    val signedIn: Boolean = false,
    val name: String = "Your car",
    val battery: Int? = null,
    /** "221 mi", already in the units chosen on the phone. */
    val range: String? = null,
    val charging: Boolean = false,
    val line: String = "",
    val locked: Boolean? = null,
    val climateOn: Boolean = false,
    val outside: String? = null,
    /** "Locking…" while a command waits for the car. */
    val pending: String? = null,
    /** How the last command went. */
    val note: String? = null,
    val noteOk: Boolean = true,
    /** Something needing attention, such as an open door. */
    val alert: String? = null,
    val battery12v: Int? = null,
    val limit: Int? = null,
    val odometer: String? = null,
    /** "Parked · Home". */
    val place: String = "",
    /** When the car last reported (ms since epoch). */
    val updatedAt: Long? = null,
    val canCharge: Boolean = false,
    val canUnlock: Boolean = false,
    val lat: Double? = null,
    val lon: Double? = null,
    val locatedAt: Long? = null,
    val miles: Boolean = true,
    /** The car is a Kia EV6, which has its own icon. */
    val ev6: Boolean = false,
    /** "7.5 kW" while charging. */
    val power: String? = null,
    /** The location is a parking spot the phone saved. */
    val parked: Boolean = false,
    /** The car's paint colour as ARGB, for the watch's battery ring; null for cars without paint choices. */
    val paint: Long? = null,
)

/** Paths and commands shared by the phone and watch apps. */
object WatchLink {
    const val STATE = "/car/state"
    const val KEY_JSON = "json"
    const val DO = "/car/do"

    const val SYNC = "sync"
    const val REFRESH = "refresh"
    const val LOCK = "lock"
    const val UNLOCK = "unlock"
    const val CLIMATE_START = "climateStart"
    const val CLIMATE_STOP = "climateStop"
    const val CHARGE_START = "chargeStart"
    const val CHARGE_STOP = "chargeStop"
    const val LOCATE = "locate"
    const val LIGHTS = "lights"
}
