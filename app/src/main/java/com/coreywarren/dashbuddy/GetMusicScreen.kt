package com.coreywarren.dashbuddy

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.filled.LibraryMusic

import androidx.compose.material.icons.filled.PlaylistAdd

import androidx.compose.material.icons.filled.QueueMusic

import androidx.compose.material.icons.filled.PlaylistPlay

import androidx.compose.material.icons.filled.PlayArrow

import androidx.compose.runtime.mutableStateOf

import androidx.compose.runtime.remember

import androidx.compose.material.icons.filled.SmartDisplay

import androidx.compose.material.icons.filled.ContentCopy

import androidx.compose.material.icons.filled.FolderOpen

import androidx.compose.material.icons.filled.Delete

import androidx.compose.material.icons.filled.Close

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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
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
private fun TextBox(value: String, onChange: (String) -> Unit, hint: String, onGo: (() -> Unit)? = null, endPad: androidx.compose.ui.unit.Dp = 12.dp) {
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
            .padding(start = 12.dp, end = endPad, top = 14.dp, bottom = 14.dp),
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
fun GetMusicScreen(c: androidx.media3.session.MediaController?) {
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
    var hitMenu by remember { mutableStateOf<YtHit?>(null) }
    hitMenu?.let { h -> HitMenu(h, onDismiss = { hitMenu = null }) }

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
        // Search results and each album keep their own scroll position.
        val lists = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        lists.SaveableStateProvider(view?.url ?: "search") {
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
                    val busy = view.entries.count { YtImport.state[it.id] == ItemState.Queued || YtImport.state[it.id] == ItemState.Downloading }
                    if (!YtImport.viewLoading) when {
                        waiting > 0 -> DButton({ download() }, Modifier.fillMaxWidth(), bg = Pal.Amber, fg = Pal.Ink, border = Pal.Amber, minHeight = 64.dp) {
                            Ic(Icons.Filled.Download, 28.dp); Cond("Not downloaded yet · Download $waiting", 22.sp)
                        }
                        // While it downloads: what's left, and one tap to cancel everything from this link.
                        busy > 0 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DButton({}, Modifier.weight(1f), bg = Pal.BlueTint, fg = Pal.BlueInk, border = Pal.Blue, minHeight = 64.dp) {
                                CircularProgressIndicator(Modifier.size(24.dp), color = Pal.BlueInk, strokeWidth = 3.dp); Cond("Downloading · $busy left", 21.sp)
                            }
                            DButton({
                                view.entries.filter { YtImport.state[it.id] == ItemState.Queued || YtImport.state[it.id] == ItemState.Downloading }
                                    .forEach { YtImport.cancel(it.id) }
                            }, bg = Pal.Red, fg = Pal.White, border = Pal.Red, minHeight = 64.dp, desc = "Cancel all downloads from this link") {
                                Ic(Icons.Filled.Close, 26.dp); Cond("Cancel all", 20.sp)
                            }
                        }
                        else -> DButton({}, Modifier.fillMaxWidth(), bg = Pal.GreenTint, fg = Pal.GreenInk, border = Pal.Green, minHeight = 64.dp) {
                            Ic(Icons.Filled.CheckCircle, 28.dp); Cond("All in your library", 22.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                items(view.entries, key = { it.id }) { e -> EntryRow(e, view, c, editable = true) }
            } else {
                // ----- Search, links and downloads -----
                item {
                    // One row, so it stays visible above the keyboard: Paste (or Clear) on the left,
                    // the link field with Open (magnifier) inside it on the right.
                    // A 3-line box between two big buttons: Paste (Clear once there's text) and Open.
                    // A pasted link starts downloading straight away.
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 4.dp)) {
                        val hasText = YtImport.url.isNotEmpty()
                        DButton({
                            if (hasText) YtImport.url = ""
                            else clipboard.getText()?.text?.let { t ->
                                val link = YtImport.extractUrl(t) ?: t.trim()
                                YtImport.url = link
                                if (link.startsWith("http")) YtImport.openLink(ctx, link, auto = true)
                            }
                        }, Modifier.width(72.dp).fillMaxHeight(), minHeight = 96.dp, desc = if (hasText) "Clear" else "Paste and download") {
                            Ic(if (hasText) Icons.Filled.Close else Icons.Filled.ContentPaste, 34.dp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            androidx.compose.foundation.text.BasicTextField(
                                YtImport.url,
                                { t ->
                                    // Pasting with the keyboard (a whole link arriving at once) starts it too.
                                    val was = YtImport.url
                                    YtImport.url = t
                                    if (t.length - was.length > 12) YtImport.extractUrl(t)?.let { YtImport.openLink(ctx, it, auto = true) }
                                },
                                minLines = 3, maxLines = 3,
                                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Barlow, fontSize = 16.sp, color = Pal.Ink, lineHeight = 21.sp),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Go),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { YtImport.openLink(ctx, auto = true) }),
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Pal.White)
                                    .border(2.dp, Pal.Border, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                                decorationBox = { inner ->
                                    Box {
                                        if (YtImport.url.isEmpty()) Body("Paste a song, album or playlist link here:\nmusic.youtube.com/…\nyoutube.com/… or youtu.be/…", 16.sp, color = Pal.Faint, maxLines = 3)
                                        inner()
                                    }
                                },
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        DButton({ YtImport.openLink(ctx, auto = true) }, Modifier.width(72.dp).fillMaxHeight(), minHeight = 96.dp, desc = "Open and download the link") {
                            Ic(Icons.Filled.Search, 34.dp)
                        }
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
                            onLongClick = { hitMenu = h },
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
        Panel(Pal.Blue) {
            Cond("Downloading · $finished of $total", 21.sp, color = Pal.BlueInk)
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = {
                    if (total == 0) 0f
                    else (finished + YtImport.state.filter { it.value == ItemState.Downloading }.keys
                        .sumOf { (YtImport.progress[it] ?: 0f).toDouble() }.toFloat()) / total
                },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                color = Pal.Blue, trackColor = Pal.Line,
            )
            // Each song downloading now, with its own big bar and percentage, readable at a distance.
            YtImport.state.filter { it.value == ItemState.Downloading }.keys.forEach { id ->
                BigProgress(YtImport.titles[id].orEmpty(), YtImport.progress[id] ?: 0f)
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
    var menu by remember { mutableStateOf(false) }
    val added = j.ids.count { YtImport.state[it] == ItemState.Done || YtImport.state[it] == ItemState.Had }
    val d = j.ids.count { YtImport.state[it] in setOf(ItemState.Done, ItemState.Had, ItemState.Failed) }
    val failed = j.ids.count { YtImport.state[it] == ItemState.Failed }
    fun open() { YtImport.skip.clear(); YtImport.folderName = j.folder; YtImport.view = j.collection }
    if (menu) ActionMenu(
        j.collection.title.ifBlank { j.folder }, j.folder, onDismiss = { menu = false },
        items = buildList {
            add(MenuItem("Open", Icons.Filled.FolderOpen) { open() })
            if (!faded) add(MenuItem("Cancel the rest", Icons.Filled.Close, Pal.RedInk) { YtImport.cancelJob(j) })
            else add(MenuItem("Remove from this list", Icons.Filled.Close) { YtImport.removeJob(j) })
        },
    )
    StripeRow(
        if (faded) (if (failed > 0) Pal.Red else Pal.Green) else Pal.Blue,
        j.collection.title.ifBlank { j.folder },
        (if (faded) "$added added" + (if (failed > 0) " · $failed failed" else "") else "$d of ${j.ids.size}") + " · ${j.folder}",
        onClick = { open() },
        onLongClick = { menu = true },
        tint = if (faded) Pal.Card else Pal.BlueTint,
        leading = { if (j.collection.cover.isNotBlank()) NetThumb(j.collection.cover, 48.dp) },
        trailing = { if (!faded) IconBtn(Icons.Filled.Close, "Cancel ${j.collection.title}") { YtImport.cancelJob(j) } },
    )
}

@Composable
private fun EntryRow(e: YtEntry, c: YtCollection, player: androidx.media3.session.MediaController?, editable: Boolean) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val st = YtImport.state[e.id]
    val on = YtImport.skip[e.id] != true
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf(false) }
    // The library song this download became (once the library has picked it up).
    val done = st == ItemState.Done || st == ItemState.Had
    val song = if (done) YtImport.libraryTrack(e.id) else null
    if (addTo && song != null) AddToPlaylistDialog(listOf(song), onDismiss = { addTo = false })
    fun goToSong() {
        if (song != null) LibNav.showSong(song.uri) else YtImport.notInLibraryYet(ctx)
    }
    if (confirmDelete) ConfirmDialog(
        "Delete ${e.title} from your phone?", "It's removed from your music folder and can be downloaded again.", "Delete",
        onDismiss = { confirmDelete = false },
    ) { YtImport.deleteDownload(ctx, e.id) }
    if (menu) ActionMenu(
        e.title, e.artist, onDismiss = { menu = false },
        items = buildList {
            if (song != null) {
                add(MenuItem("Play now", Icons.Filled.PlayArrow) { Library.play(player, listOf(song), 0); LibNav.goNow = true })
                add(MenuItem("Play next", Icons.Filled.PlaylistPlay) { QueueOps.playNext(player, listOf(song)) })
                add(MenuItem("Add to queue", Icons.Filled.QueueMusic) { QueueOps.addToQueue(player, listOf(song)) })
                add(MenuItem("Add to playlist", Icons.Filled.PlaylistAdd) { addTo = true })
                add(MenuItem("Show in your library", Icons.Filled.LibraryMusic) { goToSong() })
            }
            when (st) {
                ItemState.Queued, ItemState.Downloading -> add(MenuItem("Cancel this download", Icons.Filled.Close, Pal.RedInk) { YtImport.cancel(e.id) })
                ItemState.Done -> add(MenuItem("Delete this download", Icons.Filled.Delete, Pal.RedInk) { confirmDelete = true })
                ItemState.Had -> add(MenuItem("Download it again", Icons.Filled.Download) { YtImport.forget(ctx, e.id) })
                ItemState.Failed, null -> add(MenuItem("Download just this song", Icons.Filled.Download) { YtImport.downloadEntry(ctx, c, e) })
            }
            add(MenuItem("Search this song", Icons.Filled.Search) { YtImport.searchFor(ctx, listOf(e.artist, e.title).filter { it.isNotBlank() }.joinToString(" "), "songs") })
            if (e.artist.isNotBlank()) add(MenuItem("More by ${e.artist}", Icons.Filled.Search) { YtImport.searchFor(ctx, e.artist) })
            add(MenuItem("Copy link", Icons.Filled.ContentCopy) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString("https://music.youtube.com/watch?v=${e.id}"))
            })
        },
    )
    val sub = when (st) {
        ItemState.Queued -> "Waiting to download"
        ItemState.Downloading -> "Downloading"
        ItemState.Done -> "In your library"
        ItemState.Had -> "Already downloaded"
        ItemState.Failed -> "Failed · tap Download to retry"
        null -> (if (on) "Not downloaded yet · " else "") +
            listOfNotNull(e.artist.ifBlank { null }, if (e.durationSec > 0) fmt(e.durationSec * 1000L) else null).joinToString(" · ")
    }
    // Each state has its own colour: amber = not downloaded, blue = downloading, green = done, red = failed.
    Column {
    StripeRow(
        when (st) {
            ItemState.Done, ItemState.Had -> Pal.Green
            ItemState.Failed -> Pal.Red
            ItemState.Downloading, ItemState.Queued -> Pal.Blue
            null -> if (on) Pal.Amber else Pal.Border
        },
        e.title, sub,
        onClick = {
            when {
                done -> goToSong()
                editable && st == null -> YtImport.skip[e.id] = on
            }
        },
        onLongClick = { menu = true },
        leading = {
            val (icon, tint) = when (st) {
                ItemState.Done, ItemState.Had -> Icons.Filled.CheckCircle to Pal.Green
                ItemState.Failed -> Icons.Filled.ErrorOutline to Pal.Red
                ItemState.Queued -> Icons.Filled.Schedule to Pal.Blue
                ItemState.Downloading -> Icons.Filled.Download to Pal.Blue
                null -> (if (on) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank) to (if (on) Pal.Amber else Pal.Dim)
            }
            Icon(icon, null, Modifier.size(28.dp), tint = tint)
        },
        // Cancel on the spot while it's waiting or downloading.
        trailing = if (st == ItemState.Queued || st == ItemState.Downloading) {
            { IconBtn(Icons.Filled.Close, "Cancel ${e.title}") { YtImport.cancel(e.id) } }
        } else null,
    )
    if (st == ItemState.Downloading) Box(Modifier.padding(start = 6.dp, bottom = 10.dp)) { BigProgress(null, YtImport.progress[e.id] ?: 0f) }
    }
}

/** A thick bar with a large percentage, easy to read from across the room. */
@Composable
private fun BigProgress(title: String?, p: Float) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (title != null) Body(title, 15.sp, Modifier.weight(1f), color = Pal.Ink, maxLines = 1) else Spacer(Modifier.weight(1f))
            Cond("${(p * 100).toInt()}%", 26.sp, color = Pal.BlueInk)
        }
        LinearProgressIndicator(
            progress = { p.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)),
            color = Pal.Blue, trackColor = Pal.Line,
        )
    }
}

/** Long-press menu on a search result. */
@Composable
private fun HitMenu(h: YtHit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ActionMenu(
        h.title, h.sub, onDismiss = onDismiss, leading = { NetThumb(h.thumb, 56.dp) },
        items = buildList {
            add(MenuItem(if (h.isSong) "Open" else "Open and pick songs", Icons.Filled.FolderOpen) { YtImport.openHit(ctx, h) })
            add(MenuItem(if (h.isSong) "Download" else "Download all", Icons.Filled.Download, Pal.RedInk) { YtImport.downloadHit(ctx, h) })
            if (h.sub.isNotBlank()) {
                add(MenuItem("Albums by ${h.sub}", Icons.Filled.Search) { YtImport.searchFor(ctx, h.sub, "albums") })
                add(MenuItem("Songs by ${h.sub}", Icons.Filled.Search) { YtImport.searchFor(ctx, h.sub, "songs") })
            }
            add(MenuItem("Copy link", Icons.Filled.ContentCopy) { clipboard.setText(androidx.compose.ui.text.AnnotatedString(h.url)) })
            add(MenuItem("Open in YouTube Music", Icons.Filled.SmartDisplay) {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(h.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            })
        },
    )
}
