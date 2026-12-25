package io.github.alamo3.openblue.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import io.github.alamo3.openblue.MainViewModel
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.data.ServiceStore
import io.github.alamo3.openblue.work.Due
import io.github.alamo3.openblue.work.DueState
import io.github.alamo3.openblue.work.Job
import io.github.alamo3.openblue.work.Maintenance
import io.github.alamo3.openblue.work.ServiceData
import io.github.alamo3.openblue.work.ServiceRecord
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

private const val MILES_PER_KM = 0.621371

/** The car's mileage from the last status, or the newest one recorded. */
fun odometerMiles(store: SecureStore): Int? {
    val now = store.cachedStatus
        ?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject }.getOrNull() }
        ?.let { CarStatus.from(it, emptyList()) }
    val fromStatus = now?.odometer?.let { if (now.rangeUnit == "mi") it else it * MILES_PER_KM }
    val fromHistory = store.history.lastOrNull { it.odometer != null }?.odometer
    return listOfNotNull(fromStatus, fromHistory).maxOrNull()?.toInt()
}

private val DAY = DateTimeFormatter.ofPattern("MMM d, yyyy")
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy")

@Composable
fun ServiceScreen(vm: MainViewModel, onBack: () -> Unit, open: (Route) -> Unit) {
    val context = LocalContext.current
    val store = remember { ServiceStore(context) }
    var data by remember { mutableStateOf(store.load()) }
    fun change(new: ServiceData) {
        store.save(new)
        data = new
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            val ok = runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { store.export(it) } }.isSuccess
            Toast.makeText(context, if (ok) "Records exported" else "Couldn't export", Toast.LENGTH_SHORT).show()
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val n = store.restore(uri)
            data = store.load()
            Toast.makeText(context, if (n == null) "That isn't a records export" else "$n records added", Toast.LENGTH_SHORT).show()
        }
    }
    ServiceContent(
        data = data,
        odometer = vm.odometerMiles,
        today = LocalDate.now(),
        folder = store.dir,
        attach = store::attach,
        onChange = ::change,
        onBack = onBack,
        onManual = { open(Route.Manual) },
        onParts = { open(Route.Parts) },
        onJacking = { open(Route.Jacking) },
        onExport = { export.launch("service-records-${LocalDate.now()}.zip") },
        onRestore = { restore.launch(arrayOf("*/*")) },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ServiceContent(
    data: ServiceData,
    odometer: Int?,
    today: LocalDate,
    folder: File,
    attach: (Uri) -> String?,
    onChange: (ServiceData) -> Unit,
    onBack: () -> Unit,
    onManual: () -> Unit,
    onParts: () -> Unit = {},
    onJacking: () -> Unit = {},
    onExport: () -> Unit,
    onRestore: () -> Unit,
) {
    val app = AppTheme.colors
    val due = Maintenance.due(data, odometer, today)
    /** The record being written or edited; null when the form is closed. */
    var editing by remember { mutableStateOf<ServiceRecord?>(null) }
    var pickDelivery by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    fun draft(jobs: List<Job>) = ServiceRecord(UUID.randomUUID().toString(), today.toEpochDay(), odometer ?: 0, jobs.map { it.name })

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Service", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            // Mileage and how the car is used, in one card.
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(odometer?.let { "%,d mi".format(it) } ?: "–", style = MaterialTheme.typography.displayMedium)
                Text(
                    if (odometer != null) "on the car" else "Mileage not reported yet",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(Icons.Rounded.DirectionsCar, "Normal use", !data.severe, Modifier.weight(1f)) { onChange(data.copy(severe = false)) }
                    Tile(Icons.Rounded.Warning, "Severe use", data.severe, Modifier.weight(1f)) { onChange(data.copy(severe = true)) }
                }
                if (data.severe) Text(
                    "Severe: short trips, rough, dusty or salted roads, very cold or hot traffic, hills, towing, commercial use, " +
                        "hard or stop-and-go driving. Also have front suspension ball joints checked; the manual gives no fixed interval.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
                if (data.delivered == null) {
                    Spacer(Modifier.height(14.dp))
                    BigButton("Set delivery date", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface) { pickDelivery = true }
                }
            }
            LinkRow(Icons.Rounded.MenuBook, "Owner's manual", "Chapters, search and bookmarks", Modifier.padding(top = 14.dp), onManual)
            LinkRow(Icons.Rounded.Build, "Parts and sizes", "Filters, wipers, fuses, bulbs, fluids and more", Modifier.padding(top = 10.dp), onParts)
            LinkRow(Icons.Rounded.Build, "Jacking up the car", "Where to lift it safely", Modifier.padding(top = 10.dp), onJacking)

            SectionTitle("Next due")
            due.forEach { d ->
                DueRow(d, data.severe, odometer) { editing = draft(listOf(d.job)) }
            }

            SectionTitle("Coming milestones")
            Maintenance.milestones(data, odometer, if (all) 13 else 4).forEach { m ->
                Card {
                    Text(
                        "%,d mi".format(m.miles) + (m.date?.let { " or ${it.format(MONTH)}" } ?: " or ${m.months} months"),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(m.jobs.joinToString(" · ") { it.title }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show more") }

            SectionTitle("Records")
            BigButton("Add a record", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) { editing = draft(emptyList()) }
            data.records.sortedByDescending { it.day }.forEach { r ->
                Card(onClick = { editing = r }) {
                    Text(
                        "${LocalDate.ofEpochDay(r.day).format(DAY)} · %,d mi".format(r.miles) + (r.cost?.let { " · $%.2f".format(it) } ?: ""),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val work = r.jobs.mapNotNull { n -> Job.entries.find { it.name == n }?.title }
                    Text(
                        (work + listOf(r.shop, r.notes)).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Other work" },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (r.files.isNotEmpty()) Text(
                        if (r.files.size == 1) "1 invoice attached" else "${r.files.size} invoices attached",
                        style = MaterialTheme.typography.bodySmall, color = app.charge,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionPill("Export", enabled = data.records.isNotEmpty(), primary = false, onClick = onExport)
                ActionPill("Restore", primary = false, onClick = onRestore)
            }
            Text(
                "Records live only in this app. Export after each service to keep a copy with your invoices for warranty claims.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            data.delivered?.let {
                TextButton(onClick = { pickDelivery = true }) { Text("Delivered ${LocalDate.ofEpochDay(it).format(DAY)} · change") }
            }
        }
    }

    if (pickDelivery) PickDay(data.delivered ?: today.toEpochDay(), onDismiss = { pickDelivery = false }) {
        pickDelivery = false
        onChange(data.copy(delivered = it))
    }
    editing?.let { start ->
        RecordForm(
            start = start,
            existing = data.records.any { it.id == start.id },
            jobs = Maintenance.jobs(data.severe),
            folder = folder,
            attach = attach,
            onDismiss = { editing = null },
            onSave = { r -> onChange(data.copy(records = data.records.filter { it.id != r.id } + r)); editing = null },
            onDelete = { r ->
                r.files.forEach { File(folder, it).delete() }
                onChange(data.copy(records = data.records.filter { it.id != r.id }))
                editing = null
            },
        )
    }
}

@Composable
private fun Card(onClick: (() -> Unit)? = null, tint: Color? = null, content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = tint?.copy(alpha = 0.16f)?.compositeOver(MaterialTheme.colorScheme.background) ?: MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).let { if (onClick != null) it.clickable(onClick = onClick) else it },
    ) { Column(Modifier.padding(16.dp)) { content() } }
}

@Composable
private fun DueRow(d: Due, severe: Boolean, odometer: Int?, onDone: () -> Unit) {
    val app = AppTheme.colors
    val color = when (d.state) {
        DueState.OVERDUE -> app.alert
        DueState.SOON -> app.heat
        DueState.LATER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(tint = color.takeIf { d.state != DueState.LATER }) {
        Row {
            Column(Modifier.weight(1f)) {
                Text(d.job.title, style = MaterialTheme.typography.titleMedium)
                val away = odometer?.let { d.miles - it }
                val at = "%,d mi".format(d.miles) + (d.date?.let { " or ${it.format(MONTH)}" } ?: "")
                Text(
                    when (d.state) {
                        DueState.OVERDUE -> "Due now ($at)"
                        DueState.SOON -> "Soon: $at"
                        DueState.LATER -> at + (away?.let { " · in %,d mi".format(it) } ?: "")
                    },
                    style = MaterialTheme.typography.bodyMedium, color = color,
                )
                Text(d.job.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (severe && d.job.severeNote) Text(
                    "Severe use: more often (no fixed interval given)",
                    style = MaterialTheme.typography.bodySmall, color = app.heat,
                )
                d.last?.let {
                    Text(
                        "Last done ${LocalDate.ofEpochDay(it.day).format(DAY)} at %,d mi".format(it.miles),
                        style = MaterialTheme.typography.bodySmall, color = app.charge,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        ActionPill("Mark done", primary = false, onClick = onDone)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDay(day: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = day * 86_400_000L)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()) } ?: onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordForm(
    start: ServiceRecord,
    existing: Boolean,
    jobs: List<Job>,
    folder: File,
    attach: (Uri) -> String?,
    onDismiss: () -> Unit,
    onSave: (ServiceRecord) -> Unit,
    onDelete: (ServiceRecord) -> Unit,
) {
    val context = LocalContext.current
    var day by rememberSaveable(start.id) { mutableStateOf(start.day) }
    var miles by rememberSaveable(start.id) { mutableStateOf(if (start.miles > 0) start.miles.toString() else "") }
    var cost by rememberSaveable(start.id) { mutableStateOf(start.cost?.toString().orEmpty()) }
    var shop by rememberSaveable(start.id) { mutableStateOf(start.shop) }
    var notes by rememberSaveable(start.id) { mutableStateOf(start.notes) }
    var done by rememberSaveable(start.id) { mutableStateOf(ArrayList(start.jobs)) }
    var files by rememberSaveable(start.id) { mutableStateOf(ArrayList(start.files)) }
    var picking by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }

    fun add(uris: List<Uri>) {
        val names = uris.mapNotNull(attach)
        if (names.size < uris.size) Toast.makeText(context, "Couldn't read a file", Toast.LENGTH_SHORT).show()
        files = ArrayList(files + names)
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { add(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val name = photo ?: return@rememberLauncherForActivityResult
        if (taken) files = ArrayList(files + name) else File(folder, name).delete()
        photo = null
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (existing) "Service record" else "Mark as done", style = MaterialTheme.typography.titleLarge)
                OutlinedButton(onClick = { picking = true }) { Text(LocalDate.ofEpochDay(day).format(DAY)) }
                OutlinedTextField(miles, { miles = it.filter(Char::isDigit).take(7) }, label = { Text("Mileage") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                jobs.forEach { j ->
                    fun flip() { done = ArrayList(if (j.name in done) done - j.name else done + j.name) }
                    Row(Modifier.fillMaxWidth().clickable { flip() }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = j.name in done, onCheckedChange = { flip() })
                        Text(j.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                OutlinedTextField(cost, { cost = it.filter { c -> c.isDigit() || c == '.' }.take(9) }, label = { Text("Cost ($)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(shop, { shop = it }, label = { Text("Shop or dealer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())

                Text("Invoices", style = MaterialTheme.typography.titleSmall)
                files.forEach { name ->
                    Attachment(File(folder, name), onRemove = { files = ArrayList(files - name) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { choose.launch(arrayOf("image/*", "application/pdf")) }) {
                        Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp)); Text(" File")
                    }
                    OutlinedButton(onClick = {
                        val name = "invoice-${UUID.randomUUID().toString().take(8)}.jpg"
                        photo = name
                        runCatching { camera.launch(shared(context, File(folder, name))) }
                            .onFailure { Toast.makeText(context, "No camera app", Toast.LENGTH_SHORT).show() }
                    }) { Text("Take photo") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (existing) TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = AppTheme.colors.alert) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(
                        enabled = miles.isNotEmpty(),
                        onClick = {
                            // Invoices taken off the record are deleted only now that it's saved.
                            start.files.filter { it !in files }.forEach { File(folder, it).delete() }
                            onSave(ServiceRecord(start.id, day, miles.toInt(), done.toList(), cost.toDoubleOrNull(), shop.trim(), notes.trim(), files.toList()))
                        },
                    ) { Text("Save") }
                }
            }
        }
    }
    if (picking) PickDay(day, onDismiss = { picking = false }) { day = it; picking = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this record?") },
        text = { Text("Its attached invoices are deleted too. This can't be undone.") },
        confirmButton = { TextButton(onClick = { onDelete(start) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
    )
}

private fun shared(context: android.content.Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/** An attached invoice: a thumbnail for pictures; tap to open it in the phone's viewer. */
@Composable
private fun Attachment(file: File, onRemove: () -> Unit) {
    val context = LocalContext.current
    val pdf = file.extension == "pdf"
    val thumb = remember(file.path) {
        if (pdf) null else BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 8 })?.asImageBitmap()
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.small).clickable {
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(shared(context, file), if (pdf) "application/pdf" else "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { context.startActivity(view) }.onFailure { Toast.makeText(context, "No app can open this", Toast.LENGTH_SHORT).show() }
        }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (thumb != null) Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp))
        else Icon(Icons.Rounded.AttachFile, contentDescription = null)
        Text(if (pdf) "  PDF invoice" else "  Photo", Modifier.weight(1f))
        IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, contentDescription = "Remove") }
    }
}
