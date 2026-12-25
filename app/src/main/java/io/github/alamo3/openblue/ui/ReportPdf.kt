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
    /** The car's paint as ARGB, for the cover band; null keeps it a neutral blue-grey. */
    val paint: Long? = null,
    val appName: String = "My IONIQ 5",
)

/** The monthly report as two US Letter pages, drawn with plain canvas calls so it stays sharp. */
object ReportPdf {
    const val WIDTH = 612
    const val HEIGHT = 792
    const val PAGES = 2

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
        pen.text("${info.appName}  ·  Estimates from the battery level, odometer and drives the car reports", LEFT, 770f, 8f, GREY)
        pen.text("Page ${page + 1} of $PAGES", RIGHT, 770f, 8f, GREY, align = Paint.Align.RIGHT)
    }

    private fun first(pen: Pen, d: MonthDetail, info: ReportInfo) {
        val s = d.summary
        val title = s.month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        val f = if (info.miles) 1.0 else 1.609344
        val unit = if (info.miles) "mi" else "km"
        val money = NumberFormat.getCurrencyInstance()
        val b = d.before

        // Cover: a band in a pale wash of the car's paint, with the month told in one line.
        val tint = info.paint?.toInt() ?: 0xFF9DB4C4.toInt()
        pen.p.shader = android.graphics.LinearGradient(
            0f, 0f, WIDTH.toFloat(), 160f, mix(tint, 0xFFFFFFFF.toInt(), 0.82f), mix(tint, 0xFFFFFFFF.toInt(), 0.35f), android.graphics.Shader.TileMode.CLAMP,
        )
        pen.c.drawRect(0f, 0f, WIDTH.toFloat(), 160f, pen.p)
        pen.p.shader = null
        info.photo?.let {
            val w = 240f
            val h = w * it.height / it.width
            pen.picture(it, RectF(RIGHT - w + 10f, 156f - h, RIGHT + 10f, 156f))
        }
        info.logo?.let { pen.picture(it, RectF(LEFT, 26f, LEFT + 28f, 54f), 7f) }
        pen.text("${info.name}  ·  $title", LEFT + (if (info.logo != null) 38f else 0f), 45f, 11f, INK, true)
        val miles = s.miles * f
        val headline = if (s.cost != null && miles > 0) "%,.0f %s for %s".format(miles, unit, money.format(s.cost)) else "%,.0f %s driven".format(miles, unit)
        pen.text(headline, LEFT, 92f, 30f, INK, true)
        val story = listOfNotNull(
            s.saved?.takeIf { it > 0 }?.let { "${money.format(it)} less than a gas car." },
            d.places.maxByOrNull { it.kwh }?.takeIf { it.kwh > 0 }?.let {
                "Most charging was " + when (it.place) {
                    io.github.alamo3.openblue.work.ChargePlace.HOME -> "at home."
                    io.github.alamo3.openblue.work.ChargePlace.WORK -> "at work."
                    io.github.alamo3.openblue.work.ChargePlace.PUBLIC -> "at public chargers."
                }
            },
        )
        // One sentence a line, so the story stays clear of the car photo on the right.
        story.forEachIndexed { i, line -> pen.text(line, LEFT, 113f + i * 14f, 11f, 0xFF3B4B58.toInt()) }
        pen.text(listOf(info.car, "VIN ending ${info.vin.takeLast(6)}").joinToString("  ·  "), LEFT, 148f, 8.5f, 0xFF4F5E6A.toInt())

        // Three figures large, each against last month, then three smaller ones.
        fun big(i: Int, label: String, value: String, note: String, noteColor: Int) {
            val w = (RIGHT - LEFT - 20f) / 3
            val x = LEFT + i * (w + 10f)
            val y = 176f
            pen.box(x, y, x + w, y + 70f, PANEL, 10f)
            pen.text(label, x + 12f, y + 18f, 9f, GREY)
            pen.text(value, x + 12f, y + 45f, 22f, bold = true)
            pen.text(note, x + 12f, y + 60f, 8f, noteColor)
        }
        fun small(i: Int, label: String, value: String, note: String) {
            val w = (RIGHT - LEFT - 20f) / 3
            val x = LEFT + i * (w + 10f)
            val y = 254f
            pen.box(x, y, x + w, y + 46f, PANEL, 10f)
            pen.text(label, x + 12f, y + 16f, 8.5f, GREY)
            pen.text(value, x + 12f, y + 33f, 13f, bold = true)
            pen.text(note, x + w - 10f, y + 33f, 7.5f, GREY, align = Paint.Align.RIGHT)
        }
        // Green where the change is good for you, orange where it isn't; distance is neither.
        fun tone(now: Double?, before: Double?, upIsGood: Boolean): Int {
            if (now == null || before == null || before == 0.0 || kotlin.math.abs(now - before) / before < 0.005) return GREY
            return if ((now > before) == upIsGood) GREEN else ORANGE
        }
        big(0, "Distance", "%,.0f %s".format(miles, unit), change(s.miles, b?.miles), GREY)
        big(1, "Charging cost", s.cost?.let(money::format) ?: "–",
            if (s.unpaid > 0) "${s.unpaid} public without a total" else change(s.cost, b?.cost),
            if (s.unpaid > 0) GREY else tone(s.cost, b?.cost, upIsGood = false))
        big(2, "Efficiency", s.milesPerKwh?.let { "%.1f %s/kWh".format(it * f, unit) } ?: "–", change(s.milesPerKwh, b?.milesPerKwh), tone(s.milesPerKwh, b?.milesPerKwh, upIsGood = true))
        small(0, "Energy added", "%.0f kWh".format(s.kwh), change(s.kwh, b?.kwh).take(22))
        small(1, "Charges", "${s.charges}", if (d.drives > 0) "${d.drives} drives" else "")
        small(2, "Saved over gas", s.saved?.let(money::format) ?: "–", if (s.saved == null) "Add a gas price" else "vs your gas car")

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
        val tint = info.paint?.toInt() ?: 0xFF9DB4C4.toInt()
        pen.box(0f, 0f, WIDTH.toFloat(), 46f, mix(tint, 0xFFFFFFFF.toInt(), 0.72f))
        info.logo?.let { pen.picture(it, RectF(LEFT, 11f, LEFT + 24f, 35f), 6f) }
        pen.text("${info.name}  ·  ${month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))}", LEFT + 34f, 28f, 11f, INK, true)
        pen.text("Vehicle health and trends", RIGHT, 28f, 9f, 0xFF3B4B58.toInt(), align = Paint.Align.RIGHT)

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
        fun row(label: String, value: String, color: Int = INK, dot: Int? = null) {
            y += 18f
            // A health check gets a green or orange dot, so the page reads as a checklist.
            if (dot != null) pen.box(LEFT, y - 6.5f, LEFT + 7f, y + 0.5f, dot, 3.5f)
            pen.text(label, LEFT + (if (dot != null) 13f else 0f), y, 10f, GREY)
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
            info.checks.forEach { (label, value, attention) -> (if (attention) ORANGE else GREEN).let { row(label, value, it, dot = it) } }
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

    /** [a] moved toward [b] by [t] (0 keeps a, 1 gives b), channel by channel. */
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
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
        val peak = values.indices.maxByOrNull { values[it] }?.takeIf { values[it] > 0 }
        fun yOf(v: Double) = (b - 12f - (v / top) * (b - t - 18f)).toFloat()
        values.forEachIndexed { i, v ->
            // The busiest day is drawn darker and labelled with its value.
            if (v > 0) pen.box(left + i * slot + 1.5f, yOf(v), left + (i + 1) * slot - 1.5f, b - 12f, if (i == peak) mix(color, INK, 0.35f) else color, 3f)
        }
        peak?.let { i -> pen.text("%.0f".format(values[i]), left + (i + 0.5f) * slot, yOf(values[i]) - 3f, 7.5f, INK, true, Paint.Align.CENTER) }
        // A dashed line at the average of the days with any value.
        val active = values.filter { it > 0 }
        if (active.size >= 2) {
            val y = yOf(active.average())
            pen.p.style = Paint.Style.STROKE
            pen.p.strokeWidth = 0.8f
            pen.p.color = INK
            pen.p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 2.5f), 0f)
            pen.c.drawLine(left, y, r, y, pen.p)
            pen.p.pathEffect = null
            pen.p.style = Paint.Style.FILL
            pen.text("avg %.0f".format(active.average()), r, y - 3f, 7f, GREY, align = Paint.Align.RIGHT)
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
