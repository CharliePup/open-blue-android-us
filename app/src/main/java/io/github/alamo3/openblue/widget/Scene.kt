package io.github.alamo3.openblue.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * The car at the left of a [width] x [height] dp picture, leaving [textRoom] dp at the right.
 * With [lights], its lamps are lit and the headlight throws a beam across that room.
 * Lamp positions are pixels in the 960 x 356 side renders.
 */
internal fun carScene(context: Context, still: Int, width: Float, height: Float, textRoom: Float, sky: Daylight.Sky, lights: Boolean, wet: Boolean = false): Bitmap {
    val scale = 2f
    val w = width.coerceIn(150f, 900f) * scale
    val h = height.coerceIn(60f, 400f) * scale
    val bmp = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
    val car = BitmapFactory.decodeResource(context.resources, still) ?: return bmp
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val fit = minOf((w - textRoom * scale) / car.width, h / car.height)
    // The car sits on the bottom edge, next to the battery bar; spare height becomes sky.
    val top = h - car.height * fit
    // Sun and moon sit just left of the text, so they don't get behind it.
    val orbX = w - (textRoom + 12) * scale
    when {
        wet -> overcast(canvas, w, h, scale, sky == Daylight.Sky.NIGHT)
        sky == Daylight.Sky.NIGHT -> nightSky(canvas, w, h, orbX, scale)
        else -> daySky(canvas, w, h, orbX, scale, sky)
    }
    canvas.drawBitmap(car, null, RectF(0f, top, car.width * fit, top + car.height * fit), paint)
    if (!lights) return bmp

    fun x(px: Float) = px * car.width / 960f * fit
    fun y(px: Float) = top + px * car.height / 356f * fit
    fun glow(cx: Float, cy: Float, radius: Float, color: Int) {
        paint.shader = RadialGradient(cx, cy, radius, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null
    }
    // Headlight: a widening beam, then the lamp itself.
    val beam = Path().apply {
        moveTo(x(924f), y(176f)); lineTo(w, y(105f)); lineTo(w, y(285f)); lineTo(x(924f), y(192f)); close()
    }
    paint.shader = LinearGradient(x(924f), 0f, w, 0f, 0x8CFFF4D6.toInt(), 0x00FFF4D6, Shader.TileMode.CLAMP)
    canvas.drawPath(beam, paint)
    paint.shader = null
    glow(x(915f), y(182f), x(48f), 0xE6FFF8E6.toInt())
    paint.color = 0xFFFFFFFF.toInt()
    canvas.drawRoundRect(RectF(x(885f), y(176f), x(928f), y(189f)), x(5f), x(5f), paint)
    // Taillight: the lamp's own slanted outline, filled with rows of lit pixels like the car's.
    val lamp = Path().apply {
        moveTo(x(33f), y(133f)); lineTo(x(68f), y(133f)); lineTo(x(74f), y(149.5f)); lineTo(x(32f), y(149.5f)); close()
    }
    glow(x(48f), y(141f), x(38f), 0x99FF2A1F.toInt())
    paint.color = 0xFF8E1410.toInt()
    canvas.drawPath(lamp, paint)
    canvas.save()
    canvas.clipPath(lamp)
    paint.color = 0xFFFF4B3E.toInt()
    for (row in floatArrayOf(134.5f, 142.5f)) {
        var px = 34.5f
        while (px < 74f) {
            canvas.drawRect(x(px), y(row), x(px + 6.5f), y(row + 5.5f), paint)
            px += 8.5f
        }
    }
    canvas.restore()
    return bmp
}

/** A sun and two soft clouds, behind everything else; the sun sits lower and warmer in the morning and evening. */
private fun daySky(canvas: Canvas, w: Float, h: Float, sx: Float, dp: Float, sky: Daylight.Sky) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val low = sky != Daylight.Sky.MIDDAY
    val sy = (if (low) 40 else 28) * dp
    val (glow, disc) = when (sky) {
        Daylight.Sky.MORNING -> 0xB3FFCF9A to 0xE6FFB46B
        Daylight.Sky.EVENING -> 0xB3FFB380 to 0xE6FF9A5A
        else -> 0xB3FFF1A8 to 0xE6FFD54A
    }
    paint.shader = RadialGradient(sx, sy, 28 * dp, glow.toInt(), (glow and 0x00FFFFFFL).toInt(), Shader.TileMode.CLAMP)
    canvas.drawCircle(sx, sy, 28 * dp, paint)
    paint.shader = null
    paint.color = disc.toInt()
    canvas.drawCircle(sx, sy, 13 * dp, paint)
    paint.strokeWidth = 2 * dp
    paint.strokeCap = Paint.Cap.ROUND
    for (i in 0 until 8) {
        val a = i * Math.PI / 4
        val cx = kotlin.math.cos(a).toFloat()
        val cy = kotlin.math.sin(a).toFloat()
        canvas.drawLine(sx + cx * 18 * dp, sy + cy * 18 * dp, sx + cx * 25 * dp, sy + cy * 25 * dp, paint)
    }

    cloud(canvas, w, h, 4 * dp, 44 * dp, 86f * dp, 0xFFFFFFFF.toInt(), if (low) 190 else 215)
    cloud(canvas, w, h, w * 0.40f, 34 * dp, 62f * dp, 0xFFFFFFFF.toInt(), if (low) 150 else 180)
}

/**
 * A cloud [width] pixels across with its flat base at [y]; drawn solid, then faded as one shape.
 * It stands 0.46 x [width] above its base, so [y] must be at least that to stay in the picture.
 */
private fun cloud(canvas: Canvas, w: Float, h: Float, x: Float, y: Float, width: Float, color: Int, alpha: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val u = width / 100f
    val layer = canvas.saveLayerAlpha(0f, 0f, w, h, alpha)
    paint.color = color
    canvas.drawCircle(x + 24 * u, y - 14 * u, 14 * u, paint)
    canvas.drawCircle(x + 46 * u, y - 24 * u, 22 * u, paint)
    canvas.drawCircle(x + 70 * u, y - 17 * u, 17 * u, paint)
    canvas.drawRoundRect(RectF(x, y - 22 * u, x + 100 * u, y), 11 * u, 11 * u, paint)
    canvas.restoreToCount(layer)
}

/** Heavy clouds in place of the sun or moon while something is falling. */
private fun overcast(canvas: Canvas, w: Float, h: Float, dp: Float, night: Boolean) {
    val dark = (if (night) 0xFF2B3444 else 0xFF66758A).toInt()
    val light = (if (night) 0xFF3A4558 else 0xFFDCE3EA).toInt()
    cloud(canvas, w, h, w * 0.18f, 36 * dp, 70f * dp, dark, 190)
    cloud(canvas, w, h, 4 * dp, 44 * dp, 86f * dp, light, 215)
    cloud(canvas, w, h, w * 0.42f, 40 * dp, 78f * dp, light, 180)
}

/**
 * The whole widget's background as a picture [width] x [height] dp. By day the sky is bright at the
 * top, behind the sun and clouds, pales toward the car, then deepens through blue into navy from
 * [horizon] dp down (the car's wheels), so the battery bar, details and buttons sit on a calm dark
 * colour. Night runs from near black to deep navy.
 */
internal fun skyBackdrop(width: Float, height: Float, sky: Daylight.Sky, horizon: Float, wet: Boolean = false): Bitmap {
    val w = width.coerceIn(100f, 900f)
    val h = height.coerceIn(60f, 900f)
    val bmp = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint()
    if (sky == Daylight.Sky.NIGHT) {
        val colors = intArrayOf(0xFF020306.toInt(), 0xFF0A0F1A.toInt(), 0xFF152238.toInt())
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.55f, colors, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        return bmp
    }
    // Top, middle of the sky, pale band behind the car's body, blue at the wheels, navy, and deepest navy at the bottom.
    val colors = when {
        // Grey while something falls: dull enough for white drops, light enough for dark text.
        wet -> longArrayOf(0xFF7C8DA3, 0xFF9AAABD, 0xFFC0CAD5, 0xFF5A6E8C, 0xFF1B2B45, 0xFF111C32)
        else -> when (sky) {
        Daylight.Sky.MORNING -> longArrayOf(0xFF86B2E6, 0xFFB9D2EE, 0xFFF3DCCB, 0xFF5F7FB8, 0xFF1B2B52, 0xFF111C38)
        Daylight.Sky.EVENING -> longArrayOf(0xFF5C78C4, 0xFFA693C6, 0xFFF0B996, 0xFF6A5F9E, 0xFF2A2350, 0xFF19162F)
        else -> longArrayOf(0xFF3F86D6, 0xFF7FB2E6, 0xFFCFE3F5, 0xFF4F86C6, 0xFF123058, 0xFF0B2140)
    }
    }.map { it.toInt() }.toIntArray()
    val ground = horizon.coerceIn(h * 0.2f, h * 0.9f)
    val stops = floatArrayOf(0f, ground * 0.45f, ground * 0.78f, ground, minOf(ground + 26f, h - 1f), h).map { it / h }.toFloatArray()
    paint.shader = LinearGradient(0f, 0f, 0f, h, colors, stops, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    return bmp
}

/** A faint crescent moon and a scatter of stars. */
private fun nightSky(canvas: Canvas, w: Float, h: Float, mx: Float, dp: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val my = 24 * dp
    paint.shader = RadialGradient(mx, my, 24 * dp, 0x40BFD3FF, 0x00BFD3FF, Shader.TileMode.CLAMP)
    canvas.drawCircle(mx, my, 24 * dp, paint)
    paint.shader = null
    val moon = Path().apply { addCircle(mx, my, 12 * dp, Path.Direction.CW) }
    val bite = Path().apply { addCircle(mx + 7 * dp, my - 5 * dp, 11 * dp, Path.Direction.CW) }
    moon.op(bite, Path.Op.DIFFERENCE)
    paint.color = 0x99E8EEFF.toInt()
    canvas.drawPath(moon, paint)
    // x and y as parts of the picture, then radius in dp and opacity.
    val stars = listOf(
        floatArrayOf(0.03f, 0.10f, 1.3f, 190f), floatArrayOf(0.11f, 0.30f, 0.8f, 130f), floatArrayOf(0.19f, 0.07f, 0.9f, 160f),
        floatArrayOf(0.28f, 0.20f, 1.5f, 200f), floatArrayOf(0.37f, 0.04f, 0.8f, 120f), floatArrayOf(0.46f, 0.15f, 1.0f, 170f),
        floatArrayOf(0.55f, 0.05f, 1.3f, 190f), floatArrayOf(0.62f, 0.25f, 0.8f, 120f), floatArrayOf(0.74f, 0.04f, 1.0f, 150f),
        floatArrayOf(0.98f, 0.03f, 1.1f, 140f), floatArrayOf(0.06f, 0.52f, 0.7f, 100f),
    )
    for ((x, y, r, a) in stars.map { Star(it[0], it[1], it[2], it[3]) }) {
        paint.color = (a.toInt() shl 24) or 0xFFFFFF
        canvas.drawCircle(x * w, y * h, r * dp, paint)
        if (r >= 1.3f) { // the bright ones twinkle
            paint.strokeWidth = 0.6f * dp
            canvas.drawLine(x * w - 4 * dp, y * h, x * w + 4 * dp, y * h, paint)
            canvas.drawLine(x * w, y * h - 4 * dp, x * w, y * h + 4 * dp, paint)
        }
    }
}

private data class Star(val x: Float, val y: Float, val r: Float, val alpha: Float)
