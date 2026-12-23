package io.github.alamo3.openblue.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.alamo3.openblue.work.Job
import io.github.alamo3.openblue.work.ServiceData
import kotlinx.serialization.json.Json
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Service records and their invoices, in the app's private files. */
class ServiceStore(context: Context) {
    private val app = context.applicationContext
    val dir = File(app.filesDir, "service").apply { mkdirs() }
    private val file = File(dir, "records.json")

    fun load(): ServiceData =
        if (file.exists()) runCatching { json.decodeFromString<ServiceData>(file.readText()) }.getOrElse { ServiceData() } else ServiceData()

    fun save(data: ServiceData) {
        val tmp = File(dir, "records.tmp")
        tmp.writeText(json.encodeToString(ServiceData.serializer(), data))
        tmp.renameTo(file)
    }

    /** Copies a picked photo or PDF in; returns its name here, or null if it can't be read. */
    fun attach(uri: Uri): String? = runCatching {
        val shown = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        val ext = shown?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 1..5 }
            ?: if (app.contentResolver.getType(uri) == "application/pdf") "pdf" else "jpg"
        val name = "invoice-${UUID.randomUUID().toString().take(8)}.$ext"
        app.contentResolver.openInputStream(uri)!!.use { src -> File(dir, name).outputStream().use { src.copyTo(it) } }
        name
    }.getOrNull()

    /** Everything as one zip: a readable table, the invoices, and the data to restore from. */
    fun export(out: OutputStream) {
        val data = load()
        fun cell(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val csv = buildString {
            appendLine("Date,Miles,Work done,Cost,Shop,Notes,Invoices")
            data.records.sortedBy { it.day }.forEach { r ->
                val work = r.jobs.mapNotNull { n -> Job.entries.find { it.name == n }?.title }.joinToString("; ")
                appendLine(
                    listOf(
                        LocalDate.ofEpochDay(r.day).toString(), r.miles.toString(), cell(work), r.cost?.toString().orEmpty(),
                        cell(r.shop), cell(r.notes), cell(r.files.joinToString("; ")),
                    ).joinToString(","),
                )
            }
        }
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            put("service-records.csv", csv.toByteArray())
            put("records.json", json.encodeToString(ServiceData.serializer(), data).toByteArray())
            data.records.flatMap { it.files }.forEach { n -> File(dir, n).takeIf { it.exists() }?.let { put(n, it.readBytes()) } }
        }
    }

    /** Adds the records of an export to the ones here. Returns how many were new, or null if it isn't an export. */
    fun restore(uri: Uri): Int? = runCatching {
        var found: ServiceData? = null
        ZipInputStream(app.contentResolver.openInputStream(uri)!!).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = File(e.name).name // never outside the folder
                if (name == "records.json") found = json.decodeFromString<ServiceData>(zip.readBytes().decodeToString())
                else if (name.startsWith("invoice-")) File(dir, name).outputStream().use { zip.copyTo(it) }
            }
        }
        val from = found ?: return null
        val now = load()
        val fresh = from.records.filter { r -> now.records.none { it.id == r.id } }
        save(now.copy(records = now.records + fresh, delivered = now.delivered ?: from.delivered))
        fresh.size
    }.getOrNull()

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
