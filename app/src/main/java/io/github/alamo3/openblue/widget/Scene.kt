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
internal fun carScene(context: Context, still: Int, width: Float, height: Float, textRoom: Float, night: Boolean, lights: Boolean): Bitmap {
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
    if (night) nightSky(canvas, w, h, orbX, scale) else daySky(canvas, w, h, orbX, scale)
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
    // Taillight.
    glow(x(45f), y(141f), x(70f), 0xD9FF2A1F.toInt())
    paint.color = 0xFFFF4B3E.toInt()
    canvas.drawRoundRect(RectF(x(34f), y(134f), x(70f), y(147f)), x(4f), x(4f), paint)
    return bmp
}

/** A faint sun and two soft clouds, behind everything else. */
private fun daySky(canvas: Canvas, w: Float, h: Float, sx: Float, dp: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val sy = 28 * dp
    paint.shader = RadialGradient(sx, sy, 28 * dp, 0xB3FFE27A.toInt(), 0x00FFE27A, Shader.TileMode.CLAMP)
    canvas.drawCircle(sx, sy, 28 * dp, paint)
    paint.shader = null
    paint.color = 0xA6FFD54A.toInt()
    canvas.drawCircle(sx, sy, 13 * dp, paint)
    paint.strokeWidth = 2 * dp
    paint.strokeCap = Paint.Cap.ROUND
    for (i in 0 until 8) {
        val a = i * Math.PI / 4
        val cx = kotlin.math.cos(a).toFloat()
        val cy = kotlin.math.sin(a).toFloat()
        canvas.drawLine(sx + cx * 18 * dp, sy + cy * 18 * dp, sx + cx * 25 * dp, sy + cy * 25 * dp, paint)
    }

    /** A cloud [size] dp wide with its flat base at [y]; drawn solid, then faded as one shape. */
    fun cloud(x: Float, y: Float, size: Float, alpha: Int) {
        val u = size * dp / 100f
        val layer = canvas.saveLayerAlpha(0f, 0f, w, h, alpha)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x + 24 * u, y - 14 * u, 14 * u, paint)
        canvas.drawCircle(x + 46 * u, y - 24 * u, 22 * u, paint)
        canvas.drawCircle(x + 70 * u, y - 17 * u, 17 * u, paint)
        canvas.drawRoundRect(RectF(x, y - 22 * u, x + 100 * u, y), 11 * u, 11 * u, paint)
        canvas.restoreToCount(layer)
    }
    cloud(4 * dp, 36 * dp, 86f, 150)
    cloud(w * 0.40f, 28 * dp, 62f, 115)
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
