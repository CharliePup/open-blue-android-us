package io.github.alamo3.openblue.data

import android.content.Context
import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipInputStream

/** A piece of a manual section: a heading, paragraph, list item, picture, or a warning box. */
@Serializable
data class Block(val t: String, val x: String = "", val src: String? = null, val items: List<Block> = emptyList()) {
    /** All the words in it, for search. */
    val words: String get() = if (items.isEmpty()) x else items.joinToString(" ") { it.words }
}

@Serializable
data class Section(val chapter: String, val title: String, val printed: Int? = null, val blocks: List<Block> = emptyList())

@Serializable
data class Manual(val title: String, val sections: List<Section>)

data class Hit(val section: Int, val block: Int, val snippet: String)

/**
 * The owner's manual, imported from a pack made by tools/manual/build_pack.py. The manual is
 * Hyundai's, so it isn't part of the app: it only ever lives in this phone's private files.
 */
class ManualStore(context: Context) {
    private val app = context.applicationContext
    val dir = File(app.filesDir, "manual")
    private val prefs = app.getSharedPreferences("manual", Context.MODE_PRIVATE)

    var bookmarks: Set<String>
        get() = prefs.getStringSet("bookmarks", emptySet()).orEmpty()
        set(v) = prefs.edit().putStringSet("bookmarks", v).apply()

    fun load(): Manual? = runCatching { json.decodeFromString<Manual>(File(dir, "manual.json").readText()) }.getOrNull()

    /** Unpacks [uri] over any manual here. False if it isn't a manual pack. */
    fun import(uri: Uri): Boolean = runCatching {
        val tmp = File(app.filesDir, "manual.new").apply { deleteRecursively(); mkdirs() }
        val root = tmp.canonicalPath + File.separator
        ZipInputStream(app.contentResolver.openInputStream(uri)!!.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val out = File(tmp, e.name)
                require(out.canonicalPath.startsWith(root)) { "Path outside the manual" }
                out.parentFile?.mkdirs()
                out.outputStream().use { zip.copyTo(it) }
            }
        }
        json.decodeFromString<Manual>(File(tmp, "manual.json").readText())
        dir.deleteRecursively()
        check(tmp.renameTo(dir))
        true
    }.getOrElse { File(app.filesDir, "manual.new").deleteRecursively(); false }

    fun remove() {
        dir.deleteRecursively()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Sections and passages containing every word of [query]; title matches first. */
        fun search(manual: Manual, query: String, limit: Int = 60): List<Hit> {
            val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.isEmpty() || words.sumOf { it.length } < 2) return emptyList()
            fun has(s: String) = s.lowercase().let { low -> words.all { it in low } }
            val titles = manual.sections.mapIndexedNotNull { i, s -> if (has(s.title)) Hit(i, -1, s.chapter) else null }
            val inside = manual.sections.flatMapIndexed { i, s ->
                s.blocks.mapIndexedNotNull { j, b ->
                    val text = io.github.alamo3.openblue.ui.withoutLeaders(b.words)
                    if (!has(text)) return@mapIndexedNotNull null
                    val at = text.lowercase().indexOf(words.first())
                    val from = (at - 40).coerceAtLeast(0)
                    val to = (at + 90).coerceAtMost(text.length)
                    Hit(i, j, (if (from > 0) "…" else "") + text.substring(from, to) + if (to < text.length) "…" else "")
                }.take(3)
            }
            return (titles + inside).take(limit)
        }
    }
}
