package io.github.alamo3.openblue.watch

import android.widget.FrameLayout
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.tiles.renderer.TileRenderer
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import io.github.alamo3.openblue.shared.CarSnapshot
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class TileShot {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.WEAR_OS_SMALL_ROUND, theme = "android:Theme.DeviceDefault", maxPercentDifference = 100.0)
    private val car = CarSnapshot(signedIn = true, battery = 80, range = "221 mi", locked = true, place = "Parked · Home")
    private fun shot(c: CarSnapshot?) {
        try {
            val parent = FrameLayout(paparazzi.context).apply { setBackgroundColor(0xFF000000.toInt()) }
            val r = TileRenderer(paparazzi.context, Executor { it.run() }) {}
            r.inflateAsync(LayoutElementBuilders.Layout.fromLayoutElement(TileLayout.build("x", c, true, 0)), TileLayout.resources(), parent).get(10, TimeUnit.SECONDS)
            paparazzi.snapshot(parent)
        } catch (e: Throwable) {
            var t: Throwable? = e; val m = StringBuilder("ROOT ")
            while (t != null) { m.append(t).append(" @ ").append(t.stackTrace.take(4).joinToString(" < ")).append(" || "); t = t.cause }
            throw AssertionError(m.toString())
        }
    }
    @Test fun tileParked() = shot(car)
    @Test fun tileCharging() = shot(car.copy(charging = true, battery = 55, climateOn = true))
    @Test fun tileEmpty() = shot(null)
}
