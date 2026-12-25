package io.github.alamo3.openblue.watch

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ColorRamp
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import io.github.alamo3.openblue.shared.CarSnapshot

/**
 * The car's battery on the watch face; tapping it opens the app. The ring is drawn in the car's
 * paint colour (green while charging, red when low), and the text forms add the range.
 */
class BatteryComplication : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        data(type, CarSnapshot(signedIn = true, battery = 80, range = "241 mi"))

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? =
        data(request.complicationType, Car.load(this) ?: CarSnapshot())

    private fun data(type: ComplicationType, car: CarSnapshot): ComplicationData? {
        val battery = car.battery
        val percent = battery?.let { "$it%" } ?: "–"
        val text = PlainComplicationText.Builder(percent).build()
        val range = car.range?.takeIf { it.length <= 7 }?.let { PlainComplicationText.Builder(it).build() }
        val about = PlainComplicationText.Builder(
            listOfNotNull("Car battery ${battery?.let { "$it percent" } ?: "unknown"}", car.range?.let { "range $it" }, "charging".takeIf { car.charging })
                .joinToString(", "),
        ).build()
        val tap = PendingIntent.getActivity(this, 0, Intent(this, WatchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return when (type) {
            ComplicationType.RANGED_VALUE ->
                RangedValueComplicationData.Builder((battery ?: 0).toFloat(), 0f, 100f, about)
                    .setText(text)
                    .apply { if (range != null) setTitle(range) }
                    .setColorRamp(ColorRamp(intArrayOf(Car.ring(car), Car.ring(car)), false))
                    .setTapAction(tap).build()
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(text, about).apply { if (range != null) setTitle(range) }.setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> {
                val line = listOfNotNull(percent, car.range, if (car.charging) "charging" else null).joinToString(" · ")
                LongTextComplicationData.Builder(PlainComplicationText.Builder(line).build(), about)
                    .setTitle(PlainComplicationText.Builder(car.name).build()).setTapAction(tap).build()
            }
            else -> null
        }
    }
}
