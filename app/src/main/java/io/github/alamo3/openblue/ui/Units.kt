package io.github.alamo3.openblue.ui

import androidx.core.text.util.LocalePreferences
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.TempTables
import io.github.alamo3.openblue.data.SecureStore
import java.util.Locale
import kotlin.math.roundToInt

enum class TempUnit(val label: String) { PHONE("Same as phone"), F("Fahrenheit (°F)"), C("Celsius (°C)") }

enum class DistanceUnit(val label: String) { PHONE("Same as phone"), MI("Miles"), KM("Kilometers") }

/** The units everything is shown in, in the app and on the widget. */
data class Units(val fahrenheit: Boolean, val miles: Boolean) {
    val tempLabel: String get() = if (fahrenheit) "°F" else "°C"

    /** A measured temperature, such as the weather: "46°". */
    fun temp(celsius: Double): String = "${(if (fahrenheit) celsius * 9 / 5 + 32 else celsius).roundToInt()}°"

    /** A climate set-point as the car itself labels it (its own °F/°C steps, not an exact conversion). */
    fun setPoint(celsius: Double): String =
        if (fahrenheit) TempTables.fahrenheitFor(celsius) else ClimateSettings.fmt(celsius)

    /** [value] given in "mi" or "km" (as the car reports it), shown in the chosen unit. */
    fun distance(value: Double, unit: String): Pair<String, String> {
        val shown = when {
            miles && unit == "km" -> value / KM_PER_MILE
            !miles && unit == "mi" -> value * KM_PER_MILE
            else -> value
        }
        return "%,d".format(shown.roundToInt()) to if (miles) "mi" else "km"
    }

    fun distanceText(value: Double, unit: String): String = distance(value, unit).let { (n, u) -> "$n $u" }

    companion object {
        private const val KM_PER_MILE = 1.609344
        private val MILE_COUNTRIES = setOf("US", "GB", "LR", "MM")

        fun of(temp: TempUnit, distance: DistanceUnit): Units = Units(
            fahrenheit = when (temp) {
                TempUnit.F -> true
                TempUnit.C -> false
                TempUnit.PHONE -> phoneFahrenheit()
            },
            miles = when (distance) {
                DistanceUnit.MI -> true
                DistanceUnit.KM -> false
                DistanceUnit.PHONE -> Locale.getDefault().country.uppercase() in MILE_COUNTRIES
            },
        )

        fun of(store: SecureStore): Units = of(store.tempUnit, store.distanceUnit)

        /** Android 14's Regional preferences when set, otherwise what the phone's region uses. */
        private fun phoneFahrenheit(): Boolean =
            runCatching { LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT }
                .getOrDefault(Locale.getDefault().country.uppercase() == "US")
    }
}
