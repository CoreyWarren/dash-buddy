package com.coreywarren.dashbuddy

import androidx.compose.ui.layout.onSizeChanged

import androidx.compose.ui.layout.boundsInRoot

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.ui.draw.shadow

import androidx.compose.ui.layout.positionInRoot

import androidx.compose.ui.layout.onGloballyPositioned

import kotlinx.coroutines.launch

import androidx.compose.ui.draw.blur

import androidx.compose.foundation.layout.offset

import androidx.compose.ui.graphics.asAndroidBitmap

import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max

/** Now Playing, coloured from the song's cover art when that's turned on. */
@Composable
fun NowPlayingScreen(c: MediaController?, s: PState, onBack: () -> Unit) {
    val colors = if (Hub.coverTheme && s.mediaId.isNotBlank()) ThemeStore.get(s.mediaId) else null
    val theme = rememberSongTheme(colors)
    // Glass: smoked dark over dark covers, clear over light ones (judged from the cover's saved colours).
    var coverLum = 0.8f
    val glassMode = when {
        Hub.npStyle != 1 -> GlassMode.None
        else -> {
            val st = colors
            val n = st?.firstOrNull() ?: 0
            if (st != null && n in 1..5) {
                val cs = st.subList(1, 1 + n); val ws = st.drop(1 + n).take(n)
                var lum = 0f; var tot = 0f
                cs.forEachIndexed { i, c ->
                    val w = (ws.getOrNull(i) ?: 1).toFloat()
                    val r = ((c shr 16) and 255) / 255f; val g = ((c shr 8) and 255) / 255f; val b = (c and 255) / 255f
                    lum += (0.2126f * r + 0.7152f * g + 0.0722f * b) * w; tot += w
                }
                coverLum = lum / tot.coerceAtLeast(1f)
                if (coverLum < 0.42f) GlassMode.Dark else GlassMode.Light
            } else GlassMode.Light
        }
    }
    androidx.compose.runtime.SideEffect { NowGlass.theme = theme; NowGlass.mode = glassMode; NowGlass.lum = coverLum }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { NowGlass.mode = GlassMode.None } }
    androidx.compose.runtime.CompositionLocalProvider(LocalSongTheme provides theme, LocalGlass provides glassMode) {
        NowPlayingContent(c, s, onBack)
    }
}

@Suppress("DEPRECATION")
@Composable
private fun NowPlayingContent(c: MediaController?, s: PState, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var say by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) } // "A" or "B"
    var confirmMove by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var menuLoop by remember { mutableStateOf<SavedLoop?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var padTier by remember { mutableStateOf<Int?>(null) }
    var showQueue by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    val artPick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val ok = s.mediaId.isNotBlank() && runCatching { ArtStore.set(ctx, s.artKey, uri) }.isSuccess
            // New cover, new colours.
            if (ok) ThemeStore.clear(s.mediaId)
            say = if (ok) "" else "Couldn't read that picture."
        }
    }
    // The cover, tagged with the song it belongs to. While a new song's cover is loading, the old
    // one must never be mistaken for it (that's how songs used to get the previous song's colours).
    val loaded by produceState<Pair<String, ImageBitmap?>?>(null, s.mediaId, s.artKey, ArtStore.version) {
        val id = s.mediaId
        val key = s.artKey
        val bmp = withContext(Dispatchers.IO) {
            if (id.isBlank()) null
            else runCatching { ArtStore.load(ctx, key, id, 1200)?.asImageBitmap() }.getOrNull()
        }
        value = id to bmp
    }
    val art = loaded?.second
    androidx.compose.runtime.SideEffect { NowGlass.art = art }
    // Work out this song's cover colours once, the first time it's playing here, and keep them.
    LaunchedEffect(loaded) {
        val (id, a) = loaded ?: return@LaunchedEffect
        if (a == null || id != s.mediaId) return@LaunchedEffect
        if (!Hub.coverTheme || id.isBlank() || ThemeStore.get(id) != null) return@LaunchedEffect
        val found = withContext(Dispatchers.Default) { runCatching { ThemeStore.extract(a.asAndroidBitmap()) }.getOrNull() }
        if (found != null && s.mediaId == id) {
            ThemeStore.put(id, found)
            DebugLog.log("ui", "colours picked for " + s.title)
        }
    }

    if (!s.hasItem) {
        EmptyNowPlaying(onBack)
        return
    }
    // In landscape the queue is its own screen; in portrait it's the Up next sheet.
    val landscapeNow = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    if (showQueue && landscapeNow) {
        QueueScreen(c, s, onClose = { showQueue = false })
        return
    }
    // Like YouTube Music: at the top of the page, swipe down anywhere to go back.
    val pull = rememberPullDown(startHidden = true)
    LaunchedEffect(Unit) { pull.enter() }
    androidx.compose.runtime.DisposableEffect(pull) {
        NowFade.state = pull
        onDispose { if (NowFade.state === pull) NowFade.state = null }
    }

    val dur = s.duration
    val pos = s.position

    fun seek(ms: Long) {
        val t = ms.coerceIn(0L, max(0L, dur))
        c?.seekTo(t)
        s.position = t
    }

    fun playPause() {
        DebugLog.log("ui", "play/pause pressed: connected=${c != null} " + DebugLog.describe(c))
        val cc = c ?: return
        // After an error or at the end, the player has to be woken up before it will play again.
        if (!cc.isPlaying) {
            if (cc.playbackState == Player.STATE_IDLE) cc.prepare()
            if (cc.playbackState == Player.STATE_ENDED) cc.seekTo(0)
        }
        if (cc.isPlaying || Hub.counting) {
            Hub.cancelCount(); cc.pause()
        } else if (Hub.mode == LoopMode.Loop && Hub.ciN > 0) {
            Hub.countIn { cc.play() }
        } else cc.play()
    }

    fun skip(dir: Int) {
        val looping = Hub.mode == LoopMode.Loop
        val lo = if (looping) Hub.a ?: 0L else 0L
        val hi = if (looping) Hub.b ?: dur else dur
        if (hi <= lo) return
        seek((s.position + dir * Hub.SKIP_MS).coerceIn(lo, hi))
    }

    /** Moves A or B, keeping A before B. Returns the value actually used. */
    fun setMarker(isA: Boolean, ms: Long): Long {
        return if (isA) {
            val hi = max(0L, (Hub.b ?: dur) - 50)
            ms.coerceIn(0L, hi).also { Hub.a = it }
        } else {
            val lo = (Hub.a ?: 0L) + 50
            ms.coerceIn(lo, max(lo, dur)).also { Hub.b = it }
        }
    }

    fun loadLoop(l: SavedLoop) {
        Hub.cancelCount()
        Hub.a = l.a; Hub.b = l.b; Hub.mode = LoopMode.Loop
        editing = null; menuLoop = null; confirmDelete = false
        c?.pause()
        seek(l.a)
        say = ""
    }

    val rangeEnd: Long? = when (Hub.mode) {
        LoopMode.Loop -> Hub.b
        LoopMode.SetB -> Hub.a?.let { max(it, pos) }
        LoopMode.Idle -> null
    }

    val pulse = rememberInfiniteTransition(label = "pulse")
    val pulseColor by pulse.animateColor(Pal.BlueTint, Pal.Range, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "setB")

    val controls: @Composable () -> Unit = {
        Spacer(Modifier.height(10.dp))
        // Hold the title for the song menu; tap the artist or album to go to it, hold for more.
        var showMenu by remember { mutableStateOf(false) }
        var showArtistMenu by remember { mutableStateOf(false) }
        var menuArtist by remember { mutableStateOf<String?>(null) }
        var showAlbumMenu by remember { mutableStateOf(false) }
        val cur = Library.tracks.firstOrNull { it.uri == s.mediaId }
        // Long titles and names scroll sideways, like a car radio.
        val condStyle = { size: androidx.compose.ui.unit.TextUnit -> androidx.compose.ui.text.TextStyle(fontFamily = BarlowCond, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = size * HEADING_SCALE, lineHeight = size * HEADING_SCALE * 1.25f) }
        val bodyStyle = androidx.compose.ui.text.TextStyle(fontFamily = Barlow, fontSize = 17.sp)
        Spacer(Modifier.nowPart("title"))
        FancyText(
            s.title.ifBlank { "Untitled" }, "title", condStyle(28.sp), onGlass(Pal.Ink),
            Modifier.fillMaxWidth().marquee().pointerInput(s.mediaId) { detectTapGestures(onLongPress = { showMenu = true }) },
        )
        if (showMenu) {
            if (cur != null) SongMenu(cur, c, onDismiss = { showMenu = false }, onFixCredits = null) else showMenu = false
        }
        if (showArtistMenu) {
            val name = menuArtist ?: cur?.artistNames?.firstOrNull()
            val list = if (name == null) emptyList() else Library.tracks.filter { name in it.artistNames }
            if (cur != null && name != null && list.isNotEmpty()) ArtistMenu(name, list, c, onDismiss = { showArtistMenu = false }, onOpenNow = {})
            else showArtistMenu = false
        }
        if (showAlbumMenu) {
            val al = cur?.let { t -> Library.albumsOf(Library.tracks.filter { it.albumKey == t.albumKey }).firstOrNull() }
            if (al != null) AlbumMenu(al, c, onDismiss = { showAlbumMenu = false }, onOpenNow = {}) else showAlbumMenu = false
        }
        Row(Modifier.fillMaxWidth().marquee()) {
            // Each artist is tapped on its own: tap opens that artist, hold opens its menu.
            val shownNames = splitArtists(s.artist.ifBlank { cur?.groupArtist.orEmpty() })
            shownNames.forEachIndexed { i, n ->
                if (i > 0) FancyText(", ", "artist", bodyStyle, onGlass(Pal.Dim))
                FancyText(
                    n, "artist", bodyStyle, onGlass(Pal.Dim),
                    Modifier.pointerInput(s.mediaId, n) {
                        fun target(): String? = cur?.let { t -> if (Library.tracks.any { n in it.artistNames }) n else t.artistNames.firstOrNull() }
                        detectTapGestures(
                            onTap = { target()?.let { if (it != "Unknown artist") LibNav.showArtist(it) } },
                            onLongPress = { menuArtist = target(); showArtistMenu = true },
                        )
                    },
                )
            }
            if (s.album.isNotBlank()) {
                FancyText("  ·  ", "artist", bodyStyle, onGlass(Pal.Dim))
                FancyText(
                    s.album, "album", bodyStyle, onGlass(Pal.Blue),
                    Modifier.pointerInput(s.mediaId) {
                        detectTapGestures(
                            onTap = { cur?.let { LibNav.showAlbum(it.albumKey) } },
                            onLongPress = { showAlbumMenu = true },
                        )
                    },
                )
            }
        }

        Spacer(Modifier.nowPart("timeline"))
        InvertLayer(invertStrength("timeline")) {
        PrecisionSeekBar(
            modifier = pull.exclude(),
            position = pos, duration = dur, a = Hub.a, b = Hub.b, rangeEnd = rangeEnd, vibrate = Hub.vibrate,
            onScrub = { c?.seekTo(it) },
            onRelease = { seek(it) },
        )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            FancyText(fmt(pos, 2), "time", condStyle(26.sp), onGlass(Pal.Ink))
            Spacer(Modifier.weight(1f))
            if (Hub.countShown > 0) Cond("${Hub.countShown}", 32.sp, color = Pal.GreenInk)
            Spacer(Modifier.weight(1f))
            FancyText("-" + fmt(dur - pos), "time", condStyle(22.sp), onGlass(Pal.Dim))
        }
        // Messages appear only when there's something to say, so the buttons stay put.
        if (say.isNotBlank()) Body(say, 14.sp, Modifier.padding(top = 2.dp), maxLines = 2)
        if (s.error.isNotBlank()) Body(s.error, 14.sp, Modifier.padding(top = 2.dp), color = Pal.RedInk, maxLines = 3)
        Spacer(Modifier.height(8.dp))

        // Previous, play, next
        Spacer(Modifier.nowPart("buttons"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DButton({
                val cc = c ?: return@DButton
                when {
                    Hub.mode == LoopMode.Loop -> { seek(Hub.a ?: 0L) }
                    pos > 3000 || !cc.hasPreviousMediaItem() -> seek(0)
                    else -> cc.seekToPreviousMediaItem()
                }
            }, Modifier.weight(1f), minHeight = 72.dp, desc = "Previous") { Ic(Icons.Filled.SkipPrevious, 38.dp) }
            DButton(
                { playPause() }, Modifier.weight(1.3f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink, minHeight = 72.dp,
                desc = if (s.playing || Hub.counting) "Pause" else "Play",
                onLongClick = { options = true },
            ) { ShadowIc(if (s.playing || Hub.counting) Icons.Filled.Pause else Icons.Filled.PlayArrow, 46.dp) }
            DButton({
                val cc = c ?: return@DButton
                if (cc.hasNextMediaItem()) cc.seekToNextMediaItem() else say = "This is the last song in the queue."
            }, Modifier.weight(1f), minHeight = 72.dp, desc = "Next") { Ic(Icons.Filled.SkipNext, 38.dp) }
        }
        Spacer(Modifier.height(10.dp))

        Spacer(Modifier.nowPart("toggles"))
        // Shuffle, repeat, the queue and Add to playlist
        var addToPlaylist by remember { mutableStateOf(false) }
        if (addToPlaylist) {
            val t = Library.tracks.firstOrNull { it.uri == s.mediaId }
            if (t != null) AddToPlaylistDialog(listOf(t), onDismiss = { addToPlaylist = false }) else addToPlaylist = false
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val shuf = QueueOps.shuffled
            SmallToggle(Icons.Filled.Shuffle, "Shuffle", shuf, Modifier.weight(1f), toggle = true) { QueueOps.setShuffle(c, !shuf) }
            SmallToggle(Icons.Filled.QueueMusic, "Queue", false, Modifier.weight(1f)) { showQueue = true }
            SmallToggle(Icons.Filled.PlaylistAdd, "Playlist", false, Modifier.weight(1f).onGloballyPositioned {
                // Pop-ups about adding to a playlist rise from just above this button.
                NowParts.playlistBtn = it.positionInRoot() + androidx.compose.ui.geometry.Offset(it.size.width / 2f, 0f)
            }) { Popups.anchor = NowParts.playlistBtn; addToPlaylist = true }
            val rep = s.repeat
            SmallToggle(
                if (rep == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                when (rep) { Player.REPEAT_MODE_ALL -> "Repeat all"; Player.REPEAT_MODE_ONE -> "Repeat one"; else -> "Repeat" },
                rep != Player.REPEAT_MODE_OFF, Modifier.weight(1f), toggle = true,
            ) {
                c?.repeatMode = when (rep) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // Loop controls
        when (Hub.mode) {
            LoopMode.Idle -> DButton(
                {
                    Hub.a = pos; Hub.b = null; Hub.mode = LoopMode.SetB; editing = null
                    say = ""
                },
                Modifier.fillMaxWidth(), onLongClick = { options = true },
            ) { Ic(Icons.Filled.RepeatOne, 26.dp); Cond("Set loop (A at needle)", 21.sp) }

            LoopMode.SetB -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({ editing = if (editing == "A") null else "A"; confirmMove = false }, Modifier.weight(1f),
                        bg = Pal.Red, fg = Pal.White, border = Pal.Red, onLongClick = { options = true }) {
                        Cond("A ${fmt(Hub.a ?: 0L, 2)}", 21.sp)
                    }
                    DButton({
                        val a = Hub.a ?: 0L
                        if (pos <= a + 50) {
                            say = "B has to be after A."
                        } else {
                            Hub.b = pos; Hub.mode = LoopMode.Loop
                            c?.pause(); seek(a)
                            say = ""
                        }
                    }, Modifier.weight(1f), bg = pulseColor, fg = Pal.BlueInk, border = Pal.Blue, onLongClick = { options = true }) {
                        Cond("Set B here", 21.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                DButton({ Hub.exitLoop(); editing = null; say = "" }, Modifier.fillMaxWidth(), minHeight = 48.dp) {
                    Cond("Cancel loop", 17.sp)
                }
            }

            LoopMode.Loop -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({ editing = if (editing == "A") null else "A"; confirmMove = false }, Modifier.weight(1f),
                        bg = Pal.Red, fg = Pal.White, border = Pal.Red, onLongClick = { options = true }) {
                        Cond("A ${fmt(Hub.a ?: 0L, 2)}", 21.sp)
                    }
                    DButton({ editing = if (editing == "B") null else "B"; confirmMove = false }, Modifier.weight(1f),
                        bg = Pal.Blue, fg = Pal.White, border = Pal.Blue, onLongClick = { options = true }) {
                        Cond("B ${fmt(Hub.b ?: 0L, 2)}", 21.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({
                        val a = Hub.a; val b = Hub.b
                        if (a != null && b != null && s.mediaId.isNotEmpty()) {
                            val l = LoopStore.add(s.mediaId, a, b)
                            say = ""
                        }
                    }, Modifier.weight(1f), onLongClick = { options = true }) {
                        Ic(Icons.Filled.BookmarkAdd, 24.dp); Cond("Save loop", 19.sp)
                    }
                    DButton({ Hub.exitLoop(); editing = null; say = "" }, Modifier.weight(1f), onLongClick = { options = true }) {
                        Ic(Icons.Filled.Close, 24.dp); Cond("Exit loop", 19.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (options) LoopOptions(onClose = { options = false }, onChanged = { Hub.save(ctx) })

        // Adjust A or B
        val ed = editing
        if (ed != null && Hub.a != null && (ed == "A" || Hub.b != null)) {
            val isA = ed == "A"
            val col = if (isA) Pal.Red else Pal.Blue
            val ink = if (isA) Pal.RedInk else Pal.BlueInk
            val v = (if (isA) Hub.a else Hub.b) ?: 0L
            Panel(col) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Cond("Adjust $ed", 22.sp, Modifier.weight(1f), color = ink)
                    Cond(fmt(v, 3), 30.sp, color = ink)
                }
                padTier?.let { Body(TIER_NAME[it], 13.sp, color = Pal.Ink) }
                ScrubPad(v, col, Hub.vibrate, modifier = pull.exclude(), onChange = { setMarker(isA, it) }, onTier = { padTier = it }, onEnd = { padTier = null })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({ setMarker(isA, v - 100) }, Modifier.weight(1f)) { Cond("− 100 ms", 19.sp) }
                    DButton({ setMarker(isA, v + 100) }, Modifier.weight(1f)) { Cond("+ 100 ms", 19.sp) }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({ setMarker(isA, v - 10) }, Modifier.weight(1f)) { Cond("− 10 ms", 19.sp) }
                    DButton({ setMarker(isA, v + 10) }, Modifier.weight(1f)) { Cond("+ 10 ms", 19.sp) }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({
                        val a = Hub.a ?: 0L
                        seek(if (isA) a else max(a, v - 2000))
                        c?.play()
                    }, Modifier.weight(1f)) {
                        Ic(Icons.Filled.PlayArrow, 22.dp); Cond(if (isA) "Play from A" else "Play into B", 18.sp)
                    }
                    DButton({
                        if (!confirmMove) {
                            confirmMove = true
                        } else {
                            confirmMove = false
                            val ok = if (isA) (Hub.b == null || pos < (Hub.b ?: 0L) - 50) else pos > (Hub.a ?: 0L) + 50
                            if (ok) { setMarker(isA, pos); say = "" }
                            else say = if (isA) "A has to be before B." else "B has to be after A."
                        }
                    }, Modifier.weight(1f)) {
                        Cond(if (confirmMove) "Tap again to confirm" else "Move $ed to needle", 18.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                DButton({ editing = null; confirmMove = false }, Modifier.fillMaxWidth(), minHeight = 48.dp) { Cond("Done", 19.sp) }
            }
        }

        // Saved loops (scroll down to see them)
        Box(Modifier.fillMaxWidth().padding(top = 10.dp).height(1.dp).background(Pal.Line))
        SectionLabel("Saved loops for this track", Modifier.padding(top = 8.dp))
        val loops = LoopStore.list(s.mediaId)
        val menu = menuLoop
        if (menu != null) {
            Panel(Pal.Violet) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Cond(menu.name, 22.sp, Modifier.weight(1f), color = Pal.VioletInk)
                    IconBtn(Icons.Filled.Close, "Close options") { menuLoop = null; confirmDelete = false }
                }
                Body("Made ${menu.madeText}", 13.sp, Modifier.padding(bottom = 8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({ loadLoop(menu) }, Modifier.weight(1f)) { Cond("Load", 19.sp) }
                    DButton({
                        val l = LoopStore.add(s.mediaId, menu.a, menu.b)
                        menuLoop = null; say = ""
                    }, Modifier.weight(1f)) { Cond("Duplicate", 19.sp) }
                }
                Spacer(Modifier.height(10.dp))
                DButton({
                    if (!confirmDelete) confirmDelete = true
                    else {
                        LoopStore.delete(s.mediaId, menu.id)
                        say = ""
                        menuLoop = null; confirmDelete = false
                    }
                }, Modifier.fillMaxWidth(), bg = Pal.White, fg = Pal.RedInk, border = Pal.Red, minHeight = 48.dp) {
                    Cond(if (confirmDelete) "Tap again to delete" else "Delete", 19.sp)
                }
            }
        }
        if (loops.isEmpty()) {
            Body("None yet", 15.sp)
        } else {
            loops.forEach { l ->
                StripeRow(
                    Pal.Violet, l.name,
                    "A ${fmt(l.a, 2)} → B ${fmt(l.b, 2)} · " + String.format(Locale.US, "%.2f s", (l.b - l.a) / 1000.0) + " · ${l.madeText}",
                    onClick = { loadLoop(l) },
                    onLongClick = { menuLoop = l; confirmDelete = false },
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    val changeArt: (@Composable () -> Unit) = {
        IconBtn(Icons.Filled.Palette, "Edit the look") { LookEditor.open = !LookEditor.open; LookEditor.adjust = null; LookEditor.presets = false }
        if (art != null) IconBtn(Icons.Filled.AddPhotoAlternate, "Change artwork") { artPick.launch("image/*") }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LookEditor.open = false; LookEditor.adjust = null; LookEditor.presets = false; GlassSettings.preview.clear() } }

    val portraitScroll = rememberScrollState()
    val landScroll = rememberScrollState()
    // Tapping Now playing again: close the queue and scroll back to the top.
    LaunchedEffect(LibNav.nowTopTick) {
        if (LibNav.nowTopTick == 0) return@LaunchedEffect
        showQueue = false
        launch { portraitScroll.animateScrollTo(0) }
        landScroll.animateScrollTo(0)
    }
    // Glass: the page background (blurred cover, colour pattern, haze, page tint) behind the page.
    // It stays put and fades as the page is swiped away.
    if (LocalGlass.current != GlassMode.None) GlassScene(
        Modifier.fillMaxSize().graphicsLayer { alpha = 1f - pull.fraction() },
        page = true,
    )
    Box(
        Modifier.fillMaxSize().pullDownToClose(
            pull, if (landscape) landScroll else portraitScroll, enabled = !showQueue && !LookEditor.open, onClose = onBack,
        ).then(if (LocalGlass.current == GlassMode.None) Modifier.background(Pal.White) else Modifier)
    ) {
        // In Glass, the page background (blurred cover and colour field) is drawn behind this page by App.
        Column(Modifier.fillMaxSize()) {
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Artwork(
                    art, onAdd = { artPick.launch("image/*") }, onSkip = { skip(it) },
                    modifier = Modifier.fillMaxHeight().padding(12.dp).aspectRatio(1f, matchHeightConstraintsFirst = true),
                )
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(landScroll).padding(end = 16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconBtn(Icons.Filled.KeyboardArrowDown, "Back to library", 32.dp, onBack)
                        Spacer(Modifier.weight(1f))
                        changeArt()
                    }
                    controls()
                }
            }
        } else {
            ScreenHeader(
                "Now playing",
                left = { IconBtn(Icons.Filled.KeyboardArrowDown, "Back to library", 32.dp, onBack) },
                right = { changeArt() },
            )
            Box(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = SHEET_BAR)) {
                    // The artwork shrinks if needed so everything down to Shuffle and Repeat fits on screen.
                    // About 350 dp is needed below the artwork for the title, seek bar and buttons.
                    val artSize = minOf(maxWidth - 32.dp, maxHeight - 366.dp).coerceAtLeast(160.dp)
                    androidx.compose.runtime.SideEffect { NowParts.scroll = portraitScroll }
                    Column(Modifier.fillMaxSize().verticalScroll(portraitScroll).padding(horizontal = 16.dp)) {
                        Spacer(Modifier.height(12.dp).nowPart("cover"))
                        Artwork(
                            art, onAdd = { artPick.launch("image/*") }, onSkip = { skip(it) },
                            modifier = Modifier.size(artSize).align(Alignment.CenterHorizontally),
                        )
                        controls()
                    }
                }
                QueueSheet(c, s, open = showQueue, onOpenChange = { showQueue = it })
            }
        }
    }
    }
}

@Composable
private fun LoopOptions(onClose: () -> Unit, onChanged: () -> Unit) {
    Panel(Pal.Green) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Cond("Loop options", 22.sp, Modifier.weight(1f), color = Pal.GreenInk)
            IconBtn(Icons.Filled.Close, "Close options", onClick = onClose)
        }
        SectionLabel("Count-in")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("Off", Hub.ciN == 0, Modifier.weight(1f)) { Hub.ciN = 0; onChanged() }
            Chip("2 clicks", Hub.ciN == 2, Modifier.weight(1f)) { Hub.ciN = 2; onChanged() }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("4 clicks", Hub.ciN == 4, Modifier.weight(1f)) { Hub.ciN = 4; onChanged() }
            Chip("8 clicks", Hub.ciN == 8, Modifier.weight(1f)) { Hub.ciN = 8; onChanged() }
        }
        SectionLabel("Tempo")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            DButton({ Hub.bpm = (Hub.bpm - 5).coerceAtLeast(40); onChanged() }, Modifier.width(64.dp), desc = "Slower") { Cond("−", 26.sp) }
            Cond("${Hub.bpm} BPM", 26.sp, Modifier.weight(1f), color = Pal.Ink, align = androidx.compose.ui.text.style.TextAlign.Center)
            DButton({ Hub.bpm = (Hub.bpm + 5).coerceAtMost(240); onChanged() }, Modifier.width(64.dp), desc = "Faster") { Cond("+", 26.sp) }
        }
        SectionLabel("Count before")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("First play only", !Hub.ciEvery, Modifier.weight(1f)) { Hub.ciEvery = false; onChanged() }
            Chip("Every repeat", Hub.ciEvery, Modifier.weight(1f)) { Hub.ciEvery = true; onChanged() }
        }
        SectionLabel("Seek bar")
        Chip("Vibrate on speed change", Hub.vibrate, Modifier.fillMaxWidth()) { Hub.vibrate = !Hub.vibrate; onChanged() }
    }
}

/** Square artwork. Double-tap the left half to go back, the right half to go forward; keep tapping to add more. */
@Composable
private fun Artwork(art: ImageBitmap?, onAdd: () -> Unit, onSkip: (Int) -> Unit, modifier: Modifier) {
    val skipCb by rememberUpdatedState(onSkip)
    var lastTap by remember { mutableLongStateOf(0L) }
    var lastSide by remember { mutableIntStateOf(0) }
    var lastPos by remember { mutableStateOf(Offset.Zero) }
    var chainSide by remember { mutableIntStateOf(0) }
    var chainT by remember { mutableLongStateOf(0L) }
    var chainSum by remember { mutableIntStateOf(0) }
    var flashSide by remember { mutableIntStateOf(0) }
    var flashSecs by remember { mutableIntStateOf(0) }
    var flashKey by remember { mutableIntStateOf(0) }
    // The flash itself is drawn over the whole screen (SkipFlashLayer); this hands it the tap.
    LaunchedEffect(flashKey) {
        if (flashKey > 0) { SkipFlash.side = flashSide; SkipFlash.secs = flashSecs; SkipFlash.key++ }
    }
    val step = (Hub.SKIP_MS / 1000).toInt()
    val shape = RoundedCornerShape(Hub.bigRadius().dp)

    Box(
        modifier
            .then(
                if (GlassSettings["artShadow"] > 0) Modifier.shadow(GlassSettings["artShadow"].dp, shape, clip = false) else Modifier
            )
            .onGloballyPositioned { SkipFlash.cover = it.boundsInRoot() }
            .clip(shape)
            .background(Pal.Card)
            .then(artOutline(shape))
            .pointerInput(Unit) {
                detectTapGestures(onTap = { o ->
                    val side = if (o.x < size.width / 2f) -1 else 1
                    val now = SystemClock.uptimeMillis()
                    if (chainSide == side && now - chainT < 700) {
                        chainT = now; chainSum += step
                        skipCb(side); flashSide = side; flashSecs = chainSum; flashKey++
                    } else if (lastSide == side && now - lastTap < 320 && (o - lastPos).getDistance() < 150f) {
                        lastSide = 0; chainSide = side; chainT = now; chainSum = step
                        skipCb(side); flashSide = side; flashSecs = step; flashKey++
                    } else {
                        lastSide = side; lastTap = now; lastPos = o; chainSide = 0
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(art, "Artwork", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            AddArtBox(onAdd)
        }
    }
}

/** The last skip tap on the cover, for the flash drawn over the whole screen. */
object SkipFlash {
    var side by androidx.compose.runtime.mutableIntStateOf(0)
    var secs by androidx.compose.runtime.mutableIntStateOf(0)
    var key by androidx.compose.runtime.mutableIntStateOf(0)
    var cover = androidx.compose.ui.geometry.Rect.Zero
}

/**
 * The skip flash, YouTube style: a curved wedge reaching from the screen edge on the tapped side
 * to a little short of the cover's middle, strongest at its curved tip and fading out well before
 * the edge, a little taller than the cover. Shows the seconds skipped.
 */
@Composable
fun SkipFlashLayer() {
    val side = SkipFlash.side
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(SkipFlash.key) {
        if (SkipFlash.key == 0) return@LaunchedEffect
        a.snapTo(0f)
        a.animateTo(1f, androidx.compose.animation.core.tween(90))
        delay(420)
        a.animateTo(0f, androidx.compose.animation.core.tween(300))
        SkipFlash.side = 0
    }
    if (side == 0) return
    val r = SkipFlash.cover
    if (r.width <= 0f) return
    val left = side < 0
    val col = if (NowGlass.lum < 0.5f) Color.White else Color.Black
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val top = r.top - r.height * 0.1f
        val bot = r.bottom + r.height * 0.1f
        val tip = w * 0.40f          // how far in the wedge reaches
        val rx = w * 0.35f           // the curve of its tip
        val base = tip - rx
        val path = androidx.compose.ui.graphics.Path().apply {
            if (left) {
                moveTo(0f, top); lineTo(base, top)
                arcTo(androidx.compose.ui.geometry.Rect(base - rx, top, base + rx, bot), -90f, 180f, false)
                lineTo(0f, bot); close()
            } else {
                moveTo(w, top); lineTo(w - base, top)
                arcTo(androidx.compose.ui.geometry.Rect(w - base - rx, top, w - base + rx, bot), -90f, -180f, false)
                lineTo(w, bot); close()
            }
        }
        val strong = col.copy(alpha = (if (col == Color.White) 0.5f else 0.32f) * a.value)
        // Fades out sooner: gone by about 60% of the way to the edge.
        val brush = if (left) androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to Color.Transparent, 0.4f to Color.Transparent, 0.75f to strong.copy(alpha = strong.alpha * 0.6f), 1f to strong,
            startX = 0f, endX = tip,
        ) else androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to strong, 0.25f to strong.copy(alpha = strong.alpha * 0.6f), 0.6f to Color.Transparent, 1f to Color.Transparent,
            startX = w - tip, endX = w,
        )
        drawPath(path, brush)
    }
    // The seconds skipped, in the strong part of the wedge.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val sz = remember { intArrayOf(0, 0) }
    Box(
        Modifier
            .onSizeChanged { sz[0] = it.width; sz[1] = it.height }
            .offset {
                val cx = if (left) r.left + r.width * 0.2f else r.right - r.width * 0.2f
                androidx.compose.ui.unit.IntOffset((cx - sz[0] / 2f).toInt(), (r.center.y - sz[1] / 2f).toInt())
            }
            .graphicsLayer { alpha = a.value }
            .clip(RoundedCornerShape(50)).background(Pal.Ink).padding(horizontal = 16.dp, vertical = 6.dp)
    ) { Cond((if (left) "−" else "+") + "${SkipFlash.secs} s", 26.sp, color = Pal.White) }
}

@Composable
private fun AddArtBox(onAdd: () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides Pal.Dim) {
        Column(
            Modifier
                .fillMaxWidth(0.58f)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Pal.White)
                .drawBehind {
                    drawRoundRect(
                        Pal.Dim, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f))),
                        cornerRadius = CornerRadius(14.dp.toPx()),
                    )
                }
                .clickable(onClickLabel = "Add artwork", onClick = onAdd)
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Ic(Icons.Filled.AddPhotoAlternate, 48.dp)
            Cond("Add artwork", 21.sp, color = Pal.Dim)
        }
    }
}

@Composable
private fun EmptyNowPlaying(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Pal.White)) {
        ScreenHeader("Now playing")
        Column(Modifier.padding(16.dp)) {
            Panel(Pal.Blue) {
                Cond("Nothing playing yet", 24.sp, color = Pal.Ink)
                Spacer(Modifier.height(6.dp))
                Body("Pick an album, artist or song in Library and it will play here.", 16.sp)
                Spacer(Modifier.height(12.dp))
                DButton(onBack, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                    Ic(Icons.Filled.LibraryMusic, 24.dp); Cond("Go to Library", 20.sp)
                }
            }
        }
    }
}


/** A compact button with the icon above its label, so four fit in a row. */
@Composable
private fun SmallToggle(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, modifier: Modifier, toggle: Boolean = false, onClick: () -> Unit) {
    // Shuffle and Repeat: clearly lit while on (Settings → Look → Buttons), faded while off.
    val lit = toggle && on
    val style = GlassSettings["onStyle"]
    val col = pickColour(GlassSettings["onColor"], GlassSettings["onHue"], LocalSongTheme.current) ?: Color(0xFF22C55E)
    val ink = if (0.2126f * col.red + 0.7152f * col.green + 0.0722f * col.blue > 0.6f) Pal.Ink else Color.White
    val shape = RoundedCornerShape(GlassRadius)
    val content: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (Hub.hideButtonLabels) Ic(icon, 30.dp)
            else { Ic(icon, 24.dp); Cond(label, 15.sp, maxLines = 1) }
        }
    }
    Box(
        modifier.then(if (lit && style == 1) Modifier.drawBehind {
            // A soft coloured glow around the button.
            val r = GlassRadius.toPx()
            for (i in 1..5) {
                val e = i * 2.5f * density
                val feather = GlassSettings["onGlowFeather"] / 100f
                drawRoundRect(col.copy(alpha = 0.18f * (1f - feather * i / 6f)), Offset(-e, -e), androidx.compose.ui.geometry.Size(size.width + 2 * e, size.height + 2 * e),
                    androidx.compose.ui.geometry.CornerRadius(r + e))
            }
        } else Modifier)
    ) {
        DButton(onClick, Modifier.fillMaxWidth(), minHeight = 60.dp, desc = label + if (toggle) (if (on) ", on" else ", off") else "") {
            Box(Modifier.graphicsLayer { alpha = if (toggle && !on) 1f - GlassSettings["offDim"] / 100f else 1f }) { content() }
        }
        if (lit) {
            if (style == 0) Box(
                // Filled: the whole button takes the colour, with the symbol on top.
                Modifier.matchParentSize().clip(shape).background(col.copy(alpha = 0.88f))
                    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent, Color.Black.copy(alpha = 0.12f)))),
                contentAlignment = Alignment.Center,
            ) { CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides ink, LocalGlass provides GlassMode.None) { content() } }
            if (style == 1) Box(Modifier.matchParentSize().border(2.dp, col, shape))
            // The light: a small lit dot in the corner, in every style.
            Box(
                Modifier.align(Alignment.TopEnd).padding(7.dp).size(9.dp)
                    .drawBehind { drawCircle(col.copy(alpha = 0.45f), size.minDimension * 1.1f) }
                    .clip(CircleShape).background(if (style == 0) ink else col)
            )
        }
    }
}


/** An icon with a soft drop shadow under the symbol itself (not the button), when that's turned on. */
@Composable
private fun ShadowIc(icon: androidx.compose.ui.graphics.vector.ImageVector, size: androidx.compose.ui.unit.Dp) {
    Box(contentAlignment = Alignment.Center) {
        if (Hub.playShadow) {
            androidx.compose.material3.Icon(
                icon, null,
                Modifier.size(size).offset(x = 1.5.dp, y = 3.dp).blur(4.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded),
                tint = androidx.compose.ui.graphics.Color.Black.copy(alpha = if (Hub.playStrength > 200) 0.8f else 0.55f),
            )
        }
        Ic(icon, size)
    }
}




/** The cover's outline, from Settings: width, opacity, and colour (automatic, white, black or the cover's own). */
@Composable
private fun artOutline(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val w = GlassSettings["artEdge"]
    if (w <= 0) return Modifier
    val a = GlassSettings["artEdgeAlpha"] / 100f
    val dark = LocalGlass.current == GlassMode.Dark
    val col = when (GlassSettings["artEdgeColor"]) {
        1 -> Color.White
        2 -> Color.Black
        3 -> LocalSongTheme.current?.glowColor() ?: Pal.Line
        else -> if (dark) Color.White else if (LocalGlass.current == GlassMode.Light) Color.White else Pal.Line
    }
    return Modifier.border(w.dp, col.copy(alpha = col.alpha * a), shape)
}
