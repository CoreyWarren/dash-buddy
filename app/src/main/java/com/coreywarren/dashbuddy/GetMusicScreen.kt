package com.coreywarren.dashbuddy

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Covers from the internet (search results, albums), cached in memory. */
object NetImages {
    private val mem = LruCache<String, ImageBitmap>(150)

    fun peek(url: String): ImageBitmap? = mem.get(url)

    suspend fun load(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        mem.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                c.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }.getOrNull()
        }?.also { mem.put(url, it) }
    }
}

@Composable
fun NetThumb(url: String, size: Dp = 56.dp) {
    val bmp by produceState(NetImages.peek(url), url) { value = NetImages.load(url) }
    Box(Modifier.size(size).clip(RoundedCornerShape(Hub.thumbRadius().dp)).background(Pal.Line)) {
        bmp?.let { Image(it, null, Modifier.size(size), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun TextBox(value: String, onChange: (String) -> Unit, hint: String, onGo: (() -> Unit)? = null) {
    BasicTextField(
        value, onChange,
        singleLine = true,
        textStyle = TextStyle(fontFamily = Barlow, fontSize = 18.sp, color = Pal.Ink),
        cursorBrush = SolidColor(Pal.Ink),
        keyboardOptions = KeyboardOptions(imeAction = if (onGo != null) ImeAction.Search else ImeAction.Done),
        keyboardActions = KeyboardActions(onSearch = { onGo?.invoke() }),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Pal.White)
            .border(2.dp, Pal.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 14.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Body(hint, 18.sp)
                inner()
            }
        },
    )
}

@Suppress("DEPRECATION")
@Composable
fun GetMusicScreen() {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { YtImport.enqueue(ctx) }

    // Checks internet access when you open this tab and when you come back from Settings.
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, ev -> if (ev == Lifecycle.Event.ON_RESUME) YtImport.checkNetwork() }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }

    val view = YtImport.view
    BackHandler(enabled = view != null) { YtImport.view = null }

    fun download() {
        val ask = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (ask) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else YtImport.enqueue(ctx)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            if (view != null) "Album" else "Get music",
            left = { if (view != null) IconBtn(Icons.Filled.ArrowBack, "Back to results") { YtImport.view = null } },
        )
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item { Spacer(Modifier.height(12.dp)) }

            // Problems first (no folder, no network, errors).
            item {
                if (Library.treeUri == null) {
                    Panel(Pal.Red) { Cond("Choose your music folder in Library first", 20.sp, color = Pal.RedInk, maxLines = 2) }
                }
                if (YtImport.message.isNotBlank()) {
                    Body(YtImport.message, 16.sp, Modifier.padding(bottom = 10.dp), color = if (YtImport.isError) Pal.RedInk else Pal.Dim)
                }
                if (YtImport.message == YtImport.NO_NETWORK) {
                    Panel(Pal.Red) {
                        Cond("Settings → Apps → Dash Buddy → Permissions → Network → Allow", 18.sp, color = Pal.Ink, maxLines = 3)
                        Spacer(Modifier.height(10.dp))
                        DButton({
                            ctx.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) { Cond("Open Dash Buddy's settings", 19.sp) }
                    }
                }
                if (YtImport.working && !(view != null && YtImport.viewLoading)) {
                    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Pal.Ink, strokeWidth = 3.dp)
                        Spacer(Modifier.width(10.dp))
                        Body(YtImport.workingText, 16.sp, color = Pal.Ink)
                    }
                }
            }

            if (view != null) {
                // ----- An album, playlist or song -----
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (view.cover.isNotBlank()) NetThumb(view.cover, 112.dp)
                        Column(Modifier.padding(start = if (view.cover.isNotBlank()) 14.dp else 0.dp)) {
                            Cond(view.title.ifBlank { "Songs" }, 24.sp, color = Pal.Ink, maxLines = 3)
                            if (view.artist.isNotBlank()) Body(view.artist, 16.sp, maxLines = 1)
                            if (view.entries.isNotEmpty()) Body("${view.entries.size} songs", 15.sp, color = Pal.Blue)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (YtImport.viewLoading) {
                        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), color = Pal.Ink, strokeWidth = 3.dp)
                            Spacer(Modifier.width(10.dp))
                            Body("Loading songs…", 16.sp, color = Pal.Ink)
                        }
                    }
                    SectionLabel("Save into folder")
                    TextBox(YtImport.folderName, { YtImport.folderName = it }, "Folder name")
                    val chosen = view.entries.count { YtImport.skip[it.id] != true }
                    if (view.entries.size > 1) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Chip("All", chosen == view.entries.size, Modifier.weight(1f)) { YtImport.skip.clear() }
                            Chip("None", chosen == 0, Modifier.weight(1f)) { view.entries.forEach { YtImport.skip[it.id] = true } }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val waiting = view.entries.count { YtImport.skip[it.id] != true && YtImport.state[it.id].let { s -> s == null || s == ItemState.Failed } }
                    if (!YtImport.viewLoading) DButton({ download() }, Modifier.fillMaxWidth(), bg = Pal.Red, fg = Pal.White, border = Pal.Red, minHeight = 60.dp) {
                        Ic(Icons.Filled.Download, 26.dp)
                        Cond(if (waiting == 0) "All added" else "Download $waiting songs", 22.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                items(view.entries, key = { it.id }) { e -> EntryRow(e, editable = true) }
            } else {
                // ----- Search, links and downloads -----
                item {
                    TextBox(YtImport.query, { YtImport.query = it }, "Artist, album or song", onGo = { YtImport.search(ctx) })
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Albums", YtImport.kind == "albums", Modifier.weight(1f)) { YtImport.kind = "albums" }
                        Chip("Songs", YtImport.kind == "songs", Modifier.weight(1f)) { YtImport.kind = "songs" }
                        Chip("Playlists", YtImport.kind == "playlists", Modifier.weight(1f)) { YtImport.kind = "playlists" }
                    }
                    Spacer(Modifier.height(10.dp))
                    DButton({ YtImport.search(ctx) }, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                        Ic(Icons.Filled.Search, 22.dp); Cond("Search YouTube Music", 19.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    SectionLabel("Or open a link")
                    TextBox(YtImport.url, { YtImport.url = it }, "Playlist, album or song link", onGo = { YtImport.openLink(ctx) })
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DButton({
                            clipboard.getText()?.text?.let { t -> YtImport.url = YtImport.extractUrl(t) ?: t.trim() }
                        }, Modifier.weight(1f)) { Ic(Icons.Filled.ContentPaste, 22.dp); Cond("Paste", 19.sp) }
                        DButton({ YtImport.openLink(ctx) }, Modifier.weight(1f)) { Cond("Open link", 19.sp) }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (YtImport.jobs.isNotEmpty()) item { Downloads() }


                if (YtImport.hits.isNotEmpty()) {
                    item { SectionLabel("Results") }
                    items(YtImport.hits, key = { it.url }) { h ->
                        StripeRow(
                            if (h.isSong) Pal.Border else Pal.Blue, h.title, h.sub,
                            onClick = { YtImport.openHit(ctx, h) },
                            leading = { NetThumb(h.thumb) },
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Body(if (YtImport.ytdlpVersion.isNotBlank()) "yt-dlp ${YtImport.ytdlpVersion}" else "yt-dlp", 13.sp, Modifier.weight(1f))
                    DButton({ YtImport.update(ctx) }, minHeight = 44.dp) {
                        if (YtImport.updating) CircularProgressIndicator(Modifier.size(18.dp), color = Pal.Ink, strokeWidth = 2.dp)
                        Cond("Update yt-dlp", 16.sp)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** The download queue: what's downloading now, and a folded list of finished albums. */
@Composable
private fun Downloads() {
    var showDone by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val active = YtImport.activeJobs
    val done = YtImport.finishedJobs
    if (active.isNotEmpty()) {
        val total = YtImport.activeTotal
        val finished = YtImport.finished
        Panel(Pal.Red) {
            Cond("Downloading · $finished of $total", 21.sp, color = Pal.Ink)
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = {
                    if (total == 0) 0f
                    else (finished + YtImport.state.filter { it.value == ItemState.Downloading }.keys
                        .sumOf { (YtImport.progress[it] ?: 0f).toDouble() }.toFloat()) / total
                },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                color = Pal.Red, trackColor = Pal.Line,
            )
            YtImport.state.filter { it.value == ItemState.Downloading }.keys.forEach { id ->
                Body("↓ ${YtImport.titles[id].orEmpty()}", 14.sp, Modifier.padding(top = 6.dp), color = Pal.Ink, maxLines = 1)
            }
            Spacer(Modifier.height(10.dp))
            active.forEach { j -> JobRow(j, faded = false) }
            DButton({ YtImport.stop() }, Modifier.fillMaxWidth(), minHeight = 48.dp) { Cond("Stop all", 18.sp) }
        }
    }
    if (done.isNotEmpty()) {
        DButton(
            { showDone = !showDone }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
            bg = Pal.White, fg = Pal.Dim, border = Pal.Line, minHeight = 44.dp,
        ) {
            Ic(if (showDone) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, 22.dp)
            Cond("Finished · ${done.size}", 17.sp)
        }
        if (showDone) done.forEach { j -> JobRow(j, faded = true) }
    }
}

@Composable
private fun JobRow(j: YtJob, faded: Boolean) {
    val d = j.ids.count { YtImport.state[it] in setOf(ItemState.Done, ItemState.Had, ItemState.Failed) }
    val failed = j.ids.count { YtImport.state[it] == ItemState.Failed }
    StripeRow(
        if (faded) (if (failed > 0) Pal.Red else Pal.Line) else Pal.Red,
        j.collection.title.ifBlank { j.folder },
        (if (faded) "${j.ids.size - failed} added" + (if (failed > 0) " · $failed failed" else "") else "$d of ${j.ids.size}") + " · ${j.folder}",
        onClick = { YtImport.skip.clear(); YtImport.folderName = j.folder; YtImport.view = j.collection },
        tint = if (faded) Pal.Card else Pal.White,
        leading = { if (j.collection.cover.isNotBlank()) NetThumb(j.collection.cover, 48.dp) },
    )
}

@Composable
private fun EntryRow(e: YtEntry, editable: Boolean) {
    val st = YtImport.state[e.id]
    val on = YtImport.skip[e.id] != true
    val sub = when (st) {
        ItemState.Queued -> "Waiting"
        ItemState.Downloading -> "Downloading ${((YtImport.progress[e.id] ?: 0f) * 100).toInt()}%"
        ItemState.Done -> "In your library"
        ItemState.Had -> "Already downloaded"
        ItemState.Failed -> "Failed · tap Download to retry"
        null -> listOfNotNull(e.artist.ifBlank { null }, if (e.durationSec > 0) fmt(e.durationSec * 1000L) else null).joinToString(" · ")
    }
    StripeRow(
        when (st) {
            ItemState.Done, ItemState.Had -> Pal.Green
            ItemState.Failed -> Pal.Red
            ItemState.Downloading, ItemState.Queued -> Pal.Amber
            null -> if (on) Pal.Green else Pal.Border
        },
        e.title, sub,
        onClick = { if (editable && st == null) YtImport.skip[e.id] = on },
        leading = {
            val (icon, tint) = when (st) {
                ItemState.Done, ItemState.Had -> Icons.Filled.CheckCircle to Pal.Green
                ItemState.Failed -> Icons.Filled.ErrorOutline to Pal.Red
                ItemState.Queued -> Icons.Filled.Schedule to Pal.Amber
                ItemState.Downloading -> Icons.Filled.Download to Pal.Amber
                null -> (if (on) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank) to (if (on) Pal.Green else Pal.Dim)
            }
            Icon(icon, null, Modifier.size(28.dp), tint = tint)
        },
    )
}

/** Long-press menu on a song: look up its album or artist on YouTube Music, or fix its credits. */
@Composable
fun SongMenu(t: Track, c: androidx.media3.session.MediaController?, onDismiss: () -> Unit, onFixCredits: (() -> Unit)?) {
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Pal.White)
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumb(t, 56.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Cond(t.title, 20.sp, color = Pal.Ink, maxLines = 2)
                    Body(t.shownArtist, 15.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(14.dp))
            if (c != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DButton({ QueueOps.playNext(c, t); onDismiss() }, Modifier.weight(1f), bg = Pal.GreenTint, fg = Pal.GreenInk, border = Pal.Green) {
                        Cond("Play next", 18.sp)
                    }
                    DButton({ QueueOps.addToQueue(c, t); onDismiss() }, Modifier.weight(1f)) { Cond("Add to queue", 18.sp) }
                }
                Spacer(Modifier.height(8.dp))
            }
            val artist = if (Library.needsCredits(t)) "" else t.shownArtist
            if (t.album.isNotBlank()) {
                DButton({ YtImport.goToAlbum(ctx, artist, t.album); onDismiss() }, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                    Cond("Go to album · ${t.album}", 18.sp)
                }
                Spacer(Modifier.height(8.dp))
            } else if (artist.isNotBlank()) {
                DButton({ YtImport.searchFor(ctx, "$artist ${t.title}"); onDismiss() }, Modifier.fillMaxWidth()) {
                    Cond("Find its album on YouTube Music", 18.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
            if (artist.isNotBlank()) {
                DButton({ YtImport.searchFor(ctx, artist); onDismiss() }, Modifier.fillMaxWidth()) {
                    Cond("More albums by $artist", 18.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
            DButton({ YtImport.searchFor(ctx, t.title, "songs"); onDismiss() }, Modifier.fillMaxWidth()) {
                Cond("Search this song", 18.sp)
            }
            if (onFixCredits != null) {
                Spacer(Modifier.height(8.dp))
                DButton({ onDismiss(); onFixCredits() }, Modifier.fillMaxWidth()) { Cond("Fix credits", 18.sp) }
            }
        }
    }
}
