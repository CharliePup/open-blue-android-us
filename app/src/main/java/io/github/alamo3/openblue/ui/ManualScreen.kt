package io.github.alamo3.openblue.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.alamo3.openblue.data.Block
import io.github.alamo3.openblue.data.Manual
import io.github.alamo3.openblue.data.ManualStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ManualScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ManualStore(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val loaded by produceState<Pair<Boolean, Manual?>>(false to null, version) {
        value = true to withContext(Dispatchers.IO) { store.load() }
    }
    var bookmarks by remember { mutableStateOf(store.bookmarks) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) { store.import(uri) }
            busy = false
            if (ok) version++ else Toast.makeText(context, "That isn't a manual file (.manual.zip)", Toast.LENGTH_LONG).show()
        }
    }
    ManualContent(
        manual = loaded.second,
        loading = busy || !loaded.first,
        folder = store.dir,
        bookmarks = bookmarks,
        onBookmark = { key ->
            bookmarks = if (key in bookmarks) bookmarks - key else bookmarks + key
            store.bookmarks = bookmarks
        },
        onImport = { pick.launch(arrayOf("*/*")) },
        onBack = onBack,
    )
}

/** Where a section is kept in the bookmarks: by name, so a newer manual keeps them. */
private fun Manual.key(i: Int) = sections[i].chapter + "/" + sections[i].title

@Composable
fun ManualContent(
    manual: Manual?,
    loading: Boolean,
    folder: File,
    bookmarks: Set<String>,
    onBookmark: (String) -> Unit,
    onImport: () -> Unit,
    onBack: () -> Unit,
    startAt: Int = -1,
) {
    var section by rememberSaveable { mutableStateOf(startAt) }
    var block by rememberSaveable { mutableStateOf(-1) }
    var query by rememberSaveable { mutableStateOf("") }
    var chapter by rememberSaveable { mutableStateOf<String?>(null) }

    if (manual != null && section in manual.sections.indices) {
        BackHandler { section = -1 }
        Reader(manual, section, block, folder, manual.key(section) in bookmarks,
            onBookmark = { onBookmark(manual.key(section)) },
            onGo = { section = it; block = -1 }, onBack = { section = -1 })
        return
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Owner's manual", onBack)
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            manual == null -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Add your manual", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Choose the .manual.zip file made from your car's owner's manual. It stays on this phone.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = onImport) { Text("Choose file") }
            }
            else -> {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, placeholder = { Text("Search the manual") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                // Searching 145 sections on every letter would stutter: wait for a pause.
                val hits by produceState(emptyList<io.github.alamo3.openblue.data.Hit>(), query, manual) {
                    delay(200)
                    value = withContext(Dispatchers.Default) { ManualStore.search(manual, query) }
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                    fun open(i: Int, at: Int = -1) { section = i; block = at }
                    if (query.isNotBlank()) {
                        if (hits.isEmpty()) item { Text("Nothing found yet", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        items(hits) { h ->
                            Column(Modifier.fillMaxWidth().clickable { open(h.section, h.block) }.padding(vertical = 10.dp)) {
                                Text(manual.sections[h.section].title, style = MaterialTheme.typography.titleMedium)
                                Text(h.snippet, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        val saved = manual.sections.indices.filter { manual.key(it) in bookmarks }
                        if (saved.isNotEmpty()) {
                            item { SectionTitle("Bookmarks") }
                            items(saved) { i -> SectionLink(manual.sections[i].title) { open(i) } }
                        }
                        item { SectionTitle("Chapters") }
                        manual.sections.indices.groupBy { manual.sections[it].chapter }.forEach { (name, all) ->
                            item(key = name) {
                                Surface(
                                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                ) {
                                    Column {
                                        Row(
                                            Modifier.fillMaxWidth().clickable { chapter = if (chapter == name) null else name }.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                            Icon(if (chapter == name) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                                        }
                                        if (chapter == name) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                                            all.forEach { i ->
                                                SectionLink(if (manual.sections[i].title == name) "Overview" else manual.sections[i].title) { open(i) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item { TextButton(onClick = onImport) { Text("Replace manual file") } }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLink(title: String, onClick: () -> Unit) {
    Text(title, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Reader(
    manual: Manual,
    index: Int,
    at: Int,
    folder: File,
    bookmarked: Boolean,
    onBookmark: () -> Unit,
    onGo: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val s = manual.sections[index]
    val list = rememberLazyListState()
    var zoom by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(index, at) { list.scrollToItem(if (at < 0) 0 else at + 1 + Parts.forSection(s.title).size) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(s.title, onBack) {
            IconButton(onClick = onBookmark) {
                Icon(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, contentDescription = "Bookmark")
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
            item {
                Text(
                    s.chapter + (s.printed?.let { " · page $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(Parts.forSection(s.title)) { ConsumableCard(it, added = true) }
            itemsIndexed(s.blocks) { i, b ->
                Box(if (i == at) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) else Modifier) {
                    BlockView(b, folder) { zoom = it }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    if (index > 0) TextButton(onClick = { onGo(index - 1) }, modifier = Modifier.weight(1f)) { Text("‹ ${manual.sections[index - 1].title}") }
                    if (index < manual.sections.lastIndex) TextButton(onClick = { onGo(index + 1) }, modifier = Modifier.weight(1f)) {
                        Text("${manual.sections[index + 1].title} ›")
                    }
                }
            }
        }
    }
    zoom?.let { src -> Zoomed(File(folder, src)) { zoom = null } }
}

@Composable
private fun rememberPicture(file: File): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
    }
    return picture
}

@Composable
private fun BlockView(b: Block, folder: File, onZoom: (String) -> Unit) {
    val body = MaterialTheme.typography.bodyLarge
    val words = withoutLeaders(b.x)
    when (b.t) {
        "h" -> Text(words, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
        "sub" -> Text(words, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
        "li" -> Row(Modifier.padding(vertical = 3.dp)) {
            Text("•  ", style = body)
            Text(words, style = body)
        }
        "img" -> b.src?.let { src ->
            val picture = rememberPicture(File(folder, src))
            if (picture != null) Image(
                picture, contentDescription = b.x.ifBlank { "Figure" }, contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).aspectRatio(picture.width.toFloat() / picture.height).clickable { onZoom(src) },
            )
        }
        "warning", "caution", "notice", "danger" -> {
            val app = AppTheme.colors
            val color = when (b.t) {
                "warning", "danger" -> app.alert
                "caution" -> app.heat
                else -> MaterialTheme.colorScheme.primary
            }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 8.dp).border(1.dp, color, MaterialTheme.shapes.small)
                    .background(color.copy(alpha = 0.08f), MaterialTheme.shapes.small).padding(12.dp),
            ) {
                Text(b.t.uppercase(), style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.Bold)
                b.items.forEach { BlockView(it, folder, onZoom) }
            }
        }
        else -> Text(words, style = body, modifier = Modifier.padding(vertical = 4.dp))
    }
}

/** A figure or table full screen, to pinch and drag. */
@Composable
private fun Zoomed(file: File, onClose: () -> Unit) {
    val picture = rememberPicture(file)
    var scale by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, factor, _ ->
                        scale = (scale * factor).coerceIn(1f, 6f)
                        move = if (scale == 1f) Offset.Zero else move + pan
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (picture != null) Image(
                picture, contentDescription = "Figure", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().graphicsLayer(scaleX = scale, scaleY = scale, translationX = move.x, translationY = move.y),
            )
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) { Text("Close", color = Color.White) }
        }
    }
}
