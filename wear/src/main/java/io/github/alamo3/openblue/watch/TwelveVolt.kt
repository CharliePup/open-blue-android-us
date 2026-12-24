package io.github.alamo3.openblue.watch

/**
 * "85% (≈12.6 V)". The car reports only how charged the 12 V battery is, so the voltage is the
 * usual resting voltage of an AGM battery at that level, not a measurement.
 */
fun twelveVolt(percent: Int): String {
    val points = listOf(0 to 11.8, 25 to 12.0, 50 to 12.2, 75 to 12.45, 100 to 12.8)
    val p = percent.coerceIn(0, 100)
    val (to, high) = points.first { it.first >= p && it.first > 0 }
    val (from, low) = points[points.indexOfFirst { it.first == to } - 1]
    val volts = low + (high - low) * (p - from) / (to - from)
    return "%d%% (≈%.1f V)".format(java.util.Locale.US, percent, volts)
}
