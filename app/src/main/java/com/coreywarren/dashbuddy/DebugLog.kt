package com.coreywarren.dashbuddy

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A running log of what the app and the player do: every command, every player change, connections and errors.
 * Always keeps the last 3000 lines. "Record 10 seconds" in Settings adds a snapshot of the player every half second,
 * then saves everything (plus Android's own log lines for this app) as one report to copy or share.
 */
object DebugLog {
    private const val KEEP = 3000
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var recording by mutableStateOf(false)
        private set
    var secondsLeft by mutableIntStateOf(0)
        private set
    /** The finished report, once a recording is done. */
    var report by mutableStateOf("")
        private set

    fun log(tag: String, msg: String) {
        val line = time.format(Date()) + " [" + tag + "] " + msg
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > KEEP) lines.removeFirst()
        }
    }

    private fun snapshotLines(): List<String> = synchronized(lines) { lines.toList() }

    fun stateName(s: Int) = when (s) {
        Player.STATE_IDLE -> "IDLE"; Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"; Player.STATE_ENDED -> "ENDED"; else -> "?$s"
    }

    /** One line describing a player: state, song, position, queue size and any error. */
    fun describe(p: Player?): String {
        if (p == null) return "none"
        return runCatching {
            val item = p.currentMediaItem
            "state=" + stateName(p.playbackState) +
                " playWhenReady=" + p.playWhenReady +
                " isPlaying=" + p.isPlaying +
                " suppress=" + p.playbackSuppressionReason +
                " index=" + p.currentMediaItemIndex + "/" + p.mediaItemCount +
                " pos=" + p.currentPosition + "/" + p.duration +
                " id=" + (item?.mediaId?.takeLast(70) ?: "null") +
                " title=" + (item?.mediaMetadata?.title ?: p.mediaMetadata.title ?: "null") +
                " hasUri=" + (item?.localConfiguration != null) +
                " error=" + (p.playerError?.let { it.errorCodeName + ": " + generateSequence(it as Throwable) { e -> e.cause }.last().message } ?: "none")
        }.getOrElse { "unreadable: $it" }
    }

    /** Records for 10 seconds, then saves the report. Keep using the app while it records. */
    fun record(ctx: Context) {
        if (recording) return
        val app = ctx.applicationContext
        recording = true
        report = ""
        log("debug", "=== recording started ===")
        scope.launch {
            for (tick in 0 until 20) {
                secondsLeft = 10 - tick / 2
                log("snap", "screen: connected=" + (PlayerLink.controller != null) + " " + describe(PlayerLink.controller))
                log("snap", "service: alive=" + (PlaybackService.current != null) + " " + describe(PlaybackService.current))
                delay(500)
            }
            log("debug", "=== recording finished ===")
            val all = snapshotLines()
            val startAt = all.indexOfLast { it.endsWith("=== recording started ===") }.coerceAtLeast(0)
            val before = (startAt - 400).coerceAtLeast(0)
            val text = buildString {
                append(header(app))
                append("\n--- Events (including the minutes before recording) ---\n")
                all.drop(before).forEach { append(it).append('\n') }
                append("\n--- Android log for this app (last 400 lines) ---\n")
                append(withContext(Dispatchers.IO) { logcat() })
            }
            withContext(Dispatchers.IO) { runCatching { File(app.filesDir, "debug-log.txt").writeText(text) } }
            report = text
            secondsLeft = 0
            recording = false
        }
    }

    /** The log so far, without recording. */
    fun recent(ctx: Context): String = header(ctx.applicationContext) + "\n--- Events ---\n" +
        snapshotLines().takeLast(800).joinToString("\n")

    private fun header(ctx: Context): String = buildString {
        append("Dash Buddy debug log · ").append(Date()).append('\n')
        append("App ").append(runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull())
        append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(") · ")
        append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        val tree = Library.treeUri
        append("Music folder: ").append(tree?.toString() ?: "none")
        val granted = runCatching { ctx.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission } }.getOrDefault(false)
        append(" · read permission kept=").append(granted).append('\n')
        append("Library: ").append(Library.tracks.size).append(" songs · scanning=").append(Library.scanning).append('\n')
        append("Screen player: ").append(describe(PlayerLink.controller)).append('\n')
        append("Background player: alive=").append(PlaybackService.current != null).append(' ').append(describe(PlaybackService.current)).append('\n')
        append("Connection problem shown: ").append(PlayerLink.problem.ifBlank { "none" }).append('\n')
        append("Loop: ").append(Hub.mode).append(" a=").append(Hub.a).append(" b=").append(Hub.b).append(" counting=").append(Hub.counting).append('\n')
    }

    private fun logcat(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "400", "--pid=" + android.os.Process.myPid())
            .redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText()
    }.getOrElse { "Couldn't read: $it" }

    fun share(ctx: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Dash Buddy debug log")
            .putExtra(Intent.EXTRA_TEXT, text)
        runCatching { ctx.startActivity(Intent.createChooser(send, "Share debug log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    @Suppress("unused") private fun short(u: Uri?) = u?.toString()?.takeLast(60)
}
