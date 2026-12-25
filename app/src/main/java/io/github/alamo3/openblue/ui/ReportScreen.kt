package io.github.alamo3.openblue.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.alamo3.openblue.MainViewModel
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.data.ServiceStore
import io.github.alamo3.openblue.work.Job
import io.github.alamo3.openblue.work.MonthDetail
import io.github.alamo3.openblue.work.Reports
import io.github.alamo3.openblue.work.detail
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.time.format.DateTimeFormatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import io.github.alamo3.openblue.api.GasPrices
import io.github.alamo3.openblue.api.VehicleInfo
import io.github.alamo3.openblue.work.ReportArchive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

@Composable
fun ReportScreen(vm: MainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var month by remember { mutableStateOf(YearMonth.now()) }
    var saved by remember { mutableStateOf<Uri?>(null) }
    // Starts from the typed price, or else the weekly average once it arrives.
    var price by remember(vm.autoGasPrice) { mutableStateOf(vm.gasPrice?.toString() ?: vm.autoGasPrice?.let { "%.2f".format(Locale.US, it) }.orEmpty()) }
    var mpg by remember { mutableStateOf(vm.gasMpg?.toString().orEmpty()) }
    LaunchedEffect(vm.vehicle?.id) { vm.refreshTripsIfOld() }
    LaunchedEffect(Unit) { vm.refreshGasPrice() }
    val zone = ZoneId.systemDefault()
    val d = Reports.detail(month, vm.history, vm.chargeLog, vm.trips, vm.chargePrices.packKwh, vm.gasPriceUsed, vm.gasMpg, zone)
    val s = d.summary
    val title = month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    val app = AppTheme.colors
    val scheme = MaterialTheme.colorScheme
    val miles = vm.units.miles
    val f = if (miles) 1.0 else 1.609344
    val unit = if (miles) "mi" else "km"
    val money = NumberFormat.getCurrencyInstance()
    // The daily charts stop at today, so they open on a day that has happened.
    val shownDays = if (month == YearMonth.now()) LocalDate.now().dayOfMonth else month.lengthOfMonth()
    val dayNames = (1..shownDays).map { month.atDay(it).format(DateTimeFormatter.ofPattern("MMM d")) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) saved = uri.takeIf {
            runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { writePdf(it, d, reportInfo(context, vm, month)) } }.isSuccess
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Monthly report", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 120.dp)) {
            // The month and its headline figure.
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(scheme.surfaceContainer).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Stepper(
                    "Previous month", "Next month",
                    onLess = { month = month.minusMonths(1); saved = null },
                    onMore = { if (month < YearMonth.now()) { month = month.plusMonths(1); saved = null } },
                    lessIcon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft, moreIcon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                ) { Text(title, style = MaterialTheme.typography.titleMedium) }
                HorizontalDivider(color = app.hairline, modifier = Modifier.padding(vertical = 12.dp))
                Text("%,.0f %s".format(s.miles * f, unit), style = MaterialTheme.typography.displayMedium)
                Text("driven", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Delta(s.miles, d.before?.miles)
            }

            PastReports(vm) { month = it; saved = null }

            Pair2(
                { Figure("Energy added", "%.0f kWh".format(s.kwh), app.charge, it) { Delta(s.kwh, d.before?.kwh) } },
                { Figure("Charging cost", s.cost?.let(money::format) ?: "–", app.cool, it) { if (s.unpaid > 0) Note("${s.unpaid} public without a total") else Delta(s.cost, d.before?.cost) } },
            )
            Pair2(
                { Figure("Efficiency", s.milesPerKwh?.let { e -> "%.1f".format(e * f) } ?: "–", app.cool, it) { Note("$unit per kWh") } },
                { Figure("Lost parked", "${d.parkedLoss}%", app.heat, it) { Note("of the battery") } },
            )

            Panel("Distance by day") { BarChart(dayNames, d.dailyMiles.take(shownDays).map { it * f }, { "%.0f $unit".format(it) }, app.cool) }
            Panel("Charging", "${s.charges} charges") {
                BarChart(dayNames, d.dailyKwh.take(shownDays), { "%.0f kWh".format(it) }, app.charge)
                SplitBar(d.places.map { it.place.label to it.kwh })
                d.places.filter { it.kwh > 0 }.forEach { p ->
                    Note("${p.place.label} cost: ${p.cost?.let(money::format) ?: "not entered"}")
                }
                d.publicPerKwh?.let { Note("Public average: ${money.format(it)} per kWh added") }
                SplitBar(listOf("Level 1", "Level 2", "DC fast", "Unknown").zip(d.byLevel).filter { it.second > 0 })
            }
            Panel("Where the energy went", if (d.drives > 0) "${d.drives} drives" else null) {
                SplitBar(listOf("Driving", "Climate", "Accessories", "Battery care").zip(d.usage))
                if (d.regenKwh > 0) Text("%.0f kWh recovered by regeneration".format(d.regenKwh), style = MaterialTheme.typography.bodySmall, color = app.charge)
            }
            Panel("Battery level") { LineChart(listOf("" to d.battery.map { it.day to it.value }), { "%.0f%%".format(it) }) }
            Panel("Range on a full battery") { LineChart(listOf("" to d.fullRange.map { it.day to it.value * f }), { "%.0f $unit".format(it) }) }
            Panel("12V battery") { LineChart(listOf("" to d.v12.map { it.day to it.value }), { "%.0f%%".format(it) }) }
            Panel("Tire pressure") {
                LineChart(listOf("FL", "FR", "RL", "RR").zip(d.tires).map { (n, v) -> n to v.map { it.day to it.value } }, { "%.0f".format(it) })
            }

            Panel("Compared with a gas car", s.saved?.let { "${money.format(it)} saved" }) {
                fun number(t: String) = t.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it < 1000 }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        price, { price = it; vm.changeGas(number(it), number(mpg)) }, label = { Text("Gas $/gal") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        mpg, { mpg = it; vm.changeGas(vm.gasPrice, number(it)) }, label = { Text("Gas car mpg") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                }
                Note(
                    when {
                        vm.gasPrice != null -> "Using your price. Clear it to use the weekly average."
                        vm.autoGasPrice != null -> "${GasPrices.REGION} average for the week of ${vm.autoGasWeek}, from the U.S. EIA"
                        else -> "The weekly average fills in when it can be fetched."
                    },
                )
            }

            Spacer(Modifier.height(16.dp))
            BigButton("Save PDF report", scheme.primary, scheme.onPrimary) { create.launch("ioniq5-$month.pdf") }
            saved?.let { uri ->
                Spacer(Modifier.height(10.dp))
                BigButton("Share", scheme.surfaceContainerHigh, scheme.onSurface) {
                    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(Intent.createChooser(send, "Share report")) }
                }
            }
        }
    }
}

@Composable
private fun Pair2(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        a(Modifier.weight(1f))
        b(Modifier.weight(1f))
    }
}

@Composable
private fun Figure(title: String, value: String, tint: Color, modifier: Modifier, under: @Composable () -> Unit) {
    Column(
        modifier.clip(MaterialTheme.shapes.extraLarge).background(tint.copy(alpha = 0.16f)).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineMedium, color = tint, maxLines = 1, modifier = Modifier.padding(vertical = 4.dp))
        under()
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Delta(now: Double?, before: Double?) {
    if (now == null || before == null || before == 0.0) return Note("No earlier month")
    val pct = (now - before) / before * 100
    Note(if (kotlin.math.abs(pct) < 0.5) "Same as last month" else "%s %.0f%% vs last month".format(if (pct > 0) "▲" else "▼", kotlin.math.abs(pct)))
}

@Composable
private fun Panel(title: String, side: String? = null, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (side != null) Note(side)
        }
        content()
    }
}

/** One bar cut into parts, each named underneath with its kWh. */
@Composable
private fun SplitBar(parts: List<Pair<String, Double>>) {
    val total = parts.sumOf { it.second }
    if (total <= 0) return Note("Nothing recorded this month")
    val colors = seriesColors()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape)) {
            parts.forEachIndexed { i, (_, v) -> if (v > 0) Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(colors[i % colors.size])) }
        }
        parts.forEachIndexed { i, (name, v) ->
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(colors[i % colors.size]))
                Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                Text("%.0f kWh".format(v), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The app's logo, the car, this month's service and, for the current month, the latest readings. */
internal fun reportInfo(context: Context, vm: MainViewModel, month: YearMonth): ReportInfo =
    reportInfo(context, vm.vehicle, vm.status?.let { CarStatus.from(it, vm.tempTable) }, vm.units.miles, vm.carPaint, month)

internal fun reportInfo(context: Context, v: VehicleInfo?, st: CarStatus?, miles: Boolean, paint: CarPaint, month: YearMonth): ReportInfo {
    val logo = runCatching {
        val icon = if (AppIcon.emblem(context)) R.mipmap.ic_logo_emblem else R.drawable.ic_logo_art
        val drawable = context.getDrawable(icon)!!
        Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { drawable.setBounds(0, 0, 256, 256); drawable.draw(AndroidCanvas(it)) }
    }.getOrNull()
    val photo = runCatching { BitmapFactory.decodeResource(context.resources, paint.side) }.getOrNull()
    val service = runCatching {
        ServiceStore(context).load().records
            .filter { YearMonth.from(LocalDate.ofEpochDay(it.day)) == month }
            .sortedBy { it.day }
            .map { r ->
                val work = r.jobs.mapNotNull { n -> Job.entries.find { it.name == n }?.title }.joinToString(", ").ifBlank { r.notes.ifBlank { "Other work" } }
                "${LocalDate.ofEpochDay(r.day).format(DateTimeFormatter.ofPattern("MMM d"))} · $work" +
                    (r.cost?.let { " · " + NumberFormat.getCurrencyInstance().format(it) } ?: "")
            }
    }.getOrDefault(emptyList())
    val checks = if (st == null || month != YearMonth.now()) emptyList() else buildList {
        add(Triple("Tire pressure warning", if (st.tireWarning) "Check tires" else "No warning", st.tireWarning))
        fun lamp(label: String, fault: Boolean?) { if (fault != null) add(Triple(label, if (fault) "Check" else "Working", fault)) }
        lamp("Headlights", st.headlightFault)
        lamp("Tail lights", st.tailLightFault)
        lamp("Turn signals", st.turnSignalFault)
        st.battery12v?.let { add(Triple("12V battery", "$it%", it < 60)) }
    }
    return ReportInfo(
        name = v?.nickname ?: "Your car", car = listOfNotNull(v?.year, v?.model).joinToString(" "), vin = v?.vin.orEmpty(),
        miles = miles, logo = logo, photo = photo, service = service, checks = checks, created = LocalDate.now(),
        paint = paint.swatch,
    )
}

internal fun writePdf(out: OutputStream, d: MonthDetail, info: ReportInfo) {
    val doc = PdfDocument()
    repeat(ReportPdf.PAGES) { i ->
        val page = doc.startPage(PdfDocument.PageInfo.Builder(ReportPdf.WIDTH, ReportPdf.HEIGHT, i + 1).create())
        ReportPdf.draw(page.canvas, i, d, info)
        doc.finishPage(page)
    }
    doc.writeTo(out)
    doc.close()
}

/** Finished months: each PDF can be opened or shared. */
@Composable
private fun PastReports(vm: MainViewModel, onPick: (YearMonth) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all = ReportArchive.months(vm.history, vm.chargeLog, YearMonth.now(), ZoneId.systemDefault()).take(12)
    var more by remember { mutableStateOf(false) }
    val months = if (more) all else all.take(3)
    fun use(month: YearMonth, action: String) {
        scope.launch {
            val file = withContext(Dispatchers.IO) { ReportArchive.ensure(context, month) }
            val ok = file != null && runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                val intent = if (action == Intent.ACTION_VIEW) Intent(action).setDataAndType(uri, "application/pdf")
                else Intent(action).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(if (action == Intent.ACTION_VIEW) intent else Intent.createChooser(intent, "Share report"))
            }.isSuccess
            if (!ok) Toast.makeText(context, "Couldn't open the report", Toast.LENGTH_SHORT).show()
        }
    }
    Panel("Past reports", "Saved after each month") {
        if (months.isEmpty()) Note("Your first one is saved when this month ends.")
        months.forEach { m ->
            HorizontalDivider(color = AppTheme.colors.hairline, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f).clickable { onPick(m) },
                )
                ActionPill("Open", primary = false) { use(m, Intent.ACTION_VIEW) }
                Spacer(Modifier.width(8.dp))
                ActionPill("Share", primary = false) { use(m, Intent.ACTION_SEND) }
            }
        }
        if (all.size > 3) TextButton(onClick = { more = !more }, modifier = Modifier.padding(top = 6.dp)) {
            Text(if (more) "Show fewer" else "Show all ${all.size}")
        }
    }
}
