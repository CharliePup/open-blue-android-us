package io.github.alamo3.openblue.api

import kotlin.math.roundToInt

/** A fast charge from the charging log, where it happened and how fast it got. */
data class PastCharge(val lat: Double, val lon: Double, val at: Long, val from: Int, val to: Int, val kw: Double?)

/**
 * How much a charger can be trusted, A to F, in the spirit of Rivian's site scores: from what the
 * driver's own charges there showed, the plugs Google reports out of service, how many plugs
 * there are, and how fresh the live status is. Each reason says where it came from.
 */
data class ChargerGrade(val score: Int, val reasons: List<Reason>) {
    data class Reason(val text: String, val good: Boolean)

    val letter: Char
        get() = when {
            score >= 90 -> 'A'
            score >= 80 -> 'B'
            score >= 70 -> 'C'
            score >= 60 -> 'D'
            else -> 'F'
        }

    /** A or B: the planner leans toward these when reliable sites come first. */
    val trusted: Boolean get() = score >= 80

    companion object {
        /** A charge within this many miles of a charger was at that charger. */
        private const val SAME_SITE_MILES = 0.12

        /** Live status older than this isn't counted as live. */
        private const val FRESH_MS = 30 * 60_000L

        fun of(s: Station, history: List<PastCharge>, now: Long = System.currentTimeMillis()): ChargerGrade {
            var score = 82
            val reasons = mutableListOf<Reason>()

            val here = history.filter { TripMath.milesBetween(it.lat to it.lon, s.lat to s.lon) < SAME_SITE_MILES }
            if (here.isNotEmpty()) {
                val best = here.mapNotNull { it.kw }.maxOrNull()
                val rated = s.maxKw ?: 150.0
                // Charging from low, the car should pull most of what the charger is rated for, up to what it can take.
                val slow = best != null && here.any { it.from <= 50 } && best < minOf(rated, ChargeCurve.carKw(30.0)) * 0.45
                val times = if (here.size == 1) "once" else if (here.size == 2) "twice" else "${here.size} times"
                if (slow) {
                    score -= 12
                    reasons += Reason("You charged here $times and got only up to ${best!!.roundToInt()} kW (your charging log)", false)
                } else {
                    score += 6 + 3 * (here.size - 1).coerceAtMost(3)
                    reasons += Reason("You charged here $times" + (best?.let { " and got up to ${it.roundToInt()} kW" } ?: "") + " (your charging log)", true)
                }
            }

            val total = s.total
            val down = s.outOfService
            val fresh = s.statusAt?.let { now - it < FRESH_MS } == true
            val age = s.statusAt?.let { ago(now - it) }
            when {
                total != null && total > 0 && down > 0 -> {
                    score -= (45.0 * down / total).roundToInt().coerceAtLeast(8) + if (total - down <= 1) 15 else 0
                    reasons += Reason("$down of $total plugs out of service" + (age?.let { ", updated $it" } ?: "") + " (Google)", false)
                }
                total != null && total > 0 && s.available != null -> {
                    score += if (fresh) 6 else 3
                    reasons += Reason("No plugs out of service" + (age?.let { ", updated $it" } ?: "") + " (Google)", true)
                }
                else -> reasons += Reason("No live plug status for this charger", false).also { score -= 4 }
            }
            if (fresh && s.available == 0 && total != null && total > 0) {
                score -= 10
                reasons += Reason("Every plug was busy when planned", false)
            }
            when {
                total == null -> {}
                total <= 2 -> {
                    score -= 10
                    reasons += Reason("Only $total ${if (total == 1) "plug" else "plugs"}: one fault and there's nowhere to charge", false)
                }
                total >= 8 -> {
                    score += 4
                    reasons += Reason("$total plugs, so one fault rarely matters", true)
                }
            }
            return ChargerGrade(score.coerceIn(0, 100), reasons)
        }

        private fun ago(ms: Long): String {
            val min = (ms / 60_000).coerceAtLeast(0)
            return when {
                min < 1 -> "just now"
                min < 60 -> "$min min ago"
                min < 48 * 60 -> "${min / 60} h ago"
                else -> "${min / 1440} days ago"
            }
        }
    }
}
