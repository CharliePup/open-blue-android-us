package io.github.alamo3.openblue.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.alamo3.openblue.work.DayValue
import io.github.alamo3.openblue.work.MonthDetail
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** What the PDF says beside the month's figures. */
class ReportInfo(
    val name: String,
    val car: String,
    /** Only the last characters are printed: these reports get shared. */
    val vin: String,
    val miles: Boolean,
    val logo: Bitmap?,
    val photo: Bitmap?,
    /** Service work done this month, one line each. */
    val service: List<String>,
    /** Label, value and whether it needs attention; only for the current month. */
    val checks: List<Triple<String, String, Boolean>>,
    val created: LocalDate,
)

/** The monthly report as two US Letter pages, drawn with plain canvas calls so it stays sharp. */
object ReportPdf {
    const val WIDTH = 612
    const val HEIGHT = 792
    const val PAGES = 2

    private const val NAVY = 0xFF0E1B2C.toInt()
    private const val INK = 0xFF1A1D21.toInt()
    private const val GREY = 0xFF6A7178.toInt()
    private const val LINE = 0xFFE3E7EB.toInt()
    private const val PANEL = 0xFFF5F7F9.toInt()
    private const val BLUE = 0xFF2A78D6.toInt()
    private const val GREEN = 0xFF17996C.toInt()
    private const val ORANGE = 0xFFD9772B.toInt()
    private const val PINK = 0xFFC94F7C.toInt()
    private val SERIES = intArrayOf(BLUE, GREEN, ORANGE, PINK)
    private const val LEFT = 40f
    private const val RIGHT = 572f

    private class Pen(val c: Canvas) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        fun text(s: String, x: Float, y: Float, size: Float, color: Int = INK, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) {
            p.style = Paint.Style.FILL
            p.textSize = size
            p.color = color
            p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            p.textAlign = align
            c.drawText(s, x, y, p)
        }

        fun box(l: Float, t: Float, r: Float, b: Float, color: Int, radius: Float = 0f) {
            p.style = Paint.Style.FILL
            p.color = color
            c.drawRoundRect(RectF(l, t, r, b), radius, radius, p)
        }

        fun picture(b: Bitmap, into: RectF, round: Float = 0f) {
            c.save()
            if (round > 0) c.clipPath(Path().apply { addRoundRect(into, round, round, Path.Direction.CW) })
            p.isFilterBitmap = true
            c.drawBitmap(b, Rect(0, 0, b.width, b.height), into, p)
            c.restore()
        }

        fun heading(s: String, x: Float, y: Float) {
            box(x, y - 10f, x + 3f, y + 2f, BLUE, 1.5f)
            text(s, x + 10f, y, 12.5f, bold = true)
        }
    }

    fun draw(canvas: Canvas, page: Int, d: MonthDetail, info: ReportInfo) {
        val pen = Pen(canvas)
        pen.box(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), 0xFFFFFFFF.toInt())
        if (page == 0) first(pen, d, info) else second(pen, d, info)
        pen.box(LEFT, 754f, RIGHT, 754.8f, LINE)
        pen.text("My IONIQ 5  ·  Estimates from the battery level, odometer and drives the car reports", LEFT, 770f, 8f, GREY)
        pen.text("Page ${page + 1} of $PAGES", RIGHT, 770f, 8f, GREY, align = Paint.Align.RIGHT)
    }

    private fun first(pen: Pen, d: MonthDetail, info: ReportInfo) {
        val s = d.summary
        val title = s.month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        pen.box(0f, 0f, WIDTH.toFloat(), 148f, NAVY)
        info.logo?.let { pen.picture(it, RectF(LEFT, 28f, LEFT + 52f, 80f), 12f) }
        pen.text(info.name, LEFT + 66f, 50f, 20f, 0xFFFFFFFF.toInt(), true)
        pen.text("Monthly Vehicle Report", LEFT + 66f, 70f, 11f, 0xFF9DB4CF.toInt())
        pen.text(title, LEFT, 118f, 26f, 0xFFFFFFFF.toInt(), true)
        pen.text(listOf(info.car, "VIN ending ${info.vin.takeLast(6)}").joinToString("  ·  "), LEFT, 136f, 9f, 0xFF9DB4CF.toInt())
        info.photo?.let {
            val w = 220f
            val h = w * it.height / it.width
            pen.picture(it, RectF(RIGHT - w, 140f - h, RIGHT, 140f))
        }

        val f = if (info.miles) 1.0 else 1.609344
        val unit = if (info.miles) "mi" else "km"
        val money = NumberFormat.getCurrencyInstance()
        val b = d.before
        fun tile(i: Int, label: String, value: String, note: String) {
            val w = (RIGHT - LEFT - 20f) / 3
            val x = LEFT + (i % 3) * (w + 10f)
            val y = 166f + (i / 3) * 70f
            pen.box(x, y, x + w, y + 62f, PANEL, 8f)
            pen.text(label.uppercase(), x + 10f, y + 17f, 7.5f, GREY, true)
            pen.text(value, x + 10f, y + 40f, 18f, bold = true)
            pen.text(note, x + 10f, y + 54f, 8f, GREY)
        }
        tile(0, "Distance", "%,.0f %s".format(s.miles * f, unit), change(s.miles, b?.miles))
        tile(1, "Energy added", "%.0f kWh".format(s.kwh), change(s.kwh, b?.kwh))
        tile(2, "Charging cost", s.cost?.let(money::format) ?: "–", if (s.unpaid > 0) "${s.unpaid} public without a total" else change(s.cost, b?.cost))
        tile(3, "Efficiency", s.milesPerKwh?.let { "%.1f %s/kWh".format(it * f, unit) } ?: "–", change(s.milesPerKwh, b?.milesPerKwh))
        tile(4, "Charges", "${s.charges}", if (d.drives > 0) "${d.drives} drives recorded" else " ")
        tile(5, "Saved over gas", s.saved?.let(money::format) ?: "–", if (s.saved == null) "Add a gas price in the app" else "against your gas car")

        pen.heading("Daily distance ($unit)", LEFT, 328f)
        bars(pen, d.dailyMiles.map { it * f }, LEFT, 338f, RIGHT, 448f, BLUE, s.month.lengthOfMonth())
        pen.heading("Energy added by day (kWh)", LEFT, 478f)
        bars(pen, d.dailyKwh, LEFT, 488f, RIGHT, 598f, GREEN, s.month.lengthOfMonth())

        pen.heading("Where you charged", LEFT, 628f)
        split(pen, d.places.map { it.place.label to it.kwh }, LEFT, 640f, 296f)
        val costs = d.places.filter { it.cost != null }.joinToString("  ·  ") { "${it.place.label} ${money.format(it.cost)}" }
        if (costs.isNotEmpty()) pen.text("Cost: $costs", LEFT, 676f, 8f, GREY)
        d.publicPerKwh?.let { pen.text("Public average ${money.format(it)} per kWh added", LEFT, 686f, 8f, GREY) }
        pen.heading("Charger type", 316f, 628f)
        split(pen, listOf("Level 1", "Level 2", "DC fast", "Unknown").zip(d.byLevel).filter { it.second > 0 }, 316f, 640f, RIGHT)

        pen.heading("Where the energy went", LEFT, 710f)
        split(pen, listOf("Driving", "Climate", "Accessories", "Battery care").zip(d.usage), LEFT, 720f, RIGHT)
        if (d.regenKwh > 0) pen.text("%.0f kWh recovered by regeneration".format(d.regenKwh), RIGHT, 710f, 9f, GREEN, align = Paint.Align.RIGHT)
    }

    private fun second(pen: Pen, d: MonthDetail, info: ReportInfo) {
        val month = d.summary.month
        val f = if (info.miles) 1.0 else 1.609344
        val unit = if (info.miles) "mi" else "km"
        pen.box(0f, 0f, WIDTH.toFloat(), 46f, NAVY)
        info.logo?.let { pen.picture(it, RectF(LEFT, 11f, LEFT + 24f, 35f), 6f) }
        pen.text("${info.name}  ·  ${month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))}", LEFT + 34f, 28f, 11f, 0xFFFFFFFF.toInt(), true)
        pen.text("Vehicle health and trends", RIGHT, 28f, 9f, 0xFF9DB4CF.toInt(), align = Paint.Align.RIGHT)

        val days = month.lengthOfMonth()
        pen.heading("Battery level (%)", LEFT, 76f)
        lines(pen, listOf(d.battery), LEFT, 86f, 296f, 176f, days)
        pen.heading("Range on a full battery ($unit)", 316f, 76f)
        lines(pen, listOf(d.fullRange.map { DayValue(it.day, it.value * f) }), 316f, 86f, RIGHT, 176f, days)
        pen.heading("12V battery (%)", LEFT, 210f)
        lines(pen, listOf(d.v12), LEFT, 220f, 296f, 310f, days)
        pen.heading("Tire pressure (psi)", 316f, 210f)
        lines(pen, d.tires, 316f, 220f, RIGHT, 310f, days)
        listOf("FL", "FR", "RL", "RR").forEachIndexed { i, n ->
            val x = 450f + i * 32f
            pen.box(x, 204f, x + 6f, 210f, SERIES[i], 3f)
            pen.text(n, x + 9f, 210f, 8f, GREY)
        }

        var y = 344f
        pen.heading("Summary", LEFT, y)
        y += 8f
        fun row(label: String, value: String, color: Int = INK) {
            y += 18f
            pen.text(label, LEFT, y, 10f, GREY)
            pen.text(value, RIGHT, y, 10f, color, align = Paint.Align.RIGHT)
            pen.box(LEFT, y + 5f, RIGHT, y + 5.6f, LINE)
        }
        val start = d.startOdometer
        val end = d.endOdometer
        if (start != null && end != null) row("Odometer", "%,.0f to %,.0f %s".format(start * f, end * f, unit))
        row("Battery lost while parked", "${d.parkedLoss}%")
        d.v12.minOfOrNull { it.value }?.let { row("Lowest 12V reading", "%.0f%%".format(it), if (it < 60) ORANGE else INK) }
        d.tires.flatten().minOfOrNull { it.value }?.let { row("Lowest tire pressure", "%.0f psi".format(it)) }

        if (info.checks.isNotEmpty()) {
            y += 34f
            pen.heading("Latest health check", LEFT, y)
            y += 8f
            info.checks.forEach { (label, value, attention) -> row(label, value, if (attention) ORANGE else GREEN) }
        }
        y += 34f
        pen.heading("Service this month", LEFT, y)
        y += 8f
        if (info.service.isEmpty()) {
            y += 18f
            pen.text("No service recorded.", LEFT, y, 10f, GREY)
        } else info.service.take(5).forEach { y += 18f; pen.text(it, LEFT, y, 10f) }
        pen.text("Created ${info.created.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}", RIGHT, 740f, 8f, GREY, align = Paint.Align.RIGHT)
    }

    private fun change(now: Double?, before: Double?): String {
        if (now == null || before == null || before == 0.0) return "No earlier month to compare"
        val pct = (now - before) / before * 100
        return if (kotlin.math.abs(pct) < 0.5) "Same as last month" else "%s %.0f%% on last month".format(if (pct > 0) "▲" else "▼", kotlin.math.abs(pct))
    }

    private fun axis(pen: Pen, top: Float, bottom: Float, l: Float, r: Float, lo: Double, hi: Double) {
        listOf(0f, 0.5f, 1f).forEach { f ->
            val y = bottom - (bottom - top) * f
            pen.box(l + 26f, y, r, y + 0.6f, LINE)
            pen.text("%.0f".format(lo + (hi - lo) * f), l + 20f, y + 3f, 7.5f, GREY, align = Paint.Align.RIGHT)
        }
    }

    private fun dayLabels(pen: Pen, l: Float, r: Float, y: Float, days: Int) {
        listOf(1, 8, 15, 22, days).forEach { day ->
            pen.text("$day", l + (day - 0.5f) / days * (r - l), y, 7.5f, GREY, align = Paint.Align.CENTER)
        }
    }

    private fun bars(pen: Pen, values: List<Double>, l: Float, t: Float, r: Float, b: Float, color: Int, days: Int) {
        val top = niceMax(values.maxOrNull() ?: 0.0)
        axis(pen, t + 6f, b - 12f, l, r, 0.0, top)
        val left = l + 26f
        val slot = (r - left) / days
        values.forEachIndexed { i, v ->
            if (v > 0) pen.box(left + i * slot + 1.5f, (b - 12f - (v / top) * (b - t - 18f)).toFloat(), left + (i + 1) * slot - 1.5f, b - 12f, color, 2f)
        }
        dayLabels(pen, left, r, b, days)
    }

    private fun lines(pen: Pen, series: List<List<DayValue>>, l: Float, t: Float, r: Float, b: Float, days: Int) {
        val all = series.flatten().map { it.value }
        if (all.isEmpty()) return pen.text("Nothing recorded this month.", l, t + 30f, 9f, GREY)
        val lo = kotlin.math.floor((all.min() - 2).coerceAtLeast(0.0))
        val hi = kotlin.math.ceil(all.max() + 2)
        axis(pen, t + 6f, b - 12f, l, r, lo, hi)
        val left = l + 26f
        series.forEachIndexed { i, points ->
            val path = Path()
            points.forEachIndexed { j, p ->
                val x = left + (p.day.dayOfMonth - 0.5f) / days * (r - left)
                val y = (b - 12f - (p.value - lo) / (hi - lo) * (b - t - 18f)).toFloat()
                if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            pen.p.style = Paint.Style.STROKE
            pen.p.strokeWidth = 1.4f
            pen.p.strokeJoin = Paint.Join.ROUND
            pen.p.color = SERIES[i % SERIES.size]
            pen.c.drawPath(path, pen.p)
        }
        dayLabels(pen, left, r, b, days)
    }

    /** One bar cut into parts, with a legend under it. */
    private fun split(pen: Pen, parts: List<Pair<String, Double>>, l: Float, t: Float, r: Float) {
        val total = parts.sumOf { it.second }
        pen.box(l, t, r, t + 10f, LINE, 5f)
        if (total <= 0) return pen.text("Nothing recorded", l, t + 24f, 8f, GREY)
        var x = l
        parts.forEachIndexed { i, (_, v) ->
            val w = (v / total * (r - l)).toFloat()
            if (w > 0) pen.box(x, t, x + w, t + 10f, SERIES[i % SERIES.size], 2f)
            x += w
        }
        var at = l
        parts.forEachIndexed { i, (name, v) ->
            val label = "%s %.0f kWh".format(name, v)
            pen.box(at, t + 17f, at + 6f, t + 23f, SERIES[i % SERIES.size], 3f)
            pen.text(label, at + 9f, t + 23f, 8f, GREY)
            at += pen.p.measureText(label) + 20f
        }
    }
}
