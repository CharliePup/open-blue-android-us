package io.github.alamo3.openblue.ui

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.work.MonthReport
import io.github.alamo3.openblue.work.Reports
import java.text.NumberFormat
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ReportScreen(vm: MainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var month by remember { mutableStateOf(YearMonth.now()) }
    var saved by remember { mutableStateOf<Uri?>(null) }
    var price by remember { mutableStateOf(vm.gasPrice?.toString().orEmpty()) }
    var mpg by remember { mutableStateOf(vm.gasMpg?.toString().orEmpty()) }
    fun of(m: YearMonth) = Reports.month(m, vm.history, vm.chargeLog, vm.chargePrices.packKwh, vm.gasPrice, vm.gasMpg, ZoneId.systemDefault())
    val report = of(month)
    val lines = reportLines(report, vm.units.miles)
    val title = month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val sixMonths = (5 downTo 0).map { of(month.minusMonths(it.toLong())) }
            saved = uri.takeIf { writePdf(context, it, "${vm.vehicle?.nickname ?: "Your car"}, $title", lines, sixMonths, vm.units.miles) }
        }
    }
    Page("Monthly report", onBack) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { month = month.minusMonths(1); saved = null }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous month") }
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            IconButton(onClick = { month = month.plusMonths(1); saved = null }, enabled = month < YearMonth.now()) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next month")
            }
        }
        lines.forEach { (label, value) -> DetailRow(label, value) }
        Row(Modifier.padding(top = 12.dp)) {
            Button(onClick = { create.launch("ioniq5-$month.pdf") }) { Text("Save as PDF") }
            saved?.let { uri ->
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(Intent.createChooser(send, "Share report")) }
                }) { Text("Share") }
            }
        }
        SectionTitle("Compare with a gas car")
        Text("Fill both in to see what you saved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        fun number(s: String) = s.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it < 1000 }
        OutlinedTextField(
            price, { price = it; vm.changeGas(number(it), number(mpg)) }, label = { Text("Gas price per gallon") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        OutlinedTextField(
            mpg, { mpg = it; vm.changeGas(number(price), number(it)) }, label = { Text("Gas car's miles per gallon") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
    }
}

private fun reportLines(r: MonthReport, miles: Boolean): List<Pair<String, String>> {
    val money = NumberFormat.getCurrencyInstance()
    val f = if (miles) 1.0 else 1.609344
    val unit = if (miles) "mi" else "km"
    return listOf(
        "Distance" to "${(r.miles * f).toInt()} $unit",
        "Charges" to "${r.charges}",
        "Energy added" to "%.0f kWh".format(r.kwh),
        "Charging cost" to (r.cost?.let(money::format) ?: "–"),
        "Efficiency" to (r.milesPerKwh?.let { "%.1f %s/kWh".format(it * f, unit) } ?: "–"),
        "Saved over gas" to (r.saved?.let(money::format) ?: "–"),
    )
}

/** One US Letter page: the month's figures, then energy, cost and distance for six months. */
private fun writePdf(context: Context, uri: Uri, title: String, lines: List<Pair<String, String>>, months: List<MonthReport>, miles: Boolean): Boolean = runCatching {
    val doc = PdfDocument()
    val page = doc.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create())
    val c = page.canvas
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun text(s: String, x: Float, y: Float, size: Float, color: Int = 0xFF1A1D21.toInt(), bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) {
        p.textSize = size
        p.color = color
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        p.textAlign = align
        c.drawText(s, x, y, p)
    }
    val grey = 0xFF6A7178.toInt()
    text(title, 48f, 64f, 22f, bold = true)
    var y = 100f
    lines.forEach { (label, value) ->
        text(label, 48f, y, 12f, grey)
        text(value, 564f, y, 12f, align = Paint.Align.RIGHT)
        y += 22f
    }
    val names = months.map { it.month.format(DateTimeFormatter.ofPattern("MMM")) }
    fun chart(heading: String, values: List<Double>, label: (Double) -> String, top: Float) {
        text(heading, 48f, top, 13f, bold = true)
        val max = values.max().coerceAtLeast(1e-9)
        val base = top + 110f
        values.forEachIndexed { i, v ->
            val x = 60f + i * 84f
            val h = (v / max * 76).toFloat()
            p.color = 0xFF2A78D6.toInt()
            c.drawRect(x, base - h, x + 40f, base, p)
            text(label(v), x + 20f, base - h - 6f, 10f, align = Paint.Align.CENTER)
            text(names[i], x + 20f, base + 16f, 10f, grey, align = Paint.Align.CENTER)
        }
        p.color = 0xFFE1E4E7.toInt()
        c.drawRect(48f, base, 564f, base + 1f, p)
    }
    val money = NumberFormat.getCurrencyInstance()
    chart("Energy added (kWh)", months.map { it.kwh }, { "%.0f".format(it) }, 262f)
    chart("Charging cost", months.map { it.cost ?: 0.0 }, { money.format(it) }, 424f)
    chart(if (miles) "Miles driven" else "Kilometres driven", months.map { it.miles * if (miles) 1.0 else 1.609344 }, { "%.0f".format(it) }, 586f)
    text("Estimated from the battery level and odometer the car reports.", 48f, 752f, 9f, grey)
    doc.finishPage(page)
    context.contentResolver.openOutputStream(uri, "wt")!!.use { doc.writeTo(it) }
    doc.close()
}.isSuccess
