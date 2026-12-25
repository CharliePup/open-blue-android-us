package io.github.alamo3.openblue.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import io.github.alamo3.openblue.api.EvTrip
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One zip holding everything the app keeps that isn't the login: settings, charging log, history,
 * service records and invoices, photos, saved reports, drives and the imported manual.
 */
object Backup {
    private const val INDEX = "backup.json"
    private const val FILES = "files/"
    private val FOLDERS = listOf("service", "car_photos", "manual", "reports", "svm")
    private val PLAIN_PREFS = listOf("car_look", "app_icon", "manual")

    sealed interface Result {
        data object Done : Result
        data object OtherAccount : Result
        data object NotABackup : Result
    }

    private fun wanted(path: String): Boolean {
        val parts = path.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) return false
        if (parts.size == 1) return parts[0].startsWith("trips-") && parts[0].endsWith(".json")
        return parts[0] in FOLDERS && !path.endsWith(".tmp") && !path.endsWith(".part")
    }

    fun write(context: Context, out: OutputStream) {
        val store = SecureStore(context)
        val index = JsonObject(
            mapOf(
                "version" to JsonPrimitive(1),
                "account" to JsonPrimitive(store.accountKey.orEmpty()),
                "created" to JsonPrimitive(LocalDate.now().toString()),
                "settings" to encode(store.backupValues()),
            ) + PLAIN_PREFS.associate { it to encode(prefs(context, it).all.mapNotNull { (k, v) -> v?.let { k to (v as Any) } }.toMap()) },
        )
        val root = context.filesDir
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(INDEX))
            zip.write(index.toString().toByteArray())
            zip.closeEntry()
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                val path = f.relativeTo(root).invariantSeparatorsPath
                if (!wanted(path)) return@forEach
                zip.putNextEntry(ZipEntry(FILES + path))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun restore(context: Context, uri: Uri): Result {
        val tmp = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        return try {
            var index: JsonObject? = null
            ZipInputStream(context.contentResolver.openInputStream(uri)!!.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    if (e.name == INDEX) index = Json.parseToJsonElement(zip.readBytes().decodeToString()).jsonObject
                    else if (e.name.startsWith(FILES) && wanted(e.name.removePrefix(FILES))) {
                        val file = File(tmp, e.name.removePrefix(FILES))
                        file.parentFile?.mkdirs()
                        file.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
            val found = index ?: return Result.NotABackup
            val store = SecureStore(context)
            val account = found["account"]?.jsonPrimitive?.content.orEmpty()
            if (account.isNotEmpty() && account != store.accountKey) return Result.OtherAccount
            store.restoreValues(decode(found["settings"]?.jsonObject ?: return Result.NotABackup))
            PLAIN_PREFS.forEach { name -> found[name]?.jsonObject?.let { put(prefs(context, name), decode(it)) } }
            copyFiles(tmp, context.filesDir)
            Result.Done
        } catch (e: Exception) {
            android.util.Log.w("OpenBlue", "Restore failed", e)
            Result.NotABackup
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Adds the backup's files. A file already here stays, except the two lists that are merged. */
    internal fun copyFiles(from: File, to: File) {
        from.walkTopDown().filter { it.isFile }.forEach { f ->
            val path = f.relativeTo(from).invariantSeparatorsPath
            val here = File(to, path)
            when {
                !here.exists() -> { here.parentFile?.mkdirs(); f.copyTo(here) }
                path == "service/records.json" -> mergeService(here, f)
                path.startsWith("trips-") -> mergeTrips(here, f)
            }
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun mergeService(here: File, old: File) {
        val serializer = io.github.alamo3.openblue.work.ServiceData.serializer()
        val a = runCatching { json.decodeFromString(serializer, here.readText()) }.getOrNull() ?: return
        val b = runCatching { json.decodeFromString(serializer, old.readText()) }.getOrNull() ?: return
        val merged = a.copy(
            delivered = a.delivered ?: b.delivered,
            severe = a.severe || b.severe,
            records = a.records + b.records.filter { r -> a.records.none { it.id == r.id } },
            notified = (a.notified + b.notified).distinct(),
        )
        here.writeText(json.encodeToString(serializer, merged))
    }

    private fun mergeTrips(here: File, old: File) {
        val serializer = ListSerializer(EvTrip.serializer())
        val a = runCatching { json.decodeFromString(serializer, here.readText()) }.getOrNull() ?: return
        val b = runCatching { json.decodeFromString(serializer, old.readText()) }.getOrNull() ?: return
        here.writeText(json.encodeToString(serializer, (a + b).distinctBy { it.start }.sortedByDescending { it.start }))
    }

    private fun prefs(context: Context, name: String): SharedPreferences =
        context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun put(prefs: SharedPreferences, values: Map<String, Any>) {
        val edit = prefs.edit()
        for ((k, v) in values) {
            @Suppress("UNCHECKED_CAST")
            when (v) {
                is String -> edit.putString(k, v)
                is Boolean -> edit.putBoolean(k, v)
                is Int -> edit.putInt(k, v)
                is Long -> edit.putLong(k, v)
                is Float -> edit.putFloat(k, v)
                is Set<*> -> edit.putStringSet(k, v as Set<String>)
            }
        }
        edit.commit()
    }

    /** Each value with its type, since a setting read back as the wrong type would crash. */
    internal fun encode(values: Map<String, Any>): JsonObject = JsonObject(
        values.mapValues { (_, v) ->
            val (type, value) = when (v) {
                is Boolean -> "b" to JsonPrimitive(v)
                is Int -> "i" to JsonPrimitive(v)
                is Long -> "l" to JsonPrimitive(v)
                is Float -> "f" to JsonPrimitive(v)
                is Set<*> -> "set" to JsonArray(v.map { JsonPrimitive(it.toString()) })
                else -> "s" to JsonPrimitive(v.toString())
            }
            JsonArray(listOf(JsonPrimitive(type), value))
        },
    )

    internal fun decode(o: JsonObject): Map<String, Any> = o.mapValues { (_, pair) ->
        val (type, v) = pair.jsonArray
        when (type.jsonPrimitive.content) {
            "b" -> v.jsonPrimitive.content.toBoolean()
            "i" -> v.jsonPrimitive.content.toInt()
            "l" -> v.jsonPrimitive.content.toLong()
            "f" -> v.jsonPrimitive.content.toFloat()
            "set" -> v.jsonArray.map { it.jsonPrimitive.content }.toSet()
            else -> v.jsonPrimitive.content
        }
    }
}
