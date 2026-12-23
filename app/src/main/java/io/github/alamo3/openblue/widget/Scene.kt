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
internal fun carScene(context: Context, still: Int, width: Float, height: Float, textRoom: Float, lights: Boolean): Bitmap {
    val scale = 2f
    val w = width.coerceIn(150f, 900f) * scale
    val h = height.coerceIn(60f, 400f) * scale
    val bmp = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
    val car = BitmapFactory.decodeResource(context.resources, still) ?: return bmp
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val fit = minOf((w - textRoom * scale) / car.width, h / car.height)
    val top = (h - car.height * fit) / 2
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
