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
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class YtEntry(val id: String, val title: String, val artist: String, val durationSec: Int)

enum class YtPhase { Idle, Preparing, Listing, Ready, Downloading, Done, Error }

/**
 * YouTube / YouTube Music import, using yt-dlp (youtubedl-android).
 * Lists a playlist or song, then downloads the original audio with tags and cover,
 * one song at a time, straight into a folder inside your music folder.
 */
object YtImport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val PROC = "dash-import"
    const val NOTE_ID = 42
    private const val CHANNEL = "import"

    var open by mutableStateOf(false)
    var url by mutableStateOf("")
    var phase by mutableStateOf(YtPhase.Idle)
        private set
    var message by mutableStateOf("")
        private set
    var listTitle by mutableStateOf("")
        private set
    var folderName by mutableStateOf("")
    val entries = mutableStateListOf<YtEntry>()
    val skip = mutableStateMapOf<String, Boolean>()

    var current by mutableIntStateOf(0)
        private set
    var total by mutableIntStateOf(0)
        private set
    var songProgress by mutableFloatStateOf(0f)
        private set
    var currentTitle by mutableStateOf("")
        private set
    var ytdlpVersion by mutableStateOf("")
        private set
    var updating by mutableStateOf(false)
        private set

    private var ready = false
    @Volatile private var cancelled = false
    private var music = false
    private var lastNote = 0L

    val busy get() = phase == YtPhase.Preparing || phase == YtPhase.Listing || phase == YtPhase.Downloading

    fun extractUrl(text: String): String? = Regex("""https?://\S+""").find(text)?.value

    /** Called when a link is shared to Dash Buddy. */
    fun openWith(text: String?) {
        val u = text?.let { extractUrl(it) }
        if (u != null && !busy) {
            url = u
            if (phase == YtPhase.Done || phase == YtPhase.Error) phase = YtPhase.Idle
        }
        open = true
    }

    private fun normalize(raw: String): String {
        val u = Uri.parse(raw.trim())
        val host = u.host.orEmpty()
        music = host.contains("music.youtube")
        val base = if (music) "https://music.youtube.com" else "https://www.youtube.com"
        val list = u.getQueryParameter("list")
        val v = u.getQueryParameter("v")
        return when {
            list != null -> "$base/playlist?list=$list"
            v != null -> "$base/watch?v=$v"
            host.contains("youtu.be") -> "https://www.youtube.com/watch?v=" + u.lastPathSegment
            else -> raw.trim()
        }
    }

    // yt-dlp needs a JavaScript engine for YouTube. We ship QuickJS as a native file.
    @Volatile private var jsOk = true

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
    ): com.yausername.youtubedl_android.YoutubeDLResponse {
        val req = build().also { addJs(ctx, it) }
        return try {
            YoutubeDL.getInstance().execute(req, processId, false, cb)
        } catch (e: Exception) {
            if (jsOk && e.message.orEmpty().contains("no such option", true)) {
                jsOk = false
                YoutubeDL.getInstance().execute(build(), processId, false, cb)
            } else throw e
        }
    }

    private fun watchUrl(id: String) =
        (if (music) "https://music.youtube.com/watch?v=" else "https://www.youtube.com/watch?v=") + id

    private suspend fun ui(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    private suspend fun ensureReady(ctx: Context) {
        if (ready) return
        ui { phase = YtPhase.Preparing; message = "Getting ready… The first time takes a moment." }
        YoutubeDL.getInstance().init(ctx.applicationContext)
        FFmpeg.getInstance().init(ctx.applicationContext)
        ready = true
        // YouTube changes often; keep yt-dlp fresh (at most once a day).
        val p = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong("ytUpdated", 0L) > 24 * 3600_000L) {
            ui { message = "Updating yt-dlp…" }
            runCatching { YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE) }
                .onSuccess { p.edit().putLong("ytUpdated", System.currentTimeMillis()).apply() }
        }
        val v = runCatching { YoutubeDL.getInstance().versionName(ctx.applicationContext) }.getOrNull().orEmpty()
        ui { ytdlpVersion = v }
    }

    /** Lists the songs in the link without downloading anything. */
    fun find(ctx: Context) {
        val raw = url.trim()
        if (raw.isEmpty() || busy) return
        scope.launch {
            try {
                ensureReady(ctx)
                ui { phase = YtPhase.Listing; message = "Finding songs…" }
                val target = normalize(raw)
                val out = run(ctx, {
                    YoutubeDLRequest(target).apply {
                        addOption("--flat-playlist")
                        addOption("-J")
                        addOption("--no-warnings")
                        if (target.contains("list=RD")) addOption("--playlist-end", "50")
                    }
                }, null, null).out
                val o = JSONObject(out)
                val arr = o.optJSONArray("entries")
                val found = if (arr != null) {
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { toEntry(it) }
                } else listOfNotNull(toEntry(o))
                val title = if (arr != null) clean(o.optString("title")) else ""
                ui {
                    entries.clear(); entries.addAll(found)
                    skip.clear()
                    listTitle = title
                    folderName = safeFolder(title.ifBlank { "YouTube" })
                    if (found.isEmpty()) {
                        phase = YtPhase.Error; message = "No songs found. The playlist may be private or empty."
                    } else {
                        phase = YtPhase.Ready; message = ""
                    }
                }
            } catch (e: Exception) {
                ui { phase = YtPhase.Error; message = friendly(e) }
            }
        }
    }

    private fun clean(s: String?) = if (s == null || s == "null") "" else s.trim()

    private fun toEntry(e: JSONObject): YtEntry? {
        val id = clean(e.optString("id"))
        val title = clean(e.optString("title"))
        if (id.isEmpty() || title == "[Private video]" || title == "[Deleted video]") return null
        val artist = listOf("artist", "channel", "uploader").map { clean(e.optString(it)) }.firstOrNull { it.isNotEmpty() }
            .orEmpty().removeSuffix(" - Topic")
        return YtEntry(id, title.ifEmpty { "Untitled" }, artist, e.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() })
    }

    fun safeFolder(s: String) = s.replace(Regex("""[/\\:*?"<>|]"""), " ").replace(Regex("""\s+"""), " ").trim().take(80)

    /** Quick check when the screen opens: can Dash Buddy reach YouTube at all? */
    fun checkNetwork() {
        if (busy) return
        scope.launch {
            val ok = runCatching { java.net.InetAddress.getByName("music.youtube.com") }.isSuccess
            ui {
                if (!ok && !busy) message = NO_NETWORK
                else if (ok && message == NO_NETWORK) message = ""
            }
        }
    }

    fun cancel() {
        cancelled = true
        runCatching { YoutubeDL.getInstance().destroyProcessById(PROC) }
    }

    fun update(ctx: Context) {
        if (busy || updating) return
        scope.launch {
            ui { updating = true }
            try {
                ensureReady(ctx)
                val r = YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)
                ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putLong("ytUpdated", System.currentTimeMillis()).apply()
                val v = YoutubeDL.getInstance().versionName(ctx.applicationContext).orEmpty()
                ui {
                    ytdlpVersion = v
                    if (phase != YtPhase.Ready) phase = YtPhase.Idle
                    message = if (r == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) "yt-dlp is up to date." else "yt-dlp updated."
                }
            } catch (e: Exception) {
                ui { message = friendly(e).let { if (it == NO_NETWORK) it else "Couldn't update yt-dlp: $it" } }
            } finally {
                ui { updating = false }
            }
        }
    }

    /** Downloads the chosen songs into [folderName] inside the music folder. */
    fun download(ctx: Context) {
        val picks = entries.filter { skip[it.id] != true }
        if (picks.isEmpty() || busy) return
        if (Library.treeUri == null) { message = "Choose your music folder in Library first."; return }
        val app = ctx.applicationContext
        val folder = safeFolder(folderName).ifBlank { "YouTube" }
        cancelled = false
        runCatching { app.startForegroundService(Intent(app, ImportService::class.java)) }
        scope.launch {
            var added = 0; var had = 0; var failed = 0; var lastError = ""
            ui { phase = YtPhase.Downloading; total = picks.size; current = 0; message = "" }
            try {
                ensureReady(app)
                ui { phase = YtPhase.Downloading }
                val tmpRoot = File(app.cacheDir, "yt").apply { deleteRecursively(); mkdirs() }
                val archive = File(app.filesDir, "yt-archive.txt")
                for ((i, e) in picks.withIndex()) {
                    if (cancelled) break
                    ui { current = i + 1; currentTitle = e.title; songProgress = 0f }
                    note(app)
                    val dir = File(tmpRoot, e.id).apply { mkdirs() }
                    try {
                        run(app, {
                            YoutubeDLRequest(watchUrl(e.id)).apply {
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
                        }, PROC) { p, _, _ ->
                            songProgress = (p / 100f).coerceIn(0f, 1f)
                            note(app)
                        }
                        val audio = dir.listFiles()?.filter {
                            it.isFile && it.length() > 0 && it.extension.lowercase() in setOf("m4a", "mp3", "opus", "ogg", "webm", "aac", "flac")
                        }.orEmpty()
                        if (audio.isEmpty()) had++ // already downloaded before (in the archive)
                        else if (Library.addDownloaded(app, audio.first(), folder)) added++
                        else { failed++; lastError = "Couldn't save into your music folder." }
                    } catch (ex: YoutubeDL.CanceledException) {
                        break
                    } catch (ex: Exception) {
                        if (cancelled) break
                        failed++; lastError = friendly(ex)
                    } finally {
                        dir.deleteRecursively()
                    }
                }
                val summary = buildString {
                    append(if (cancelled) "Stopped. " else "Done. ")
                    append("Added $added")
                    if (had > 0) append(", $had already downloaded")
                    if (failed > 0) append(", $failed failed")
                    append(".")
                    if (failed > 0 && lastError.isNotBlank()) append(" $lastError")
                }
                ui { phase = YtPhase.Done; message = summary }
                withContext(Dispatchers.Main) { Library.scan(app, force = true) }
            } catch (e: Exception) {
                ui { phase = YtPhase.Error; message = friendly(e) }
            } finally {
                runCatching { app.stopService(Intent(app, ImportService::class.java)) }
                runCatching { app.getSystemService(NotificationManager::class.java).cancel(NOTE_ID) }
            }
        }
    }

    const val NO_NETWORK = "Dash Buddy can't reach the internet. Turn on its Network permission, then try again."

    fun friendly(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("No address associated with hostname", true) || m.contains("Errno 7", true) ||
                m.contains("failed to update", true) || m.contains("Unable to resolve host", true) -> NO_NETWORK
            m.contains("Sign in to confirm", true) -> "YouTube asked to confirm you're not a bot. Tap Update yt-dlp, then try again."
            m.contains("private", true) -> "This playlist or song is private."
            m.contains("does not exist", true) -> "Playlist not found. It has to be public or unlisted."
            m.contains("unviewable", true) -> "Mix and Radio playlists can't be imported. Save the songs to a normal playlist first."
            m.contains("network", true) || m.contains("timed out", true) -> "No internet connection."
            m.contains("Unsupported URL", true) || m.contains("not a valid URL", true) -> "That doesn't look like a YouTube link."
            else -> m.lines().lastOrNull { it.isNotBlank() }?.trim()?.take(200) ?: "Something went wrong."
        }
    }

    private fun channel(ctx: Context) {
        val nm = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
        if (nm.getBoolean("importChannel", false)) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "YouTube import", NotificationManager.IMPORTANCE_LOW)
        )
        nm.edit().putBoolean("importChannel", true).apply()
    }

    fun buildNote(ctx: Context): android.app.Notification {
        channel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).putExtra("openImport", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val done = ((current - 1).coerceAtLeast(0) * 100 + (songProgress * 100).toInt())
        return NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (total > 0) "Importing song $current of $total" else "Importing from YouTube")
            .setContentText(currentTitle)
            .setProgress((total * 100).coerceAtLeast(1), done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun note(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNote < 700) return
        lastNote = now
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNote(ctx)) }
    }
}

/** Keeps the import running with the screen off, with a progress notification. */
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
