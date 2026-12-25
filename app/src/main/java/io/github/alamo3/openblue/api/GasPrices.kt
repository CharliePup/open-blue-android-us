package io.github.alamo3.openblue.api

import io.github.alamo3.openblue.data.SecureStore
import java.net.HttpURLConnection
import java.net.URL

/** A week's average price of regular gasoline, per gallon. [week] is as published, "12/21/26". */
data class GasAverage(val price: Double, val week: String)

/**
 * The U.S. Energy Information Administration's weekly price feed: official, free and needing no
 * key. Virginia has no figure of its own, so this takes the Lower Atlantic region that includes it.
 */
object GasPrices {
    const val REGION = "Southeast coast"
    private const val FEED = "https://www.eia.gov/petroleum/gasdiesel/includes/gas_diesel_rss.xml"
    private const val AGAIN_MS = 24 * 3600_000L

    /** Gasoline comes before diesel in the feed, so the first matching line is the gasoline one. */
    fun parse(xml: String): GasAverage? {
        val week = Regex("""Data For (\d{1,2}/\d{1,2}/\d{2})""").find(xml)?.groupValues?.get(1) ?: return null
        val price = Regex("""(\d+\.\d+)\s*\.+\s*Lower Atlantic""").find(xml)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        return GasAverage(price, week).takeIf { price in 0.5..15.0 }
    }

    /** Fetches at most once a day and keeps the last good figure. Blocks, so call off the main thread. */
    fun refresh(store: SecureStore, now: Long = System.currentTimeMillis()) {
        if (now - store.autoGasAt < AGAIN_MS) return
        runCatching {
            val c = URL(FEED).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            val average = try {
                parse(c.inputStream.bufferedReader(Charsets.ISO_8859_1).readText())
            } finally {
                c.disconnect()
            }
            if (average != null) {
                store.autoGasPrice = average.price
                store.autoGasWeek = average.week
                store.autoGasAt = now
            }
        }
    }
}
