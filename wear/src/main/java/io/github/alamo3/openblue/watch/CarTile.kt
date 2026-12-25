package io.github.alamo3.openblue.watch

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.degrees
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders.ARC_ANCHOR_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.ARC_ANCHOR_START
import androidx.wear.protolayout.LayoutElementBuilders.Arc
import androidx.wear.protolayout.LayoutElementBuilders.ArcLine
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

/**
 * The car one swipe from the watch face: the same battery ring as the watch app, in the car's paint
 * colour with the charge limit marked, the range and status, Lock and Climate, and Find car.
 */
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
        val ring = Car.ring(car)
        val status = when {
            !reached -> "Phone not connected" to ORANGE
            car.pending != null -> car.pending to BLUE
            car.note != null && !car.noteOk -> car.note to RED
            car.alert != null -> car.alert to RED
            car.charging -> listOfNotNull("Charging", car.power).joinToString(" ") to GREEN
            else -> when (car.locked) { true -> "Locked"; false -> "Unlocked"; null -> "" } to MUTED
        }
        val battery = (car.battery ?: 0).coerceIn(0, 100)
        return box
            .setModifiers(
                Modifiers.Builder().setClickable(open(pkg, "car"))
                    .setSemantics(Semantics.Builder().setContentDescription(StringProp.Builder("Battery ${car.battery ?: "unknown"} percent").build()).build())
                    .build(),
            )
            // The same ring as the watch app: a track, the charge limit as a faint wash, the charge, and a tick at the limit.
            .addContent(arc(SWEEP, PANEL))
            .apply { car.limit?.let { addContent(arc(SWEEP * it / 100f, ring and 0x00FFFFFF or 0x40000000)) } }
            .apply { if (battery > 0) addContent(arc(SWEEP * battery / 100f, ring)) }
            .apply { car.limit?.takeIf { it in 1..99 }?.let { addContent(tick(START + SWEEP * it / 100f)) } }
            .addContent(
                Column.Builder().setWidth(dp(150f))
                    .addContent(text(car.place, 12f, MUTED))
                    .addContent(
                        Row.Builder().setVerticalAlignment(VERTICAL_ALIGN_CENTER)
                            .addContent(text(car.battery?.let { "$it%" } ?: "–", 34f, WHITE, FONT_WEIGHT_MEDIUM))
                            .apply { car.range?.let { addContent(Spacer.Builder().setWidth(dp(6f)).build()).addContent(text(it, 14f, MUTED)) } }
                            .build(),
                    )
                    .addContent(text(status.first, 12f, status.second))
                    .addContent(Spacer.Builder().setHeight(dp(6f)).build())
                    .addContent(
                        Row.Builder().setVerticalAlignment(VERTICAL_ALIGN_CENTER)
                            .addContent(button("lock", "Lock", if (car.locked == true) GREEN else WHITE, PANEL, send(WatchLink.LOCK, now)))
                            .addContent(gap())
                            .addContent(
                                button(
                                    "air", if (car.climateOn) "Stop climate" else "Start climate", if (car.climateOn) ORANGE else WHITE, PANEL,
                                    send(if (car.climateOn) WatchLink.CLIMATE_STOP else WatchLink.CLIMATE_START, now),
                                ),
                            )
                            .build(),
                    )
                    .addContent(Spacer.Builder().setHeight(dp(6f)).build())
                    .addContent(findButton(open(pkg, "find")))
                    .build(),
            )
            .build()
    }

    private const val START = 225f
    private const val SWEEP = 270f

    /** An arc along the screen's edge from the bottom left, [length] degrees clockwise. */
    private fun arc(length: Float, color: Int): LayoutElement = Arc.Builder()
        .setAnchorAngle(degrees(START)).setAnchorType(ARC_ANCHOR_START)
        .addContent(ArcLine.Builder().setLength(degrees(length.coerceAtLeast(0.5f))).setThickness(dp(6f)).setColor(argb(color)).build())
        .build()

    /** A short white mark across the ring at [angle] degrees. */
    private fun tick(angle: Float): LayoutElement = Arc.Builder()
        .setAnchorAngle(degrees(angle)).setAnchorType(ARC_ANCHOR_CENTER)
        .addContent(ArcLine.Builder().setLength(degrees(2.5f)).setThickness(dp(10f)).setColor(argb(WHITE)).build())
        .build()

    /** Find car as a wide pill with its label, the tile's main way into the app. */
    private fun findButton(click: Clickable): LayoutElement = Box.Builder().setWidth(dp(104f)).setHeight(dp(32f)).setModifiers(
        Modifiers.Builder().setClickable(click)
            .setSemantics(Semantics.Builder().setContentDescription(StringProp.Builder("Find car").build()).build())
            .setBackground(Background.Builder().setColor(argb(BLUE)).setCorner(Corner.Builder().setRadius(dp(16f)).build()).build())
            .build(),
    ).addContent(
        Row.Builder().setVerticalAlignment(VERTICAL_ALIGN_CENTER)
            .addContent(
                Image.Builder().setResourceId("place").setWidth(dp(16f)).setHeight(dp(16f))
                    .setColorFilter(ColorFilter.Builder().setTint(argb(0xFF000000.toInt())).build()).build(),
            )
            .addContent(Spacer.Builder().setWidth(dp(4f)).build())
            .addContent(text("Find car", 13f, 0xFF000000.toInt(), FONT_WEIGHT_MEDIUM))
            .build(),
    ).build()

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
