package com.coreywarren.dashbuddy

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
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
) {
    val shownArtist: String get() = artist.ifBlank { albumArtist.ifBlank { "Unknown artist" } }
    val groupArtist: String get() = albumArtist.ifBlank { artist.ifBlank { "Unknown artist" } }
    val shownAlbum: String get() = album.ifBlank { "Unknown album" }
    val albumKey: String get() = "$groupArtist|$shownAlbum"

    fun toJson(): JSONObject = JSONObject()
        .put("uri", uri).put("name", name).put("title", title).put("artist", artist)
        .put("album", album).put("albumArtist", albumArtist).put("trackNo", trackNo)
        .put("disc", disc).put("year", year).put("durationMs", durationMs)
        .put("modified", modified).put("size", size)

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
            o.optString("year"), o.optLong("durationMs"), o.optLong("modified"), o.optLong("size"),
        )
    }
}

data class Album(val key: String, val title: String, val artist: String, val year: String, val tracks: List<Track>)

/** The music library: one folder you pick, read with its tags, cached on the phone. */
object Library {
    var treeUri by mutableStateOf<Uri?>(null)
        private set
    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set

    private var cacheFile: File? = null
    private var lastScan = 0L

    private val audioExt = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "oga", "opus", "mka", "aif", "aiff")

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "library.json")
        cacheFile = f
        treeUri = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).getString("tree", null)?.let(Uri::parse)
        if (f.exists()) runCatching {
            val arr = JSONArray(f.readText())
            tracks = (0 until arr.length()).map { Track.fromJson(arr.getJSONObject(it)) }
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
            val old = tracks.associateBy { it.uri }
            val result = withContext(Dispatchers.IO) {
                val raws = ArrayList<Raw>()
                walk(ctx, tree, DocumentsContract.getTreeDocumentId(tree), raws, 0)
                raws.map { r ->
                    val o = old[r.uri.toString()]
                    if (o != null && o.modified == r.modified && o.size == r.size) o else read(ctx, r)
                }
            }
            tracks = result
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
                } else if (mime.startsWith("audio/") || name.substringAfterLast('.', "").lowercase() in audioExt) {
                    out += Raw(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3), c.getLong(4))
                }
            }
        }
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
                modified = r.modified, size = r.size,
            )
        } catch (e: Exception) {
            Track(r.uri.toString(), r.name, base, "", "", "", 0, 0, "", 0L, r.modified, r.size)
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
        ts.groupBy { it.groupArtist }.toList().sortedBy { it.first.lowercase() }

    fun play(c: MediaController?, list: List<Track>, index: Int, shuffle: Boolean = false) {
        val cc = c ?: return
        if (list.isEmpty()) return
        Hub.exitLoop()
        cc.shuffleModeEnabled = shuffle
        cc.setMediaItems(list.map { it.toItem() }, index.coerceIn(0, list.size - 1), 0L)
        cc.prepare()
        cc.play()
    }
}
