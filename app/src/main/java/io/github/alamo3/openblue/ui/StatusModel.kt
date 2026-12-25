package io.github.alamo3.openblue.ui

import io.github.alamo3.openblue.api.TempTables
import io.github.alamo3.openblue.api.arr
import io.github.alamo3.openblue.api.bool
import io.github.alamo3.openblue.api.dbl
import io.github.alamo3.openblue.api.int
import io.github.alamo3.openblue.api.str
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The parts of a Bluelink status response the UI shows, with nulls where the car didn't report. */
data class CarStatus(
    val battery: Int?,
    val range: Int?,
    val rangeUnit: String,
    val charging: Boolean,
    val pluggedIn: Boolean,
    val chargeMinutesLeft: Int?,
    val chargeLimitAc: Int?,
    val chargeLimitDc: Int?,
    /** Null when the car doesn't report it (older cars). */
    val chargePortOpen: Boolean?,
    /** Battery preconditioning on, or null when the car doesn't report it. */
    val preconditioning: Boolean?,
    val locked: Boolean?,
    val openDoors: List<String>,
    val openWindows: List<String>,
    val trunkOpen: Boolean,
    val frunkOpen: Boolean,
    val climateOn: Boolean,
    val setTempC: Double?,
    val defrost: Boolean,
    val wheelHeat: Boolean,
    val rearHeat: Boolean,
    /** drv, ast, rl, rr raw state codes */
    val seats: List<Int?>,
    val battery12v: Int?,
    val tireWarning: Boolean,
    val updatedAt: Date?,
    /** Switched on by the driver, as far as the last report says (not for remote climate). */
    val driving: Boolean = false,
    /** What the car is charging at; null when it isn't charging or doesn't say. */
    val chargeKw: Double? = null,
    /** Front left, front right, rear left, rear right, in psi. */
    val tirePsi: List<Int?> = listOf(null, null, null, null),
    /** Which of those the car itself flags as low. */
    val tireLow: List<Boolean> = listOf(false, false, false, false),
    val odometer: Double? = null,
    val washerLow: Boolean = false,
    val brakeFluidLow: Boolean = false,
    val keyBatteryLow: Boolean = false,
    /** A fault the car reports in each set of lights; null when it doesn't report on them. */
    val headlightFault: Boolean? = null,
    val tailLightFault: Boolean? = null,
    val turnSignalFault: Boolean? = null,
) {
    companion object {
        private val DOORS = listOf("front left" to "frontLeft", "front right" to "frontRight", "rear left" to "backLeft", "rear right" to "backRight")

        private val WHEELS = listOf("FrontLeft" to "FL", "FrontRight" to "FR", "RearLeft" to "RL", "RearRight" to "RR")

        fun from(s: JsonObject, table: List<TempTables.Entry>): CarStatus {
            val ev = "evStatus"
            fun fault(path: String) = s.bool(path) ?: s.int(path)?.let { it != 0 }
            val range = s.dbl("$ev.drvDistance.0.rangeByFuel.totalAvailableRange.value")
                ?: s.dbl("$ev.drvDistance.0.rangeByFuel.evModeRange.value")
                ?: s.dbl("dte.value")
            val unit = s.int("$ev.drvDistance.0.rangeByFuel.totalAvailableRange.unit") ?: s.int("dte.unit")
            val limits = s.arr("$ev.reservChargeInfos.targetSOClist")
            // plugType 0 = DC fast charging, 1 = AC (Level 2), as in hyundai_kia_connect_api.
            fun limit(plug: Int) = limits.firstOrNull { it.int("plugType") == plug }?.int("targetSOClevel")
            val charging = s.bool("$ev.batteryCharge") == true
            val plug = s.int("$ev.batteryPlugin") ?: 0
            val kw = if (!charging) null else listOf("realTimePower", "batteryStndChrgPower", "batteryFstChrgPower")
                .firstNotNullOfOrNull { s.dbl("$ev.$it")?.takeIf { v -> v > 0 } }
            // While charging, US cars leave "atc" at 0 and fill in the estimate for the charger
            // in use: etc1 fast (DC), etc2 a household outlet, etc3 a Level 2 charger.
            val estimate = when { plug == 1 -> "etc1"; kw != null && kw < 2.5 -> "etc2"; else -> "etc3" }
            val minutes = s.int("$ev.remainTime2.atc.value")?.takeIf { it > 0 }
                ?: s.int("$ev.remainTime2.$estimate.value")?.takeIf { charging && it > 0 }
            return CarStatus(
                battery = s.int("$ev.batteryStatus"),
                range = range?.toInt(),
                rangeUnit = if (unit == 3) "mi" else "km",
                charging = charging,
                pluggedIn = plug != 0,
                chargeMinutesLeft = minutes,
                chargeLimitAc = limit(1),
                chargeLimitDc = limit(0),
                chargePortOpen = (s.int("$ev.chargePortDoorOpenStatus") ?: s.int("$ev.chargePortDoorOpen"))?.let { it == 1 },
                preconditioning = s.bool("$ev.batteryPreconditiong") ?: s.bool("$ev.batteryPrecondition"),
                locked = s.bool("doorLock"),
                openDoors = DOORS.filter { (s.int("doorOpen.${it.second}") ?: 0) != 0 }.map { it.first },
                openWindows = DOORS.filter { (s.int("windowOpen.${it.second}") ?: 0) != 0 }.map { it.first },
                trunkOpen = s.bool("trunkOpen") == true,
                frunkOpen = s.bool("hoodOpen") == true,
                climateOn = s.bool("airCtrlOn") == true,
                setTempC = TempTables.celsiusForHex(table, s.str("airTemp.value")),
                defrost = s.bool("defrost") == true,
                wheelHeat = (s.int("steerWheelHeat") ?: 0) != 0,
                rearHeat = (s.int("sideBackWindowHeat") ?: 0) != 0 || (s.int("sideMirrorHeat") ?: 0) != 0,
                seats = listOf("drv", "ast", "rl", "rr").map { s.int("seatHeaterVentInfo.${it}SeatHeatState") },
                battery12v = s.int("battery.batSoc"),
                tireWarning = (s.int("tirePressureLamp.tirePressureLampAll") ?: 0) != 0,
                updatedAt = s.str("lastStatusDate")?.let { parseDate(it) },
                driving = s.bool("engine") == true && s.bool("airCtrlOn") != true,
                chargeKw = kw,
                tirePsi = WHEELS.map { s.int("tirePressure.tirePressure${it.first}")?.takeIf { v -> v in 1..99 } },
                tireLow = WHEELS.map { (s.int("tirePressureLamp.tirePressureLamp${it.second}") ?: 0) != 0 },
                odometer = (s.dbl("odometer") ?: s.dbl("odometer.value"))?.takeIf { it > 0 },
                washerLow = s.bool("washerFluidStatus") == true,
                brakeFluidLow = s.bool("breakOilStatus") == true,
                keyBatteryLow = s.bool("smartKeyBatteryWarning") == true,
                headlightFault = fault("lampWireStatus.headLamp.headLampStatus"),
                tailLightFault = fault("tailLampStatus"),
                turnSignalFault = fault("lampWireStatus.turnSignalLamp.turnSignalLampStatus"),
            )
        }

        /**
         * "yyyyMMddHHmmss" in UTC. (Read as local time, a status from 7:42 PM in Toronto showed
         * as 11:42 PM, later than the phone's clock.)
         */
        fun parseDate(raw: String): Date? = runCatching {
            SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(raw)
        }.getOrNull()
    }
}

/** "just now", "12 min ago", "3 h ago", or a date. */
fun relativeTime(date: Date?, now: Long = System.currentTimeMillis()): String {
    if (date == null) return "unknown"
    val mins = (now - date.time) / 60_000
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "$mins min ago"
        mins < 24 * 60 -> "${mins / 60} h ago"
        else -> SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(date)
    }
}

/** "7.5 kW", or "48 kW" once the tenths stop mattering. */
fun powerText(kw: Double): String = if (kw < 20) "%.1f kW".format(Locale.US, kw) else "${Math.round(kw)} kW"

/** "full by 6:40 PM": the charge limit or full, whichever the car's estimate is for. */
fun finishTime(st: CarStatus): Date? =
    if (!st.charging || st.chargeMinutesLeft == null) null
    else Date((st.updatedAt?.time ?: System.currentTimeMillis()) + st.chargeMinutesLeft * 60_000L)

fun formatMinutes(m: Int): String = if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
