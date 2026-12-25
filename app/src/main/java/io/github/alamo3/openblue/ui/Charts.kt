package io.github.alamo3.openblue.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** How far back a graph looks. */
enum class Span(val label: String, val days: Long?) { WEEK("7 days", 7), MONTH("30 days", 30), QUARTER("90 days", 90), YEAR("1 year", 365), ALL("All", null) }

/** A row of choices to filter a graph by. */
@Composable
fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> OptionPill(label(o), o == selected, { onSelect(o) }) }
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null, outline: Color? = null, onClick: (() -> Unit)? = null,
) {
    Column(
        modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (outline != null) Modifier.border(2.dp, outline, MaterialTheme.shapes.large) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let { androidx.compose.material3.Icon(it, null, Modifier.padding(end = 6.dp).size(18.dp), tint = outline ?: MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Text(value, style = MaterialTheme.typography.titleLarge, color = color, maxLines = 1)
    }
}

/** Colours for up to four series, in a fixed order that stays distinct for colour-blind readers. */
@Composable
fun seriesColors(): List<Color> =
    if (MaterialTheme.colorScheme.background.red < 0.5f) listOf(Color(0xFF3987E5), Color(0xFF199E70), Color(0xFFC98500), Color(0xFFD55181))
    else listOf(Color(0xFF2A78D6), Color(0xFF1BAF7A), Color(0xFFEDA100), Color(0xFFE87BA4))

/** Bars from zero. Tap or drag across to read them, with a light tick at each bar; a dashed line marks the average. */
@Composable
fun BarChart(
    labels: List<String>, values: List<Double>, format: (Double) -> String, color: Color = MaterialTheme.colorScheme.primary,
    selected: Int? = null, onSelect: (Int) -> Unit = {},
) {
    if (values.isEmpty()) return NoData()
    var picked by remember(labels) { mutableStateOf<Int?>(null) }
    val at = (selected ?: picked)?.takeIf { it in values.indices } ?: values.lastIndex
    val haptics = LocalHapticFeedback.current
    fun pick(i: Int) {
        if (i != picked) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        picked = i
        onSelect(i)
    }
    val grid = AppTheme.colors.hairline
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val top = niceMax(values.max())
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("${labels[at]}: ${format(values[at])}", style = MaterialTheme.typography.titleMedium)
        Text(format(top), style = MaterialTheme.typography.labelSmall, color = muted)
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).pointerInput(values.size) {
                detectTapGestures { p -> pick((p.x / (size.width / values.size)).toInt().coerceIn(0, values.lastIndex)) }
            }.pointerInput(values.size) {
                detectHorizontalDragGestures { change, _ -> pick((change.position.x / (size.width / values.size)).toInt().coerceIn(0, values.lastIndex)) }
            },
        ) {
            listOf(0f, 0.5f, 1f).forEach { f -> drawLine(grid, Offset(0f, size.height * f), Offset(size.width, size.height * f), 1.dp.toPx()) }
            val slot = size.width / values.size
            val bar = (slot - 2.dp.toPx()).coerceAtMost(28.dp.toPx()).coerceAtLeast(1f)
            values.forEachIndexed { i, v ->
                val h = (v / top).toFloat() * size.height
                if (h <= 0f) return@forEachIndexed
                val x = slot * i + (slot - bar) / 2
                val r = CornerRadius(4.dp.toPx().coerceAtMost(bar / 2))
                val c = if (i == at) color else color.copy(alpha = 0.5f)
                // Rounded on top, square at the baseline, painted once so the see-through ones stay even.
                val round = CornerRadius(minOf(r.x, h))
                drawPath(
                    Path().apply {
                        addRoundRect(RoundRect(x, size.height - h, x + bar, size.height, topLeftCornerRadius = round, topRightCornerRadius = round))
                    },
                    c,
                )
            }
            // What's normal: the average of the bars that have a value.
            val active = values.filter { it > 0 }
            if (active.size >= 3) {
                val y = size.height - (active.average() / top).toFloat() * size.height
                drawLine(muted, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
        }
        AxisEnds(labels.first(), labels.last())
    }
}

/** One or more lines over time. Tap or drag across to read a day, with a light tick at each one; a single line gets a soft fill under it. */
@Composable
fun LineChart(
    series: List<Pair<String, List<Pair<LocalDate, Double>>>>, format: (Double) -> String,
    colors: List<Color> = seriesColors(),
) {
    val days = series.flatMap { s -> s.second.map { it.first.toEpochDay() } }
    if (days.isEmpty()) return NoData()
    val first = days.min()
    val last = days.max()
    val values = series.flatMap { s -> s.second.map { it.second } }
    val pad = ((values.max() - values.min()) * 0.1).coerceAtLeast(1.0)
    val lo = (values.min() - pad).coerceAtLeast(0.0)
    val hi = values.max() + pad
    var picked by remember(first, last, series.size) { mutableStateOf<Long?>(null) }
    val at = picked ?: last
    val haptics = LocalHapticFeedback.current
    fun pick(day: Long) {
        if (day != picked) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        picked = day
    }
    val grid = AppTheme.colors.hairline
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val dateFmt = DateTimeFormatter.ofPattern("MMM d")
    fun nearest(points: List<Pair<LocalDate, Double>>) = points.minByOrNull { abs(it.first.toEpochDay() - at) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(LocalDate.ofEpochDay(at).format(dateFmt), style = MaterialTheme.typography.bodySmall, color = muted)
        // The readout doubles as the legend.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            series.forEachIndexed { i, (name, points) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (series.size > 1) Canvas(Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape)) { drawRect(colors[i % colors.size]) }
                    Text(
                        (if (series.size > 1) "$name " else "") + (nearest(points)?.let { format(it.second) } ?: "–"),
                        style = if (series.size > 1) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
        Text(format(hi), style = MaterialTheme.typography.labelSmall, color = muted)
        fun dayAt(x: Float, width: Int) = first + ((x / width).coerceIn(0f, 1f) * (last - first)).roundToInt()
        Canvas(
            Modifier.fillMaxWidth().height(160.dp)
                .pointerInput(first, last) { detectTapGestures { pick(dayAt(it.x, size.width)) } }
                .pointerInput(first, last) { detectHorizontalDragGestures { change, _ -> pick(dayAt(change.position.x, size.width)) } },
        ) {
            listOf(0f, 0.5f, 1f).forEach { f -> drawLine(grid, Offset(0f, size.height * f), Offset(size.width, size.height * f), 1.dp.toPx()) }
            fun x(d: Long) = if (last == first) size.width / 2 else (d - first).toFloat() / (last - first) * size.width
            fun y(v: Double) = size.height - ((v - lo) / (hi - lo)).toFloat() * size.height
            if (picked != null) drawLine(muted, Offset(x(at), 0f), Offset(x(at), size.height), 1.dp.toPx())
            series.forEachIndexed { i, (_, points) ->
                val c = colors[i % colors.size]
                val path = Path()
                points.forEachIndexed { j, (d, v) -> if (j == 0) path.moveTo(x(d.toEpochDay()), y(v)) else path.lineTo(x(d.toEpochDay()), y(v)) }
                if (series.size == 1 && points.size > 1) {
                    val area = Path().apply {
                        addPath(path)
                        lineTo(x(points.last().first.toEpochDay()), size.height)
                        lineTo(x(points.first().first.toEpochDay()), size.height)
                        close()
                    }
                    drawPath(area, Brush.verticalGradient(listOf(c.copy(alpha = 0.28f), Color.Transparent)))
                }
                drawPath(path, c, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (points.size == 1) drawCircle(c, 4.dp.toPx(), Offset(x(points[0].first.toEpochDay()), y(points[0].second)))
                if (picked != null) nearest(points)?.let { drawCircle(c, 4.dp.toPx(), Offset(x(it.first.toEpochDay()), y(it.second))) }
            }
        }
        Text(format(lo), style = MaterialTheme.typography.labelSmall, color = muted)
        AxisEnds(LocalDate.ofEpochDay(first).format(dateFmt), LocalDate.ofEpochDay(last).format(dateFmt))
    }
}

@Composable
private fun AxisEnds(start: String, end: String) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, style = MaterialTheme.typography.labelSmall, color = muted)
        Text(end, style = MaterialTheme.typography.labelSmall, color = muted)
    }
}

@Composable
private fun NoData() = Text(
    "Nothing to graph yet. It fills in as the app hears from your car.",
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(vertical = 16.dp),
)

/** The next round number at or above [v], for the top of an axis. */
fun niceMax(v: Double): Double {
    if (v <= 0) return 1.0
    var step = 1.0
    while (step * 10 < v) step *= 10
    while (step > v) step /= 10
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * step }.first { it >= v }
}
