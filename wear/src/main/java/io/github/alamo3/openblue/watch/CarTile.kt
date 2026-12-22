package io.github.alamo3.openblue.watch

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.ColorFilter
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FONT_WEIGHT_MEDIUM
import androidx.wear.protolayout.LayoutElementBuilders.FONT_WEIGHT_NORMAL
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Image
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_CENTER
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Corner
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ModifiersBuilders.Semantics
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.TypeBuilders.StringProp
import androidx.wear.protolayout.material.CircularProgressIndicator
import androidx.wear.protolayout.material.ProgressIndicatorColors
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import io.github.alamo3.openblue.shared.CarSnapshot
import io.github.alamo3.openblue.shared.WatchLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The car one swipe from the watch face: battery, range and status, with Find car, Lock and Climate. */
class CarTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onTileRequest(request: RequestBuilders.TileRequest): ListenableFuture<Tile> = CallbackToFutureAdapter.getFuture { done ->
        scope.launch {
            // Ids look like "lock#1766370000000". The number is when that button was drawn, so a
            // press that the system reports again with a later request isn't sent twice.
            val id = request.currentState.lastClickableId
            val prefs = getSharedPreferences("tile", Context.MODE_PRIVATE)
            var reached = true
            if ('#' in id && prefs.getString("handled", null) != id) {
                prefs.edit().putString("handled", id).commit()
                reached = withTimeoutOrNull(4_000) { Car.send(this@CarTile, id.substringBefore('#')) } ?: false
            }
            done.set(
                Tile.Builder()
                    .setResourcesVersion(RESOURCES)
                    .setFreshnessIntervalMillis(30 * 60_000L)
                    .setTileTimeline(Timeline.fromLayoutElement(TileLayout.build(packageName, Car.load(this@CarTile), reached, System.currentTimeMillis())))
                    .build(),
            )
        }
        "car tile"
    }

    override fun onTileResourcesRequest(request: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { done ->
            done.set(TileLayout.resources())
            "car tile resources"
        }

    /** Swiped to: ask the phone for what it has now. Its answer redraws the tile if anything changed. */
    @Deprecated("Replaced in newer Tiles versions")
    override fun onTileEnterEvent(event: EventBuilders.TileEnterEvent) {
        scope.launch { Car.send(this@CarTile, WatchLink.SYNC) }
    }

    companion object {
        const val RESOURCES = "1"
    }
}

object TileLayout {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val MUTED = 0xFFA3ABB3.toInt()
    private const val PANEL = 0xFF262B31.toInt()
    private const val BLUE = 0xFF5B9BEA.toInt()
    private const val GREEN = 0xFF34C77B.toInt()
    private const val ORANGE = 0xFFFF8A4C.toInt()
    private const val RED = 0xFFFF5A52.toInt()

    private val ICONS = mapOf("place" to R.drawable.ic_w_place, "lock" to R.drawable.ic_w_lock, "air" to R.drawable.ic_w_air)

    fun resources(): ResourceBuilders.Resources = ResourceBuilders.Resources.Builder().setVersion(CarTile.RESOURCES).apply {
        ICONS.forEach { (id, res) ->
            addIdToImageMapping(
                id,
                ResourceBuilders.ImageResource.Builder()
                    .setAndroidResourceByResId(ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(res).build()).build(),
            )
        }
    }.build()

    fun build(pkg: String, car: CarSnapshot?, reached: Boolean, now: Long): LayoutElement {
        val box = Box.Builder().setWidth(expand()).setHeight(expand())
        if (car == null || !car.signedIn) {
            return box.setModifiers(Modifiers.Builder().setClickable(open(pkg, "car")).build())
                .addContent(text("Open the phone\napp to connect", 14f, WHITE, lines = 3)).build()
        }
        val ring = when { car.charging -> GREEN; (car.battery ?: 100) <= 15 -> RED; else -> BLUE }
        val status = when {
            !reached -> "Phone not connected" to ORANGE
            car.pending != null -> car.pending to BLUE
            car.note != null && !car.noteOk -> car.note to RED
            car.alert != null -> car.alert to RED
            car.charging -> listOfNotNull("Charging", car.power).joinToString(" ") to GREEN
            else -> when (car.locked) { true -> "Locked"; false -> "Unlocked"; null -> "" } to MUTED
        }
        return box
            .setModifiers(Modifiers.Builder().setClickable(open(pkg, "car")).build())
            .addContent(
                CircularProgressIndicator.Builder().setProgress((car.battery ?: 0) / 100f).setStartAngle(-150f).setEndAngle(150f)
                    .setStrokeWidth(6f).setCircularProgressIndicatorColors(ProgressIndicatorColors(argb(ring), argb(PANEL)))
                    .setContentDescription("Battery ${car.battery ?: "unknown"} percent").build(),
            )
            .addContent(
                Column.Builder().setWidth(dp(142f))
                    .addContent(text(car.place, 12f, MUTED))
                    .addContent(text(car.battery?.let { "$it%" } ?: "–", 34f, WHITE, FONT_WEIGHT_MEDIUM))
                    .addContent(text(car.range ?: "", 16f, WHITE))
                    .addContent(text(status.first, 12f, status.second))
                    .addContent(Spacer.Builder().setHeight(dp(5f)).build())
                    .addContent(
                        Row.Builder().setVerticalAlignment(VERTICAL_ALIGN_CENTER)
                            .addContent(button("lock", "Lock", if (car.locked == true) GREEN else WHITE, PANEL, send(WatchLink.LOCK, now)))
                            .addContent(gap())
                            .addContent(button("place", "Find car", 0xFF000000.toInt(), BLUE, open(pkg, "find"), 44f))
                            .addContent(gap())
                            .addContent(
                                button(
                                    "air", if (car.climateOn) "Stop climate" else "Start climate", if (car.climateOn) ORANGE else WHITE, PANEL,
                                    send(if (car.climateOn) WatchLink.CLIMATE_STOP else WatchLink.CLIMATE_START, now),
                                ),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()
    }

    private fun gap() = Spacer.Builder().setWidth(dp(5f)).build()

    private fun text(s: String, size: Float, color: Int, weight: Int = FONT_WEIGHT_NORMAL, lines: Int = 1) = Text.Builder().setText(s).setMaxLines(lines)
        .setOverflow(TEXT_OVERFLOW_ELLIPSIZE_END)
        .setFontStyle(FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).setWeight(weight).build()).build()

    private fun button(icon: String, about: String, tint: Int, background: Int, click: Clickable, size: Float = 34f): LayoutElement =
        Box.Builder().setWidth(dp(size)).setHeight(dp(size)).setModifiers(
            Modifiers.Builder().setClickable(click)
                .setSemantics(Semantics.Builder().setContentDescription(StringProp.Builder(about).build()).build())
                .setBackground(Background.Builder().setColor(argb(background)).setCorner(Corner.Builder().setRadius(dp(size / 2)).build()).build())
                .build(),
        ).addContent(
            Image.Builder().setResourceId(icon).setWidth(dp(20f)).setHeight(dp(20f))
                .setColorFilter(ColorFilter.Builder().setTint(argb(tint)).build()).build(),
        ).build()

    private fun send(what: String, now: Long) = Clickable.Builder().setId("$what#$now").setOnClick(ActionBuilders.LoadAction.Builder().build()).build()

    private fun open(pkg: String, screen: String) = Clickable.Builder().setId("open-$screen").setOnClick(
        ActionBuilders.LaunchAction.Builder().setAndroidActivity(
            ActionBuilders.AndroidActivity.Builder().setPackageName(pkg).setClassName(WatchActivity::class.java.name)
                .addKeyToExtraMapping(WatchActivity.EXTRA_SCREEN, ActionBuilders.stringExtra(screen)).build(),
        ).build(),
    ).build()
}
