package com.coreywarren.dashbuddy

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** One line of a playlist: where the song is (relative to the music folder) and its fingerprint. */
data class PlEntry(val path: String, val fp: String, val title: String)

/** [id] is the playlist file's address. */
data class Playlist(val id: String, val name: String, val entries: List<PlEntry>)

/**
 * Playlists are .m3u8 files in a "Playlists" folder inside your music folder, so other players can read them.
 * Each song also carries its fingerprint, so playlists keep working after songs are renamed or moved.
 */
object Playlists {
    const val DIR = "Playlists"
    private const val FP = "#DASHBUDDY-FP:"
    var list by mutableStateOf<List<Playlist>>(emptyList())
        private set
    private val io = Mutex()

    private fun rootId(): String? = Library.treeUri?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }

    /** A song's path inside the music folder, or its full address if it's linked from elsewhere. */
    fun pathOf(t: Track): String {
        val root = rootId() ?: return t.uri
        val doc = runCatching { DocumentsContract.getDocumentId(Uri.parse(t.uri)) }.getOrNull() ?: return t.uri
        val prefix = if (root.endsWith(":")) root else "$root/"
        return if (doc.startsWith(prefix)) doc.removePrefix(prefix) else t.uri
    }

    /** The songs in a playlist, matched by path first, then by fingerprint. Missing songs are left out. */
    fun tracksOf(p: Playlist, tracks: List<Track>): List<Track> {
        val byPath = HashMap<String, Track>(tracks.size * 2)
        val byFp = HashMap<String, Track>(tracks.size * 2)
        tracks.forEach { t -> byPath[pathOf(t)] = t; if (t.fp.isNotEmpty()) byFp.putIfAbsent(t.fp, t) }
        return p.entries.mapNotNull { e -> byPath[e.path] ?: e.fp.takeIf { it.isNotEmpty() }?.let { byFp[it] } }
    }

    private fun dirId(ctx: Context, create: Boolean): String? {
        val tree = Library.treeUri ?: return null
        val root = rootId() ?: return null
        val cr = ctx.contentResolver
        cr.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, root),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == DIR && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) return c.getString(0)
            }
        }
        if (!create) return null
        return DocumentsContract.createDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, root), DocumentsContract.Document.MIME_TYPE_DIR, DIR)
            ?.let { DocumentsContract.getDocumentId(it) }
    }

    private fun parse(id: String, fileName: String, text: String): Playlist {
        var name = fileName.substringBeforeLast('.')
        val out = ArrayList<PlEntry>()
        var fp = ""; var title = ""
        text.lineSequence().map { it.trim().removePrefix("\uFEFF") }.forEach { l ->
            when {
                l.startsWith("#PLAYLIST:") -> name = l.removePrefix("#PLAYLIST:").trim().ifBlank { name }
                l.startsWith(FP) -> fp = l.removePrefix(FP).trim()
                l.startsWith("#EXTINF:") -> title = l.substringAfter(',', "").trim()
                l.isEmpty() || l.startsWith("#") -> {}
                else -> {
                    val path = if (l.startsWith("content://")) l else l.replace('\\', '/').removePrefix("../")
                    out += PlEntry(path, fp, title); fp = ""; title = ""
                }
            }
        }
        return Playlist(id, name, out)
    }

    private fun render(p: Playlist): String = buildString {
        append("#EXTM3U\n#PLAYLIST:").append(p.name).append('\n')
        p.entries.forEach { e ->
            if (e.title.isNotBlank()) append("#EXTINF:-1,").append(e.title).append('\n')
            if (e.fp.isNotBlank()) append(FP).append(e.fp).append('\n')
            append(if (e.path.startsWith("content://")) e.path else "../" + e.path).append('\n')
        }
    }

    private fun write(ctx: Context, p: Playlist) {
        ctx.contentResolver.openOutputStream(Uri.parse(p.id), "wt")?.use { it.write(render(p).toByteArray()) }
    }

    private fun entryOf(t: Track) = PlEntry(pathOf(t), t.fp, listOf(t.shownArtist, t.title).joinToString(" - "))

    private fun safe(name: String) = name.replace(Regex("""[/\\:*?"<>|]"""), " ").replace(Regex("""\s+"""), " ").trim().take(80).ifBlank { "Playlist" }

    /** Reads every playlist. Paths of renamed or moved songs are fixed in the files. */
    suspend fun load(ctx: Context) = io.withLock {
        val tree = Library.treeUri ?: run { list = emptyList(); return@withLock }
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val dir = dirId(ctx, create = false) ?: return@runCatching emptyList<Playlist>()
                val found = ArrayList<Playlist>()
                ctx.contentResolver.query(
                    DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir),
                    arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null, null, null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val n = c.getString(1) ?: continue
                        if (!n.lowercase().endsWith(".m3u8") && !n.lowercase().endsWith(".m3u")) continue
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                        val text = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull() ?: continue
                        found += parse(uri.toString(), n, text)
                    }
                }
                // Fix paths for songs found by fingerprint, and fill in fingerprints that are missing.
                val tracks = Library.rawTracks
                val byPath = tracks.associateBy { pathOf(it) }
                val byFp = tracks.filter { it.fp.isNotEmpty() }.associateBy { it.fp }
                found.map { p ->
                    var changed = false
                    val fixed = p.entries.map { e ->
                        val t = byPath[e.path] ?: byFp[e.fp]
                        if (t != null && (pathOf(t) != e.path || e.fp != t.fp)) { changed = true; e.copy(path = pathOf(t), fp = t.fp) } else e
                    }
                    val np = p.copy(entries = fixed)
                    if (changed && tracks.isNotEmpty()) runCatching { write(ctx, np) }
                    np
                }.sortedBy { it.name.lowercase() }
            }.getOrDefault(emptyList())
        }
        list = loaded
    }

    /** Changes a playlist and saves it. Returns false if it wasn't found or couldn't be saved. */
    private suspend fun change(ctx: Context, id: String, edit: (Playlist) -> Playlist): Boolean = io.withLock {
        val p = list.firstOrNull { it.id == id } ?: return@withLock false
        val np = edit(p)
        list = list.map { if (it.id == id) np else it }
        withContext(Dispatchers.IO) { runCatching { write(ctx, np) }.isSuccess }
    }

    suspend fun create(ctx: Context, name: String, tracks: List<Track>): Playlist? = io.withLock {
        val tree = Library.treeUri ?: return@withLock null
        val made = withContext(Dispatchers.IO) {
            runCatching {
                val dir = dirId(ctx, create = true) ?: return@runCatching null
                var file = safe(name) + ".m3u8"
                var n = 2
                val taken = list.map { Uri.parse(it.id).lastPathSegment?.substringAfterLast('/')?.lowercase() }.toSet()
                while (file.lowercase() in taken) { file = safe(name) + " $n.m3u8"; n++ }
                val uri = DocumentsContract.createDocument(
                    ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, dir), "application/octet-stream", file,
                ) ?: return@runCatching null
                val p = Playlist(uri.toString(), name.trim(), tracks.map { entryOf(it) })
                write(ctx, p)
                p
            }.getOrNull()
        }
        if (made != null) list = (list + made).sortedBy { it.name.lowercase() }
        made
    }

    /** Adds the songs that aren't in the playlist yet. Returns (added, already there), or null if it failed. */
    suspend fun add(ctx: Context, id: String, tracks: List<Track>): Pair<Int, Int>? {
        var result: Pair<Int, Int>? = null
        val ok = runCatching {
            change(ctx, id) { p ->
                val have = p.entries.map { it.fp }.filter { it.isNotBlank() }.toSet() + p.entries.map { it.path }.toSet()
                val fresh = tracks.distinctBy { it.uri }.filter { t -> t.fp !in have && pathOf(t) !in have }
                result = fresh.size to (tracks.distinctBy { it.uri }.size - fresh.size)
                p.copy(entries = p.entries + fresh.map { t -> entryOf(t) })
            }
        }.getOrDefault(false)
        return if (ok) result else null
    }

    suspend fun removeAt(ctx: Context, id: String, index: Int) = change(ctx, id) {
        it.copy(entries = it.entries.filterIndexed { i, _ -> i != index })
    }

    suspend fun move(ctx: Context, id: String, from: Int, to: Int) = change(ctx, id) {
        val l = it.entries.toMutableList()
        if (from !in l.indices || to !in l.indices) return@change it
        l.add(to, l.removeAt(from))
        it.copy(entries = l)
    }

    suspend fun rename(ctx: Context, id: String, name: String) = io.withLock {
        val p = list.firstOrNull { it.id == id } ?: return@withLock
        val np = withContext(Dispatchers.IO) {
            val newUri = runCatching { DocumentsContract.renameDocument(ctx.contentResolver, Uri.parse(id), safe(name) + ".m3u8") }.getOrNull()
            val r = p.copy(id = newUri?.toString() ?: id, name = name.trim())
            runCatching { write(ctx, r) }
            r
        }
        if (LibNav.playlist == id) LibNav.playlist = np.id
        list = list.map { if (it.id == id) np else it }.sortedBy { it.name.lowercase() }
    }

    suspend fun delete(ctx: Context, id: String) = io.withLock {
        withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, Uri.parse(id)) } }
        if (LibNav.playlist == id) LibNav.playlist = null
        list = list.filter { it.id != id }
    }
}

/** Long-press menu on a playlist. */
@Composable
fun PlaylistMenu(p: Playlist, c: MediaController?, onDismiss: () -> Unit, onOpenNow: () -> Unit, showOpen: Boolean = true) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var addTo by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val tracks = remember(p, Library.tracks) { Playlists.tracksOf(p, Library.tracks) }
    when {
        addTo -> { AddToPlaylistDialog(tracks, onDismiss = { addTo = false; onDismiss() }); return }
        renaming -> {
            NameDialog("Rename playlist", p.name, "Rename", onDismiss = { renaming = false; onDismiss() }) { n ->
                scope.launch { Playlists.rename(ctx, p.id, n) }; renaming = false; onDismiss()
            }
            return
        }
        deleting -> {
            ConfirmDialog("Delete the playlist ${p.name}?", "The songs stay in your library.", "Delete", onDismiss = { deleting = false; onDismiss() }) {
                scope.launch { Playlists.delete(ctx, p.id) }
            }
            return
        }
    }
    val items = buildList {
        if (showOpen) add(MenuItem("Open playlist", Icons.Filled.PlayArrow) { LibNav.showPlaylist(p.id) })
        if (tracks.isNotEmpty()) addAll(listActions(c, tracks, { addTo = true }, onOpenNow))
        add(MenuItem("Rename", Icons.Filled.Edit) { renaming = true })
        add(MenuItem("Delete playlist", Icons.Filled.Delete, Pal.RedInk) { deleting = true })
    }
    ActionMenu(p.name, "${tracks.size} songs", { if (!addTo && !renaming && !deleting) onDismiss() }, items)
}

/** A playlist's songs: drag the handle to reorder, swipe to remove, hold for more. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetail(p: Playlist, c: MediaController?, onOpenNow: () -> Unit, onFixCredits: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tracks = Library.tracks
    // Index in the playlist for each song shown (missing songs are skipped).
    val rows = remember(p, tracks) {
        val byPath = tracks.associateBy { Playlists.pathOf(it) }
        val byFp = tracks.filter { it.fp.isNotEmpty() }.associateBy { it.fp }
        p.entries.mapIndexedNotNull { i, e -> (byPath[e.path] ?: byFp[e.fp])?.let { i to it } }
    }
    val playable = rows.map { it.second }
    var menuRow by remember { mutableStateOf(-1) }
    var listMenu by remember { mutableStateOf(false) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableFloatStateOf(1f) }

    if (listMenu) PlaylistMenu(p, c, onDismiss = { listMenu = false }, onOpenNow = onOpenNow, showOpen = false)
    rows.getOrNull(menuRow)?.let { (entryIndex, t) ->
        SongMenu(
            t, c, onDismiss = { menuRow = -1 }, onFixCredits = { onFixCredits(t.uri) },
            extra = listOf(MenuItem("Remove from this playlist", Icons.Filled.PlaylistRemove, Pal.RedInk) {
                scope.launch { Playlists.removeAt(ctx, p.id, entryIndex) }
            }),
        )
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            // Hold the name for rename, delete and the rest.
            Box(Modifier.pointerInput(p.id) { detectTapGestures(onLongPress = { listMenu = true }) }) {
                Cond(p.name, 30.sp, color = Pal.Ink, maxLines = 2)
            }
            val missing = p.entries.size - rows.size
            Body("${rows.size} songs" + if (missing > 0) " · $missing not found" else "", 15.sp, color = Pal.Violet)
            Spacer(Modifier.height(10.dp))
            if (playable.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DButton({ Library.play(c, playable, 0); onOpenNow() }, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                    Ic(Icons.Filled.PlayArrow, 26.dp); Cond("Play", 20.sp)
                }
                DButton({ Library.play(c, playable, playable.indices.random(), shuffle = true); onOpenNow() }, Modifier.weight(1f)) {
                    Ic(Icons.Filled.Shuffle, 24.dp); Cond("Shuffle", 20.sp)
                }
            }
            if (p.entries.isEmpty()) Body("Empty. Hold any song, album or artist and choose Add to playlist.", 16.sp, Modifier.padding(top = 8.dp), maxLines = 3)
            Spacer(Modifier.height(12.dp))
        }
        itemsIndexed(rows, key = { i, r -> "${p.id}#${r.first}#${r.second.uri}#$i" }) { i, (entryIndex, t) ->
            val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
                if (v != SwipeToDismissBoxValue.Settled) { scope.launch { Playlists.removeAt(ctx, p.id, entryIndex) }; true } else false
            })
            val dragging = dragIndex == i
            Box(
                Modifier
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                    .onSizeChanged { if (it.height > 0) rowPx = it.height.toFloat() }
            ) {
                SwipeToDismissBox(
                    dismiss,
                    backgroundContent = {
                        Row(
                            Modifier.fillMaxSize().padding(bottom = 8.dp).background(Pal.Red).padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Icon(Icons.Filled.Delete, null, tint = Pal.White)
                            Icon(Icons.Filled.Delete, null, tint = Pal.White)
                        }
                    },
                ) {
                    StripeRow(
                        if (dragging) Pal.Amber else Pal.Violet, t.title, t.shownArtist,
                        onClick = { Library.play(c, playable, i); onOpenNow() },
                        onLongClick = { menuRow = i },
                        leading = { Thumb(t, 48.dp) },
                        trailing = {
                            Box(
                                Modifier.size(52.dp).pointerInput(i, rows) {
                                    detectDragGestures(
                                        onDragStart = { dragIndex = i; dragOffset = 0f },
                                        onDrag = { ch, amount -> ch.consume(); dragOffset += amount.y },
                                        onDragEnd = {
                                            val to = (i + (dragOffset / rowPx).roundToInt()).coerceIn(0, rows.size - 1)
                                            if (to != i) scope.launch { Playlists.move(ctx, p.id, entryIndex, rows[to].first) }
                                            dragIndex = -1; dragOffset = 0f
                                        },
                                        onDragCancel = { dragIndex = -1; dragOffset = 0f },
                                    )
                                },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.DragHandle, "Drag to reorder", Modifier.size(28.dp), tint = Pal.Dim) }
                        },
                    )
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
