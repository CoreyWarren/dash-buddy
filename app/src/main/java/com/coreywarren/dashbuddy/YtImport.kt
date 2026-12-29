package com.coreywarren.dashbuddy

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.DocumentsContract
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

data class YtEntry(val id: String, val title: String, val artist: String, val durationSec: Int)
data class YtCollection(val url: String, val title: String, val artist: String, val cover: String, val entries: List<YtEntry>)
data class YtHit(val url: String, val title: String, val sub: String, val thumb: String, val isSong: Boolean)
data class YtJob(val collection: YtCollection, val folder: String, val ids: List<String>)
enum class ItemState { Queued, Downloading, Done, Had, Failed }

/**
 * Get music from YouTube / YouTube Music with yt-dlp (youtubedl-android).
 * Search or open a link, look at an album or playlist, then add it to the download queue.
 * The queue runs two songs at a time in the background while you keep browsing.
 */
object YtImport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    const val NOTE_ID = 42
    private const val CHANNEL = "import"
    private const val WORKERS = 2
    const val NO_NETWORK = "Dash Buddy can't reach the internet. Turn on its Network permission, then try again."

    /** Set to switch to the Get music tab (from a share, the library, Now Playing). */
    var open by mutableStateOf(false)

    // Looking things up
    var url by mutableStateOf("")
    var query by mutableStateOf("")
    var kind by mutableStateOf("albums")
    val hits = mutableStateListOf<YtHit>()
    private val hitEntries = HashMap<String, YtEntry>()
    /** Albums and playlists already opened, so going back to one is instant. */
    private val opened = HashMap<String, YtCollection>()
    var viewLoading by mutableStateOf(false)
        private set
    var view by mutableStateOf<YtCollection?>(null)
    var folderName by mutableStateOf("")
    val skip = mutableStateMapOf<String, Boolean>()
    var working by mutableStateOf(false)
        private set
    var workingText by mutableStateOf("")
        private set
    var message by mutableStateOf("")
        private set
    var isError by mutableStateOf(false)
        private set

    // Downloads
    val jobs = mutableStateListOf<YtJob>()
    val state = mutableStateMapOf<String, ItemState>()
    val progress = mutableStateMapOf<String, Float>()
    val titles = HashMap<String, String>()
    private val queue = ArrayDeque<Pair<YtEntry, String>>()
    private val activePids = HashSet<String>()
    /** Which download process is working on which song, so one song can be cancelled. */
    private val pidOf = HashMap<String, String>()
    private val cancelled = HashSet<String>()
    /** Where each downloaded song was saved, so a download can be undone. */
    private val savedAt = HashMap<String, Uri>()
    /** An album or playlist to download as soon as its song list has loaded. */
    private var autoGet: String? = null
    private val lock = Any()
    private var running = 0
    @Volatile private var stopAll = false

    var ytdlpVersion by mutableStateOf("")
        private set
    var updating by mutableStateOf(false)
        private set

    private val ready = Mutex()
    private var isReady = false
    @Volatile private var jsOk = true
    private var lastNote = 0L

    private fun pending(id: String) = state[id] == ItemState.Queued || state[id] == ItemState.Downloading
    fun isActive(j: YtJob) = j.ids.any { pending(it) }
    val activeJobs: List<YtJob> get() = jobs.filter { isActive(it) }
    val finishedJobs: List<YtJob> get() = jobs.filter { !isActive(it) }
    private val activeIds: Set<String> get() = activeJobs.flatMap { it.ids }.toSet()
    val downloading: Boolean get() = state.values.any { it == ItemState.Queued || it == ItemState.Downloading }
    /** Totals for what's downloading now (finished albums don't count). */
    val activeTotal: Int get() = activeIds.size
    val finished: Int get() = activeIds.count { !pending(it) && state[it] != null }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun extractUrl(text: String): String? = Regex("""https?://\S+""").find(text)?.value

    private suspend fun ui(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    private fun say(text: String, error: Boolean = false) { message = text; isError = error }

    // ---------- setup ----------

    private suspend fun ensureReady(ctx: Context) = ready.withLock {
        if (isReady) return@withLock
        ui { workingText = "Getting ready… The first time takes a moment." }
        YoutubeDL.getInstance().init(ctx.applicationContext)
        FFmpeg.getInstance().init(ctx.applicationContext)
        isReady = true
        // YouTube changes often; keep yt-dlp fresh (at most once a day).
        val p = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong("ytUpdated", 0L) > 24 * 3600_000L) {
            ui { workingText = "Updating yt-dlp…" }
            runCatching { YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE) }
                .onSuccess { p.edit().putLong("ytUpdated", System.currentTimeMillis()).apply() }
        }
        val v = runCatching { YoutubeDL.getInstance().versionName(ctx.applicationContext) }.getOrNull().orEmpty()
        ui { ytdlpVersion = v }
    }

    // Keeps YouTube's player code and solved challenges between runs, which makes later runs much faster.
    private fun addCache(ctx: Context, req: YoutubeDLRequest) {
        req.addOption("--cache-dir", File(ctx.cacheDir, "yt-dlp-cache").apply { mkdirs() }.path)
    }

    // yt-dlp needs a JavaScript engine for YouTube. We ship QuickJS as a native file.
    private fun addJs(ctx: Context, req: YoutubeDLRequest) {
        if (!jsOk) return
        val qjs = File(ctx.applicationInfo.nativeLibraryDir, "libqjs.so")
        if (qjs.exists()) req.addOption("--js-runtimes", "quickjs:${qjs.path}")
        req.addOption("--remote-components", "ejs:github")
    }

    /** Runs yt-dlp; if this yt-dlp is too old for the JavaScript options, retries without them. */
    private fun run(
        ctx: Context,
        build: () -> YoutubeDLRequest,
        processId: String?,
        cb: ((Float, Long, String) -> Unit)?,
    ): YoutubeDLResponse {
        val req = build().also { addCache(ctx, it); addJs(ctx, it) }
        return try {
            YoutubeDL.getInstance().execute(req, processId, false, cb)
        } catch (e: Exception) {
            if (jsOk && e.message.orEmpty().contains("no such option", true)) {
                jsOk = false
                YoutubeDL.getInstance().execute(build().also { addCache(ctx, it) }, processId, false, cb)
            } else throw e
        }
    }

    private fun json(ctx: Context, target: String, limit: Int? = null, pid: String? = null): JSONObject {
        val out = run(ctx, {
            YoutubeDLRequest(target).apply {
                addOption("--flat-playlist")
                addOption("-J")
                addOption("--no-warnings")
                if (limit != null) addOption("--playlist-end", limit.toString())
            }
        }, pid, null).out
        return JSONObject(out)
    }

    private fun clean(s: String?) = if (s == null || s == "null") "" else s.trim()

    private fun thumbOf(o: JSONObject): String {
        val arr = o.optJSONArray("thumbnails") ?: return clean(o.optString("thumbnail"))
        for (i in arr.length() - 1 downTo 0) {
            val u = clean(arr.optJSONObject(i)?.optString("url"))
            if (u.startsWith("http")) return u
        }
        return ""
    }

    private fun artistOf(o: JSONObject): String =
        listOf("artist", "album_artist", "channel", "uploader").map { clean(o.optString(it)) }
            .firstOrNull { it.isNotEmpty() }.orEmpty().removeSuffix(" - Topic")

    // ---------- looking things up ----------

    private var gen = 0
    private fun lookupPid(g: Int) = "lookup-$g"

    /** Runs a search or album lookup. A newer one replaces an older one that's still running. */
    private fun lookup(ctx: Context, label: String, block: suspend (pid: String, isCurrent: () -> Boolean) -> Unit) {
        val my = ++gen
        runCatching { YoutubeDL.getInstance().destroyProcessById(lookupPid(my - 1)) }
        working = true; workingText = label; say("")
        scope.launch {
            val current = { my == gen }
            try {
                ensureReady(ctx)
                if (current()) ui { workingText = label }
                block(lookupPid(my), current)
            } catch (e: Exception) {
                if (current()) ui { say(friendly(e), error = true) }
            } finally {
                ui { if (my == gen) working = false }
            }
        }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("""[^\p{L}\p{N}]"""), "")

    /**
     * Searches YouTube Music. [kind]: albums, songs or playlists.
     * With [autoOpen], an album whose name matches exactly opens straight away; otherwise you pick from the results.
     */
    fun search(ctx: Context, autoOpen: String? = null) {
        val q = query.trim()
        if (q.isEmpty()) return
        val section = when (kind) { "songs" -> "songs"; "playlists" -> "community+playlists"; else -> "albums" }
        val target = "https://music.youtube.com/search?q=" + URLEncoder.encode(q, "UTF-8") + "#" + section
        hits.clear()
        lookup(ctx, "Searching…") { pid, current ->
            val o = json(ctx, target, limit = 30, pid = pid)
            val arr = o.optJSONArray("entries")
            val found = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optJSONObject(it) }.mapNotNull { e ->
                val u = clean(e.optString("url")).ifEmpty { clean(e.optString("webpage_url")) }
                val t = clean(e.optString("title"))
                if (u.isEmpty() || t.isEmpty()) null
                else YtHit(u, t, artistOf(e), thumbOf(e), u.contains("watch?v=") || u.contains("youtu.be/"))
            }
            val ids = HashMap<String, YtEntry>()
            (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optJSONObject(it) }.forEach { e ->
                toEntry(e)?.let { en -> ids[clean(e.optString("url"))] = en }
            }
            if (current()) ui {
                hitEntries.clear(); hitEntries.putAll(ids)
                hits.clear(); hits.addAll(found.distinctBy { it.url })
                if (found.isEmpty()) say("Nothing found.")
                else if (autoOpen != null) {
                    val want = norm(autoOpen)
                    val match = found.firstOrNull { !it.isSong && norm(it.title) == want }
                        ?: found.firstOrNull { !it.isSong && want.isNotEmpty() && (norm(it.title).startsWith(want) || want.startsWith(norm(it.title))) }
                    if (match != null) openHit(ctx, match) else say("Pick the right album below.")
                }
            }
        }
    }

    /** Starts a search from elsewhere, e.g. "find this album" on a song. */
    fun searchFor(ctx: Context, q: String, k: String = "albums", autoOpen: String? = null) {
        query = q; kind = k; view = null; open = true
        search(ctx, autoOpen)
    }

    /**
     * Looks something up on YouTube Music where your setting says: inside Dash Buddy,
     * the YouTube Music app, or the browser.
     */
    fun lookUp(ctx: Context, q: String, k: String = "albums") {
        if (Hub.albumTarget == 0) searchFor(ctx, q, k) else openOutside(ctx, q)
    }

    private fun openOutside(ctx: Context, q: String) {
        val link = Uri.parse("https://music.youtube.com/search?q=" + URLEncoder.encode(q, "UTF-8"))
        val plain = Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Hub.albumTarget == 2) {
            // Force a browser even if the YouTube Music app is installed.
            val b = Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            b.selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            runCatching { ctx.startActivity(b) }.onFailure { runCatching { ctx.startActivity(plain) } }
        } else {
            runCatching { ctx.startActivity(plain) }
        }
    }

    /**
     * Goes to an album: inside Dash Buddy (opens it directly when the name matches),
     * or in the YouTube Music app or the browser, depending on the setting.
     */
    fun goToAlbum(ctx: Context, artist: String, album: String) {
        val q = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" ")
        if (Hub.albumTarget == 0) { searchFor(ctx, q, "albums", autoOpen = album); return }
        val link = Uri.parse("https://music.youtube.com/search?q=" + URLEncoder.encode(q, "UTF-8"))
        val plain = Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Hub.albumTarget == 2) {
            // Force a browser even if the YouTube Music app is installed.
            val b = Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            b.selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            runCatching { ctx.startActivity(b) }.onFailure { runCatching { ctx.startActivity(plain) } }
        } else {
            runCatching { ctx.startActivity(plain) }
        }
    }

    private fun normalize(raw: String): String {
        val u = Uri.parse(raw.trim())
        val host = u.host.orEmpty()
        val base = if (host.contains("music.youtube")) "https://music.youtube.com" else "https://www.youtube.com"
        val list = u.getQueryParameter("list")
        val v = u.getQueryParameter("v")
        return when {
            list != null -> "$base/playlist?list=$list"
            v != null -> "$base/watch?v=$v"
            host.contains("youtu.be") -> "https://www.youtube.com/watch?v=" + u.lastPathSegment
            else -> raw.trim()
        }
    }

    /** Opens an album, playlist or song link and shows its songs. */
    /** Opens a link. With [auto], every song in it starts downloading as soon as the list is known. */
    fun openLink(ctx: Context, link: String = url, placeholder: YtCollection? = null, auto: Boolean = false) {
        val raw = link.trim()
        if (raw.isEmpty()) return
        val target = normalize(raw)
        opened[target]?.let { showCollection(it, isList = it.entries.size > 1 || target.contains("list=")); if (auto) enqueue(ctx); return }
        autoGet = null
        // Show the album straight away (title and cover from the search), then fill in its songs.
        if (placeholder != null) { skip.clear(); folderName = safeFolder(placeholder.title); view = placeholder; viewLoading = true }
        lookup(ctx, "Finding songs…") { pid, current ->
            try {
                val o = json(ctx, target, limit = if (target.contains("list=RD")) 50 else null, pid = pid)
                val arr = o.optJSONArray("entries")
                val entries = if (arr != null) {
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { toEntry(it) }
                } else listOfNotNull(toEntry(o))
                val title = clean(o.optString("title")).removePrefix("Album - ")
                    .ifEmpty { placeholder?.title ?: entries.firstOrNull()?.title.orEmpty() }
                val c = YtCollection(
                    target, title, artistOf(o).ifEmpty { placeholder?.artist.orEmpty() },
                    thumbOf(o).ifEmpty { placeholder?.cover.orEmpty() }, entries,
                )
                if (!current()) return@lookup
                ui {
                    if (entries.isEmpty()) {
                        say("No songs found. It may be private or empty.", error = true)
                        if (placeholder != null) view = null
                    } else {
                        opened[target] = c
                        // If you went back while it loaded, keep it ready but don't jump back into it.
                        val stillWanted = placeholder == null || view?.url == placeholder.url
                        if (stillWanted) showCollection(c, isList = arr != null)
                        if (auto && stillWanted) enqueue(ctx)
                    }
                }
            } finally {
                if (current()) ui { viewLoading = false }
            }
        }
    }

    private fun showCollection(c: YtCollection, isList: Boolean) {
        skip.clear()
        folderName = safeFolder(if (isList) c.title else "YouTube").ifBlank { "YouTube" }
        view = c
        viewLoading = false
    }

    /** Opens a search result. Songs open instantly; albums and playlists load their song list. */
    fun openHit(ctx: Context, h: YtHit) {
        if (h.isSong) {
            val e = hitEntries[h.url] ?: Regex("""[?&]v=([\w-]{6,})""").find(h.url)?.groupValues?.get(1)
                ?.let { YtEntry(it, h.title, h.sub, 0) }
            if (e != null) {
                showCollection(YtCollection(h.url, h.title, h.sub, h.thumb, listOf(e)), isList = false)
                return
            }
        }
        openLink(ctx, h.url, placeholder = YtCollection(h.url, h.title, h.sub, h.thumb, emptyList()))
    }

    /** A link shared to Dash Buddy opens Get music and loads it. */
    fun openWith(ctx: Context, text: String?) {
        val u = text?.let { extractUrl(it) }
        open = true
        if (u != null) { url = u; view = null; openLink(ctx, u) }
    }

    private fun toEntry(e: JSONObject): YtEntry? {
        val id = clean(e.optString("id"))
        val title = clean(e.optString("title"))
        if (id.isEmpty() || title == "[Private video]" || title == "[Deleted video]") return null
        val d = e.optDouble("duration", 0.0)
        return YtEntry(id, title.ifEmpty { "Untitled" }, artistOf(e), if (d.isNaN()) 0 else d.toInt())
    }

    fun safeFolder(s: String) = s.replace(Regex("""[/\\:*?"<>|]"""), " ").replace(Regex("""\s+"""), " ").trim().take(80)

    // ---------- downloads ----------

    /** Adds the chosen songs of the open album or playlist to the download queue. */
    fun enqueue(ctx: Context) {
        val c = view ?: return
        val picks = c.entries.filter { skip[it.id] != true }
        enqueueList(ctx, c, folderName, picks)
    }

    private fun enqueueList(ctx: Context, c: YtCollection, folderWanted: String, entries: List<YtEntry>) {
        if (Library.treeUri == null) { say("Choose your music folder in Library first.", error = true); return }
        val folder = safeFolder(folderWanted).ifBlank { "YouTube" }
        val picks = entries.filter { state[it.id].let { s -> s == null || s == ItemState.Failed } }
        if (picks.isEmpty()) return
        val app = ctx.applicationContext
        stopAll = false
        jobs.add(0, YtJob(c, folder, picks.map { it.id }))
        synchronized(lock) {
            picks.forEach { e ->
                titles[e.id] = e.title
                state[e.id] = ItemState.Queued
                progress[e.id] = 0f
                cancelled.remove(e.id)
                queue.addLast(e to folder)
            }
        }
        runCatching { app.startForegroundService(Intent(app, ImportService::class.java)) }
        startWorkers(app)
    }

    /** Downloads one song right away. */
    fun downloadEntry(ctx: Context, c: YtCollection, e: YtEntry) {
        val folder = if (c.entries.size > 1) c.title else "YouTube"
        enqueueList(ctx, YtCollection(c.url, if (c.entries.size > 1) c.title else e.title, c.artist, c.cover, listOf(e)), folder, listOf(e))
    }

    /** Downloads a search result without opening it: a song straight away, an album once its songs load. */
    fun downloadHit(ctx: Context, h: YtHit) {
        if (h.isSong) {
            val e = hitEntries[h.url] ?: Regex("""[?&]v=([\w-]{6,})""").find(h.url)?.groupValues?.get(1)?.let { YtEntry(it, h.title, h.sub, 0) }
            if (e != null) { enqueueList(ctx, YtCollection(h.url, h.title, h.sub, h.thumb, listOf(e)), "YouTube", listOf(e)); return }
        }
        val target = normalize(h.url)
        opened[target]?.let { enqueueList(ctx, it, it.title, it.entries); return }
        autoGet = target
        lookup(ctx, "Finding songs…") { pid, _ ->
            val o = json(ctx, target, pid = pid)
            val arr = o.optJSONArray("entries")
            val entries = if (arr != null) (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { toEntry(it) } else listOfNotNull(toEntry(o))
            val title = clean(o.optString("title")).removePrefix("Album - ").ifEmpty { h.title }
            val c = YtCollection(target, title, artistOf(o).ifEmpty { h.sub }, thumbOf(o).ifEmpty { h.thumb }, entries)
            ui {
                opened[target] = c
                if (autoGet == target) {
                    autoGet = null
                    if (entries.isEmpty()) say("No songs found. It may be private or empty.", error = true)
                    else enqueueList(ctx, c, c.title, c.entries)
                }
            }
        }
    }

    /** Cancels one song: takes it out of the queue, or stops it mid-download. */
    fun cancel(id: String) {
        var wasQueued = false
        val pid = synchronized(lock) {
            val i = queue.indexOfFirst { it.first.id == id }
            if (i >= 0) { queue.removeAt(i); wasQueued = true; null }
            else { cancelled.add(id); pidOf[id] }
        }
        if (wasQueued) { state.remove(id); progress.remove(id) }
        pid?.let { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
    }

    /** Cancels everything left in one album or playlist and takes it off the list. */
    fun cancelJob(j: YtJob) {
        j.ids.filter { pending(it) }.forEach { cancel(it) }
        jobs.remove(j)
    }

    /** Takes a finished album off the list (the songs stay in your library). */
    fun removeJob(j: YtJob) { jobs.remove(j) }

    /** The library song a download became, if it can be found. */
    fun savedUri(id: String): Uri? = savedAt[id]
        ?: Library.rawTracks.firstOrNull { it.name.contains("[$id]") }?.uri?.let(Uri::parse)

    /** The song in your library that a download became, or null if the library hasn't picked it up yet. */
    fun libraryTrack(id: String): Track? {
        val tracks = Library.tracks
        savedAt[id]?.toString()?.let { u -> tracks.firstOrNull { it.uri == u }?.let { return it } }
        return tracks.firstOrNull { it.name.contains("[$id]") }
    }

    /** Rescans so a just-finished download shows up. */
    fun notInLibraryYet(ctx: Context) {
        say("Still adding it to your library. Try again in a moment.")
        val app = ctx.applicationContext
        scope.launch { withContext(Dispatchers.Main) { Library.scan(app, force = true) } }
    }

    /** Undoes a download: deletes the song from your music folder and lets it be downloaded again. */
    fun deleteDownload(ctx: Context, id: String) {
        val app = ctx.applicationContext
        val uri = savedUri(id)
        scope.launch {
            val ok = uri != null && runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }.getOrDefault(false)
            forgetArchive(app, id)
            ui {
                savedAt.remove(id)
                state.remove(id)
                if (!ok) say("Couldn't find that song's file. It can be downloaded again.")
            }
            withContext(Dispatchers.Main) { Library.scan(app, force = true) }
        }
    }

    /** Lets a song marked "Already downloaded" be downloaded again. */
    fun forget(ctx: Context, id: String) {
        val app = ctx.applicationContext
        scope.launch { forgetArchive(app, id); ui { state.remove(id) } }
    }

    private fun forgetArchive(ctx: Context, id: String) {
        val f = File(ctx.filesDir, "yt-archive.txt")
        if (!f.exists()) return
        runCatching { f.writeText(f.readLines().filter { it.isNotBlank() && !it.trim().endsWith(" $id") }.joinToString("\n", postfix = "\n")) }
    }

    private fun startWorkers(app: Context) {
        val toStart = synchronized(lock) {
            val n = (WORKERS - running).coerceAtMost(queue.size).coerceAtLeast(0)
            running += n
            n
        }
        repeat(toStart) { i -> scope.launch { work(app, "dl-${SystemClock.elapsedRealtimeNanos()}-$i") } }
    }

    private suspend fun work(app: Context, pid: String) {
        var sinceScan = 0
        try {
            ensureReady(app)
            val archive = File(app.filesDir, "yt-archive.txt")
            while (!stopAll) {
                val next = synchronized(lock) { queue.removeFirstOrNull() } ?: break
                val (e, folder) = next
                ui { state[e.id] = ItemState.Downloading; progress[e.id] = 0f }
                note(app)
                var lastP = 0L
                val dir = File(app.cacheDir, "yt/${e.id}").apply { deleteRecursively(); mkdirs() }
                synchronized(lock) { activePids.add(pid); pidOf[e.id] = pid }
                var added: Uri? = null
                var result = try {
                    run(app, {
                        YoutubeDLRequest("https://music.youtube.com/watch?v=${e.id}").apply {
                            addOption("-f", "bestaudio[ext=m4a]/bestaudio")
                            addOption("-x")
                            addOption("--audio-format", "m4a") // m4a is kept as is (no re-encoding)
                            addOption("--embed-metadata")
                            addOption("--embed-thumbnail")
                            addOption("--convert-thumbnails", "jpg")
                            addOption("--no-playlist")
                            addOption("--no-mtime")
                            addOption("--download-archive", archive.path)
                            addOption("-o", dir.path + "/%(title).150B [%(id)s].%(ext)s")
                        }
                    }, pid) { p, _, _ ->
                        // Progress is shown on screen; update it on the main thread a few times a second.
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastP >= 250) {
                            lastP = now
                            val v = (p / 100f).coerceIn(0f, 1f)
                            main.post { progress[e.id] = v }
                            note(app)
                        }
                    }
                    val audio = dir.listFiles()?.filter {
                        it.isFile && it.length() > 0 && it.extension.lowercase() in setOf("m4a", "mp3", "opus", "ogg", "webm", "aac", "flac")
                    }.orEmpty()
                    when {
                        audio.isEmpty() -> ItemState.Had
                        else -> {
                            added = Library.addDownloaded(app, audio.first(), folder)
                            if (added != null) ItemState.Done else ItemState.Failed
                        }
                    }
                } catch (ex: Exception) {
                    if (stopAll || synchronized(lock) { e.id in cancelled }) null else ItemState.Failed
                } finally {
                    synchronized(lock) { activePids.remove(pid); pidOf.remove(e.id) }
                    dir.deleteRecursively()
                }
                // Cancelled just as it finished: undo it.
                if (synchronized(lock) { cancelled.remove(e.id) }) {
                    added?.let { u -> runCatching { DocumentsContract.deleteDocument(app.contentResolver, u) } }
                    if (result == ItemState.Done) forgetArchive(app, e.id)
                    added = null
                    result = null
                }
                added?.let { u -> ui { savedAt[e.id] = u } }
                ui { if (result == null) state.remove(e.id) else state[e.id] = result }
                // Each finished song shows up in the library straight away.
                if (result == ItemState.Done && ++sinceScan >= 1) {
                    sinceScan = 0
                    withContext(Dispatchers.Main) { Library.scan(app, force = true) }
                }
            }
        } catch (e: Exception) {
            ui { say(friendly(e), error = true) }
        } finally {
            val last = synchronized(lock) { running--; running == 0 }
            if (last) {
                ui {
                    if (stopAll) state.entries.filter { it.value == ItemState.Queued || it.value == ItemState.Downloading }
                        .map { it.key }.forEach { state.remove(it) }
                }
                withContext(Dispatchers.Main) { Library.scan(app, force = true) }
                runCatching { app.stopService(Intent(app, ImportService::class.java)) }
                runCatching { app.getSystemService(NotificationManager::class.java).cancel(NOTE_ID) }
            }
        }
    }

    /** Stops everything: clears the queue and ends the songs in progress. */
    fun stop() {
        stopAll = true
        val pids = synchronized(lock) {
            queue.forEach { state.remove(it.first.id) }
            queue.clear()
            activePids.toList()
        }
        pids.forEach { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
    }

    fun update(ctx: Context) {
        if (updating) return
        updating = true
        scope.launch {
            try {
                ensureReady(ctx)
                val r = YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)
                ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putLong("ytUpdated", System.currentTimeMillis()).apply()
                val v = YoutubeDL.getInstance().versionName(ctx.applicationContext).orEmpty()
                ui {
                    ytdlpVersion = v
                    say(if (r == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) "yt-dlp is up to date." else "yt-dlp updated.")
                }
            } catch (e: Exception) {
                ui { say(friendly(e).let { if (it == NO_NETWORK) it else "Couldn't update yt-dlp: $it" }, error = true) }
            } finally {
                ui { updating = false }
            }
        }
    }

    /** Quick check when the screen opens: can Dash Buddy reach YouTube at all? */
    fun checkNetwork() {
        scope.launch {
            val ok = runCatching { java.net.InetAddress.getByName("music.youtube.com") }.isSuccess
            ui {
                if (!ok) say(NO_NETWORK, error = true)
                else if (message == NO_NETWORK) say("")
            }
        }
    }

    fun friendly(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("No address associated with hostname", true) || m.contains("Errno 7", true) ||
                m.contains("failed to update", true) || m.contains("Unable to resolve host", true) -> NO_NETWORK
            m.contains("Sign in to confirm", true) -> "YouTube asked to confirm you're not a bot. Tap Update yt-dlp, then try again."
            m.contains("private", true) -> "This playlist or song is private."
            m.contains("does not exist", true) -> "Not found. It has to be public or unlisted."
            m.contains("unviewable", true) -> "Mix and Radio playlists can't be imported. Save the songs to a normal playlist first."
            m.contains("network", true) || m.contains("timed out", true) -> "No internet connection."
            m.contains("Unsupported URL", true) || m.contains("not a valid URL", true) -> "That doesn't look like a YouTube link."
            else -> m.lines().lastOrNull { it.isNotBlank() }?.trim()?.take(200) ?: "Something went wrong."
        }
    }

    // ---------- notification ----------

    fun buildNote(ctx: Context): android.app.Notification {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
        val tap = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).putExtra("openImport", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val total = activeTotal
        val done = finished
        val now = state.filter { it.value == ItemState.Downloading }.keys.mapNotNull { titles[it] }
        return NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (total > 0) "Downloading · $done of $total done" else "Downloading")
            .setContentText(now.joinToString(" · "))
            .setProgress(total.coerceAtLeast(1), done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(tap)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun note(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNote < 800) return
        lastNote = now
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNote(ctx)) }
    }
}

/** Keeps downloads running with the screen off, with a progress notification. */
class ImportService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = YtImport.buildNote(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(YtImport.NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(YtImport.NOTE_ID, n)
        }
        return START_NOT_STICKY
    }
}
