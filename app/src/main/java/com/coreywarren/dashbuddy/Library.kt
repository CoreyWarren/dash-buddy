package com.coreywarren.dashbuddy

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Track(
    val uri: String,
    val name: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNo: Int,
    val disc: Int,
    val year: String,
    val durationMs: Long,
    val modified: Long,
    val size: Long,
    /** A fingerprint of the audio itself, so a song is recognised after it's renamed or moved. */
    val fp: String = "",
) {
    val shownArtist: String get() = artist.ifBlank { albumArtist.ifBlank { "Unknown artist" } }
    val groupArtist: String get() = albumArtist.ifBlank { artist.ifBlank { "Unknown artist" } }
    /** Each artist on its own: "Sheena Ringo, Neko Saito" counts for both. */
    val artistNames: List<String> get() = splitArtists(groupArtist)
    val shownAlbum: String get() = album.ifBlank { "Unknown album" }
    val albumKey: String get() = "$groupArtist|$shownAlbum"
    /** Same key Now Playing uses for artwork you add: per album, or per song if the album is unknown. */
    val artKey: String get() = if (album.isNotBlank()) "$groupArtist|$album" else uri

    fun toJson(): JSONObject = JSONObject()
        .put("uri", uri).put("name", name).put("title", title).put("artist", artist)
        .put("album", album).put("albumArtist", albumArtist).put("trackNo", trackNo)
        .put("disc", disc).put("year", year).put("durationMs", durationMs)
        .put("modified", modified).put("size", size).put("fp", fp)

    fun toItem(): MediaItem = MediaItem.Builder()
        .setMediaId(uri)
        .setUri(Uri.parse(uri))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(shownArtist)
                .setAlbumTitle(shownAlbum)
                .setAlbumArtist(groupArtist)
                .setTrackNumber(trackNo)
                .build()
        )
        .build()

    companion object {
        fun fromJson(o: JSONObject) = Track(
            o.getString("uri"), o.optString("name"), o.optString("title"), o.optString("artist"),
            o.optString("album"), o.optString("albumArtist"), o.optInt("trackNo"), o.optInt("disc"),
            o.optString("year"), o.optLong("durationMs"), o.optLong("modified"), o.optLong("size"), o.optString("fp"),
        )
    }
}

/** How songs get into the library. */
enum class AddMode(val label: String, val help: String) {
    Copy("Copy", "Copies the songs into your Dash Buddy folder. The originals stay where they are."),
    Move("Move", "Copies the songs into your Dash Buddy folder, then deletes the originals."),
    Link("Link", "Leaves the songs where they are and adds them to your library from there."),
}

data class Album(val key: String, val title: String, val artist: String, val year: String, val tracks: List<Track>)

/** The music library: one folder you pick, read with its tags, cached on the phone. */
object Library {
    var treeUri by mutableStateOf<Uri?>(null)
        private set
    /** Songs with your own credits applied. */
    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set
    /** Songs exactly as read from the files. */
    var rawTracks by mutableStateOf<List<Track>>(emptyList())
        private set
    /** Suggested names you chose to hide. */
    var ignoredNames by mutableStateOf<Set<String>>(emptySet())
        private set
    var scanning by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set

    var addMode by mutableStateOf(AddMode.Copy)
        private set
    var importing by mutableStateOf(false)
        private set
    var importStatus by mutableStateOf("")
        private set

    /** Songs and folders added with "Link": read from where they are. */
    private var linkedFiles: List<String> = emptyList()
    private var linkedTrees: List<String> = emptyList()

    private var cacheFile: File? = null
    private var lastScan = 0L

    private val audioExt = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "oga", "opus", "mka", "aif", "aiff")

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "library.json")
        cacheFile = f
        val p = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
        treeUri = p.getString("tree", null)?.let(Uri::parse)
        addMode = runCatching { AddMode.valueOf(p.getString("addMode", "Copy")!!) }.getOrDefault(AddMode.Copy)
        linkedFiles = readList(p.getString("linkedFiles", null))
        linkedTrees = readList(p.getString("linkedTrees", null))
        ignoredNames = readList(p.getString("ignoredNames", null)).toSet()
        if (f.exists()) runCatching {
            val arr = JSONArray(f.readText())
            rawTracks = (0 until arr.length()).map { Track.fromJson(arr.getJSONObject(it)) }.filter { isSong(it) }
            refreshCredits()
            status = "${tracks.size} tracks"
        }
    }

    fun setTree(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putString("tree", uri.toString()).apply()
        treeUri = uri
        lastScan = 0L
    }

    private fun readList(json: String?): List<String> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    private fun saveLinks(ctx: Context) {
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit()
            .putString("linkedFiles", JSONArray(linkedFiles).toString())
            .putString("linkedTrees", JSONArray(linkedTrees).toString())
            .apply()
    }

    fun refreshCredits() {
        tracks = rawTracks.map { t ->
            val c = Credits.get(t.uri) ?: return@map t
            t.copy(
                title = c.title.ifBlank { t.title },
                artist = c.artist,
                album = c.album,
                albumArtist = if (c.artist.isNotBlank()) "" else t.albumArtist,
            )
        }
    }

    fun needsCredits(t: Track) = t.artist.isBlank() && t.albumArtist.isBlank()

    /** A song added as a link to a single file elsewhere (removing it just drops the link). */
    fun isLinkedFile(t: Track) = t.uri in linkedFiles

    /**
     * Takes a song out of the library. A song in your music folder (or a linked folder) is deleted
     * from the phone; a linked single file is only unlinked and stays where it is.
     * Returns true if it worked.
     */
    suspend fun remove(ctx: Context, t: Track): Boolean = withContext(Dispatchers.IO) {
        val ok = if (t.uri in linkedFiles) {
            linkedFiles = linkedFiles - t.uri
            withContext(Dispatchers.Main) { saveLinks(ctx) }
            true
        } else runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, Uri.parse(t.uri)) }.getOrDefault(false)
        if (ok) withContext(Dispatchers.Main) {
            rawTracks = rawTracks.filter { it.uri != t.uri }
            refreshCredits()
            Credits.set(t.uri, null)
            DebugLog.log("lib", "removed ${t.title} (${if (t.uri in linkedFiles) "unlinked" else "deleted"})")
        }
        ok
    }

    fun rawOf(uri: String): Track? = rawTracks.firstOrNull { it.uri == uri }

    fun ignoreName(ctx: Context, name: String) {
        ignoredNames = ignoredNames + name.lowercase()
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit()
            .putString("ignoredNames", JSONArray(ignoredNames.toList()).toString()).apply()
    }

    fun unignoreName(ctx: Context, name: String) {
        ignoredNames = ignoredNames - name.lowercase()
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit()
            .putString("ignoredNames", JSONArray(ignoredNames.toList()).toString()).apply()
    }

    /** Artist names already in the library, used to recognise them in messy titles. */
    fun knownArtists(): List<String> =
        tracks.flatMap { it.artistNames }.filter { it != "Unknown artist" }.distinct()

    fun setAddMode(ctx: Context, m: AddMode) {
        addMode = m
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putString("addMode", m.name).apply()
    }

    fun folderName(): String {
        val u = treeUri ?: return ""
        return runCatching { DocumentsContract.getTreeDocumentId(u).substringAfterLast(':').ifEmpty { "Phone storage" } }
            .getOrDefault("Music folder")
    }

    /** Rescans if the last scan was more than a minute ago (or [force]). */
    suspend fun scan(ctx: Context, force: Boolean = false) {
        val tree = treeUri ?: return
        if (scanning) return
        if (!force && SystemClock.elapsedRealtime() - lastScan < 60_000 && lastScan != 0L) return
        scanning = true
        status = if (tracks.isEmpty()) "Reading your music folder…" else "${tracks.size} tracks · checking for changes…"
        try {
            val old = rawTracks.associateBy { it.uri }
            val result = withContext(Dispatchers.IO) {
                val raws = ArrayList<Raw>()
                walk(ctx, tree, DocumentsContract.getTreeDocumentId(tree), raws, 0)
                for (t in linkedTrees) runCatching {
                    val u = Uri.parse(t)
                    walk(ctx, u, DocumentsContract.getTreeDocumentId(u), raws, 0)
                }
                for (f in linkedFiles) rawForFile(ctx, Uri.parse(f))?.let { raws += it }
                raws.distinctBy { it.uri.toString() }.map { r ->
                    val o = old[r.uri.toString()]
                    if (o != null && o.modified == r.modified && o.size == r.size && o.fp.isNotEmpty()) o else read(ctx, r)
                }
            }
            // Songs that were renamed or moved: carry their loops, credits, play counts and artwork over.
            val newUris = result.map { it.uri }.toHashSet()
            val gone = rawTracks.filter { it.uri !in newUris && it.fp.isNotEmpty() }.groupBy { it.fp }
            if (gone.isNotEmpty()) {
                val oldUris = rawTracks.map { it.uri }.toHashSet()
                result.filter { it.uri !in oldUris && it.fp.isNotEmpty() }.forEach { t ->
                    gone[t.fp]?.firstOrNull()?.let { old -> rekey(ctx, old.uri, t.uri) }
                }
            }
            rawTracks = result.filter { isSong(it) }
            refreshCredits()
            lastScan = SystemClock.elapsedRealtime()
            status = "${result.size} tracks"
            withContext(Dispatchers.IO) {
                runCatching { cacheFile?.writeText(JSONArray(result.map { it.toJson() }).toString()) }
            }
        } catch (e: Exception) {
            status = "Couldn't read the folder. Pick it again with the folder button."
        } finally {
            scanning = false
        }
    }

    private class Raw(val uri: Uri, val name: String, val modified: Long, val size: Long)

    /** Playlist files are labelled as audio by Android but aren't songs; the player can't open them. */
    private val notSongs = setOf("m3u", "m3u8", "pls", "cue", "xspf", "wpl", "lrc")
    private fun isPlaylistFile(name: String, mime: String) =
        name.substringAfterLast('.', "").lowercase() in notSongs || mime.contains("mpegurl") || mime.contains("scpls")
    private fun isAudio(name: String, mime: String) =
        !isPlaylistFile(name, mime) &&
            (mime.startsWith("audio/") || mime == "application/ogg" || name.substringAfterLast('.', "").lowercase() in audioExt)
    /** Also drops playlist files that an older version put in the library cache. */
    fun isSong(t: Track) = !isPlaylistFile(t.name, "")

    private fun rawForFile(ctx: Context, uri: Uri): Raw? = runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sz = c.getColumnIndex(OpenableColumns.SIZE)
            val lm = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            Raw(
                uri,
                if (n >= 0) c.getString(n) ?: "" else "",
                if (lm >= 0 && !c.isNull(lm)) c.getLong(lm) else 0L,
                if (sz >= 0 && !c.isNull(sz)) c.getLong(sz) else 0L,
            )
        }
    }.getOrNull()

    private class Child(val docId: String, val name: String, val size: Long, val isDir: Boolean)

    private fun children(ctx: Context, tree: Uri, docId: String): List<Child> {
        val out = ArrayList<Child>()
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Child(
                    c.getString(0) ?: continue, c.getString(1) ?: "",
                    if (c.isNull(2)) 0L else c.getLong(2),
                    c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        }
        return out
    }

    /** Copies one file into a folder. Returns false (and removes any partial copy) on failure. */
    private fun copyInto(ctx: Context, parentDoc: Uri, src: Uri, name: String): Boolean {
        val cr = ctx.contentResolver
        // "application/octet-stream" keeps the file name exactly as it is.
        val dest = runCatching { DocumentsContract.createDocument(cr, parentDoc, "application/octet-stream", name) }.getOrNull()
            ?: return false
        return try {
            val input = cr.openInputStream(src) ?: throw IllegalStateException("no input")
            input.use { i ->
                val output = cr.openOutputStream(dest) ?: throw IllegalStateException("no output")
                output.use { o -> i.copyTo(o, 256 * 1024) }
            }
            true
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(cr, dest) }
            false
        }
    }

    private suspend fun say(text: String) = withContext(Dispatchers.Main) { importStatus = text }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

    /** Saves a downloaded file into a folder (created if needed) inside the music folder. Returns its address. */
    fun addDownloaded(ctx: Context, file: File, folder: String): Uri? {
        val tree = treeUri ?: return null
        return runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val subId = children(ctx, tree, rootId).firstOrNull { it.isDir && it.name == folder }?.docId
                ?: DocumentsContract.createDocument(
                    ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
                    DocumentsContract.Document.MIME_TYPE_DIR, folder,
                )?.let { DocumentsContract.getDocumentId(it) }
                ?: return null
            children(ctx, tree, subId).firstOrNull { !it.isDir && it.name == file.name && it.size == file.length() }?.let {
                return DocumentsContract.buildDocumentUriUsingTree(tree, it.docId)
            }
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, subId)
            if (!copyInto(ctx, parent, Uri.fromFile(file), file.name)) return null
            children(ctx, tree, subId).firstOrNull { !it.isDir && it.name == file.name }?.let {
                DocumentsContract.buildDocumentUriUsingTree(tree, it.docId)
            }
        }.getOrNull()
    }

    /** Adds picked songs to the library by copying, moving or linking them. */
    suspend fun importFiles(ctx: Context, uris: List<Uri>, mode: AddMode) {
        val tree = treeUri ?: return
        if (importing || uris.isEmpty()) return
        importing = true
        try {
            val summary = withContext(Dispatchers.IO) {
                val picked = uris.mapNotNull { u -> rawForFile(ctx, u) ?: Raw(u, u.lastPathSegment ?: "song", 0L, 0L) }
                val audio = picked.filter { isAudio(it.name, ctx.contentResolver.getType(it.uri) ?: "") }
                val notAudio = picked.size - audio.size
                val extra = if (notAudio > 0) " Ignored ${plural(notAudio, "file")} that aren't audio." else ""
                if (mode == AddMode.Link) {
                    audio.forEach { r ->
                        runCatching { ctx.contentResolver.takePersistableUriPermission(r.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    }
                    linkedFiles = (linkedFiles + audio.map { it.uri.toString() }).distinct()
                    saveLinks(ctx)
                    return@withContext "Linked ${plural(audio.size, "song")}.$extra"
                }
                val rootId = DocumentsContract.getTreeDocumentId(tree)
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
                val existing = children(ctx, tree, rootId).filter { !it.isDir }.map { it.name to it.size }.toSet()
                var done = 0; var skipped = 0; var failed = 0; var notRemoved = 0
                audio.forEachIndexed { i, r ->
                    say("${if (mode == AddMode.Move) "Moving" else "Copying"} ${i + 1} of ${audio.size}…")
                    if ((r.name to r.size) in existing && r.size > 0) { skipped++; return@forEachIndexed }
                    if (copyInto(ctx, parent, r.uri, r.name)) {
                        done++
                        if (mode == AddMode.Move) {
                            val removed = runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, r.uri) }.getOrDefault(false)
                            if (!removed) notRemoved++
                        }
                    } else failed++
                }
                buildString {
                    append(if (mode == AddMode.Move) "Moved " else "Copied ")
                    append(plural(done, "song")).append(".")
                    if (skipped > 0) append(" Skipped ${plural(skipped, "song")} already in your folder.")
                    if (failed > 0) append(" ${plural(failed, "song")} couldn't be copied.")
                    if (notRemoved > 0) append(" Couldn't delete ${plural(notRemoved, "original")}, so they were copied instead.")
                    append(extra)
                }
            }
            importStatus = summary
        } catch (e: Exception) {
            importStatus = "Adding music failed: ${e.message ?: "unknown error"}"
        } finally {
            importing = false
        }
        scan(ctx, force = true)
    }

    /** Adds every song in a picked folder. Copy and move put them in a folder of the same name. */
    suspend fun importFolder(ctx: Context, src: Uri, mode: AddMode) {
        val tree = treeUri ?: return
        if (importing) return
        importing = true
        try {
            val summary = withContext(Dispatchers.IO) {
                val srcId = DocumentsContract.getTreeDocumentId(src)
                val destId = DocumentsContract.getTreeDocumentId(tree)
                if (srcId == destId || srcId.startsWith("$destId/")) {
                    return@withContext "That folder is already inside your Dash Buddy folder."
                }
                if (mode == AddMode.Link) {
                    runCatching { ctx.contentResolver.takePersistableUriPermission(src, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    linkedTrees = (linkedTrees + src.toString()).distinct()
                    saveLinks(ctx)
                    return@withContext "Linked the folder ${srcId.substringAfterLast('/').substringAfterLast(':')}."
                }
                say("Looking for songs…")
                val raws = ArrayList<Raw>()
                walk(ctx, src, srcId, raws, 0)
                if (raws.isEmpty()) return@withContext "No songs found in that folder."
                val folderName = srcId.substringAfterLast('/').substringAfterLast(':').ifBlank { "Imported" }
                val existingDir = children(ctx, tree, destId).firstOrNull { it.isDir && it.name == folderName }
                val subId = existingDir?.docId ?: run {
                    val made = DocumentsContract.createDocument(
                        ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, destId),
                        DocumentsContract.Document.MIME_TYPE_DIR, folderName,
                    ) ?: return@withContext "Couldn't create the folder $folderName."
                    DocumentsContract.getDocumentId(made)
                }
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, subId)
                val existing = children(ctx, tree, subId).filter { !it.isDir }.map { it.name to it.size }.toSet()
                var done = 0; var skipped = 0; var failed = 0; var notRemoved = 0
                raws.forEachIndexed { i, r ->
                    say("${if (mode == AddMode.Move) "Moving" else "Copying"} ${i + 1} of ${raws.size}…")
                    if ((r.name to r.size) in existing && r.size > 0) { skipped++; return@forEachIndexed }
                    if (copyInto(ctx, parent, r.uri, r.name)) {
                        done++
                        if (mode == AddMode.Move) {
                            val removed = runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, r.uri) }.getOrDefault(false)
                            if (!removed) notRemoved++
                        }
                    } else failed++
                }
                buildString {
                    append(if (mode == AddMode.Move) "Moved " else "Copied ")
                    append(plural(done, "song")).append(" into $folderName.")
                    if (skipped > 0) append(" Skipped ${plural(skipped, "song")} already there.")
                    if (failed > 0) append(" ${plural(failed, "song")} couldn't be copied.")
                    if (notRemoved > 0) append(" Couldn't delete ${plural(notRemoved, "original")}, so they were copied instead.")
                }
            }
            importStatus = summary
        } catch (e: Exception) {
            importStatus = "Adding music failed: ${e.message ?: "unknown error"}"
        } finally {
            importing = false
        }
        scan(ctx, force = true)
    }

    private fun walk(ctx: Context, tree: Uri, docId: String, out: MutableList<Raw>, depth: Int) {
        if (depth > 12) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: ""
                val mime = c.getString(2) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (!name.startsWith(".")) walk(ctx, tree, id, out, depth + 1)
                } else if (isAudio(name, mime)) {
                    out += Raw(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3), c.getLong(4))
                }
            }
        }
    }

    /** File length plus 64 KB from the middle of the file (pure audio), hashed. */
    private fun fingerprint(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                val len = ch.size()
                val buf = java.nio.ByteBuffer.allocate(65536)
                ch.position((len / 2 - 32768).coerceAtLeast(0))
                while (buf.hasRemaining() && ch.read(buf) > 0) { }
                val md = java.security.MessageDigest.getInstance("SHA-1")
                md.update(len.toString().toByteArray())
                md.update(buf.array(), 0, buf.position())
                md.digest().joinToString("") { "%02x".format(it) }
            }
        }
    }.getOrDefault("")

    /** Moves everything kept for a song from its old address to its new one. */
    private fun rekey(ctx: Context, old: String, new: String) {
        LoopStore.rekey(old, new)
        Credits.rekey(old, new)
        Stats.rekey(old, new)
        History.rekey(old, new)
        ArtStore.rekey(ctx, old, new)
    }

    private fun read(ctx: Context, r: Raw): Track {
        val base = r.name.substringBeforeLast('.')
        val m = MediaMetadataRetriever()
        return try {
            m.setDataSource(ctx, r.uri)
            fun k(key: Int) = m.extractMetadata(key)?.trim().orEmpty()
            Track(
                uri = r.uri.toString(), name = r.name,
                title = k(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank { base },
                artist = k(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = k(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                albumArtist = k(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                trackNo = k(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER).substringBefore('/').trim().toIntOrNull() ?: 0,
                disc = k(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER).substringBefore('/').trim().toIntOrNull() ?: 0,
                year = k(MediaMetadataRetriever.METADATA_KEY_YEAR),
                durationMs = k(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: 0L,
                modified = r.modified, size = r.size, fp = fingerprint(ctx, r.uri),
            )
        } catch (e: Exception) {
            Track(r.uri.toString(), r.name, base, "", "", "", 0, 0, "", 0L, r.modified, r.size, fingerprint(ctx, r.uri))
        } finally {
            runCatching { m.release() }
        }
    }

    fun albumsOf(ts: List<Track>): List<Album> = ts.groupBy { it.albumKey }.map { (k, list) ->
        val sorted = list.sortedWith(compareBy<Track>({ it.disc }, { it.trackNo }, { it.name.lowercase() }))
        val first = sorted.first()
        Album(k, first.shownAlbum, first.groupArtist, sorted.firstOrNull { it.year.isNotBlank() }?.year.orEmpty(), sorted)
    }.sortedWith(compareBy<Album>({ it.artist.lowercase() }, { it.title.lowercase() }))

    fun artistsOf(ts: List<Track>): List<Pair<String, List<Track>>> =
        ts.flatMap { t -> t.artistNames.map { it to t } }
            .groupBy({ it.first }, { it.second }).toList().sortedBy { it.first.lowercase() }

    fun play(c: MediaController?, list: List<Track>, index: Int, shuffle: Boolean = false) {
        DebugLog.log("ui", "play list size=${list.size} index=$index shuffle=$shuffle connected=${c != null} song=${list.getOrNull(index)?.title}")
        // The player runs inside this app, so songs are loaded into it directly. Going through the
        // media connection silently dropped the list (the player stayed empty while the screen showed songs).
        val direct = PlaybackService.current
        val cc: androidx.media3.common.Player = direct ?: c ?: run { DebugLog.log("ui", "play ignored: no player"); return }
        if (list.isEmpty()) return
        val bad = list.count { !isSong(it) }
        if (bad > 0) {
            DebugLog.log("ui", "skipping $bad non-song files")
            val keep = list.filter { isSong(it) }
            if (keep.isEmpty()) return
            val pick = list.getOrNull(index)?.takeIf { isSong(it) }
            return play(c, keep, pick?.let { keep.indexOf(it) } ?: 0, shuffle)
        }
        Hub.exitLoop()
        cc.shuffleModeEnabled = false
        val start = index.coerceIn(0, list.size - 1)
        // Our own shuffle: the chosen song first, then the rest mixed, so the queue shows the real order.
        val order = if (shuffle) listOf(list[start]) + list.filterIndexed { i, _ -> i != start }.shuffled() else list
        val at = if (shuffle) 0 else start
        // The player only gets a window of the list (a few songs back, a couple hundred ahead).
        // Handing it a whole large library at once is too much for Android to pass between
        // the screen and the player, which silently broke playing from the Songs list.
        val from = (at - QueueOps.BACK).coerceAtLeast(0)
        val to = (at + QueueOps.CHUNK).coerceAtMost(order.size)
        QueueOps.reset(order, list, to, shuffle)
        DebugLog.log("ui", "setMediaItems (direct=${direct != null}) window=$from..$to start=${at - from} before: ${DebugLog.describe(cc)}")
        try {
            cc.setMediaItems(order.subList(from, to).map { it.toItem() }, at - from, 0L)
            cc.prepare()
            cc.play()
        } catch (e: Exception) {
            DebugLog.log("ui", "loading songs failed: $e")
            // Try the other route once.
            val other: androidx.media3.common.Player? = if (direct != null) c else null
            if (other != null) runCatching {
                other.setMediaItems(order.subList(from, to).map { it.toItem() }, at - from, 0L)
                other.prepare(); other.play()
            }.onFailure { DebugLog.log("ui", "second route failed too: $it") }
        }
        DebugLog.log("ui", "after play(): " + DebugLog.describe(cc))
    }
}


/** Splits a credit like "Bluenö, フレネシ, DAISUKE KAWAI" into separate artists (commas, including Japanese ones). */
fun splitArtists(s: String): List<String> {
    // Names that really have a comma are kept whole: swap them for a placeholder, split, then put them back.
    var work = s
    val kept = mutableListOf<String>()
    for (n in COMMA_NAMES) {
        val i = work.indexOf(n, ignoreCase = true)
        if (i >= 0) { kept += work.substring(i, i + n.length); work = work.replaceRange(i, i + n.length, "\u0000${kept.size - 1}\u0000") }
    }
    val names = work.split(',', '，', '、').map { p ->
        Regex("\u0000(\\d+)\u0000").replace(p) { kept[it.groupValues[1].toInt()] }.trim()
    }.filter { it.isNotBlank() }
    val out = LinkedHashMap<String, String>()
    names.forEach { out.putIfAbsent(it.lowercase(), it) }
    return out.values.toList().ifEmpty { listOf("Unknown artist") }
}

/** Artists whose names contain a comma, so they are never split. Longer names first. */
val COMMA_NAMES = listOf(
    "Crosby, Stills, Nash & Young", "Crosby, Stills, Nash and Young",
    "Dave Dee, Dozy, Beaky, Mick & Tich",
    "Earth, Wind & Fire", "Earth, Wind and Fire",
    "Crosby, Stills & Nash", "Crosby, Stills and Nash",
    "Emerson, Lake & Palmer", "Emerson, Lake and Palmer",
    "Blood, Sweat & Tears", "Blood, Sweat and Tears",
    "Peter, Paul and Mary", "Peter, Paul & Mary",
    "Tyler, the Creator",
    "Black Country, New Road",
    "Lambert, Hendricks & Ross", "Lambert, Hendricks and Ross", "Lambert, Hendricks & Bavan",
).filter { ',' in it }.sortedByDescending { it.length }
