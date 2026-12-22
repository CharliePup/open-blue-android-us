package io.github.alamo3.openblue.watch

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/** The car's battery on the watch face; tapping it opens the app. */
class BatteryComplication : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? = data(type, 80)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? =
        data(request.complicationType, Car.load(this)?.battery)

    private fun data(type: ComplicationType, battery: Int?): ComplicationData? {
        val text = PlainComplicationText.Builder(battery?.let { "$it%" } ?: "–").build()
        val about = PlainComplicationText.Builder("Car battery ${battery?.let { "$it percent" } ?: "unknown"}").build()
        val tap = PendingIntent.getActivity(this, 0, Intent(this, WatchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return when (type) {
            ComplicationType.RANGED_VALUE ->
                RangedValueComplicationData.Builder((battery ?: 0).toFloat(), 0f, 100f, about).setText(text).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text, about).setTapAction(tap).build()
            else -> null
        }
    }
}
