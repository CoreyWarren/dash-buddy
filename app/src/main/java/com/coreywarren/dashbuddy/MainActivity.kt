package com.coreywarren.dashbuddy

import androidx.compose.material.icons.filled.Home

import androidx.compose.ui.draw.clipToBounds

import androidx.compose.foundation.layout.navigationBarsPadding

import androidx.compose.foundation.layout.imePadding

import androidx.compose.foundation.layout.safeDrawing

import androidx.compose.foundation.layout.only

import androidx.compose.foundation.layout.WindowInsetsSides

import androidx.compose.foundation.layout.windowInsetsPadding

import androidx.compose.ui.graphics.Color

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset

import androidx.compose.foundation.layout.statusBars

import androidx.compose.foundation.layout.WindowInsets

import androidx.compose.foundation.layout.width

import androidx.compose.ui.zIndex

import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep a report of any crash, shown in Settings, so problems can be traced.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                java.io.File(filesDir, "crash.txt").writeText(
                    java.util.Date().toString() + " · Dash Buddy " + runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() +
                        "\n" + android.util.Log.getStackTraceString(e)
                )
            }
            previous?.uncaughtException(t, e)
        }
        val white = android.graphics.Color.WHITE
        // Both system bars are see-through (the app draws what's behind them), so the glass shows
        // under the phone's buttons too. Android's own white backing is turned off.
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(clear, clear),
            navigationBarStyle = SystemBarStyle.light(clear, clear),
        )
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        Hub.load(this)
        LoopStore.init(this)
        Stats.init(this)
        History.init(this)
        ThemeStore.init(this)
        Credits.init(this)
        Library.init(this)
        handleIntent(intent)
        setContent { DashTheme { App(controller) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** A link shared from YouTube or YouTube Music opens the import screen. */
    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_SEND) YtImport.openWith(this, i.getStringExtra(Intent.EXTRA_TEXT))
        else if (i.getBooleanExtra("openImport", false)) YtImport.open = true
    }

    private var attempts = 0
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onStart() {
        super.onStart()
        DebugLog.log("app", "screen started")
        attempts = 0
        connect()
    }

    /**
     * Connects the screen to the background player. If that fails or hangs, the player is restarted
     * and we try again, and the reason is shown on screen and kept in Settings.
     */
    private fun connect() {
        future?.let { MediaController.releaseFuture(it) }
        attempts++
        DebugLog.log("link", "connecting (try $attempts)")
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    DebugLog.log("link", "disconnected from the player")
                    if (this@MainActivity.controller === controller) {
                        this@MainActivity.controller = null
                        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) main.post { connect() }
                    }
                }
            })
            .buildAsync()
        future = f
        val thisTry = attempts
        f.addListener({
            if (future !== f) return@addListener
            val result = runCatching { f.get() }
            result.onSuccess {
                controller = it; PlayerLink.controller = it; PlayerLink.problem = ""; attempts = 0
                DebugLog.log("link", "connected to the player (try $thisTry): " + DebugLog.describe(it))
            }
            result.onFailure { e -> failed(e) }
        }, ContextCompat.getMainExecutor(this))
        // A connection that never answers counts as a failure too.
        main.postDelayed({
            if (future === f && controller == null && attempts == thisTry && !f.isDone) failed(java.util.concurrent.TimeoutException("The player didn't answer"))
        }, 6000)
    }

    private fun failed(e: Throwable) {
        val cause = generateSequence(e) { it.cause }.last()
        DebugLog.log("link", "connection failed (try $attempts): $cause")
        PlayerLink.problem = "Can't reach the player: " + (cause.message ?: cause.javaClass.simpleName)
        runCatching {
            java.io.File(filesDir, "crash.txt").writeText(
                java.util.Date().toString() + " · player connection failed (try $attempts) · Dash Buddy " +
                    runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() +
                    "\n" + android.util.Log.getStackTraceString(e)
            )
        }
        if (attempts < 3) {
            // Restart the player service and try again.
            runCatching { stopService(Intent(this, PlaybackService::class.java)) }
            main.postDelayed({ if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) connect() }, 800)
        }
    }

    fun retryPlayer() { attempts = 0; PlayerLink.problem = ""; connect() }

    override fun onStop() {
        DebugLog.log("app", "screen stopped")
        controller = null
        PlayerLink.controller = null
        main.removeCallbacksAndMessages(null)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        super.onStop()
    }
}

/** Whether the screen could reach the background player. */
object PlayerLink {
    var problem by mutableStateOf("")
    /** The screen's connection to the player, for the debug log. */
    var controller: MediaController? = null
}

/** What the player is doing right now, refreshed for the screen. */
@Stable
class PState {
    var playing by mutableStateOf(false)
    var hasItem by mutableStateOf(false)
    var mediaId by mutableStateOf("")
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var album by mutableStateOf("")
    var albumArtist by mutableStateOf("")
    var duration by mutableLongStateOf(0L)
    var position by mutableLongStateOf(0L)
    var shuffle by mutableStateOf(false)
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    /** Goes up whenever the player reports a change, so the queue screen refreshes. */
    var queueVersion by mutableIntStateOf(0)
    /** Why the current song won't play, if it won't. */
    var error by mutableStateOf("")

    /** Artwork you add is saved per album, or per track when the album is unknown. */
    val artKey: String
        get() = if (album.isNotBlank() && album != "Unknown album") "${albumArtist.ifBlank { artist }}|$album" else mediaId
}

@Composable
fun rememberPState(c: MediaController?): PState {
    val s = remember { PState() }
    DisposableEffect(c) {
        if (c == null) {
            s.hasItem = false; s.playing = false; s.mediaId = ""; s.title = ""; s.error = ""
            onDispose { }
        } else {
            fun sync() {
                s.playing = c.isPlaying
                val item = c.currentMediaItem
                s.hasItem = item != null
                s.mediaId = item?.mediaId.orEmpty()
                val md = c.mediaMetadata
                s.title = md.title?.toString().orEmpty()
                s.artist = md.artist?.toString().orEmpty()
                s.album = md.albumTitle?.toString().orEmpty()
                s.albumArtist = md.albumArtist?.toString().orEmpty()
                val d = c.duration
                s.duration = if (d == C.TIME_UNSET || d < 0) 0L else d
                s.shuffle = QueueOps.shuffled
                s.repeat = c.repeatMode
                s.queueVersion++
                s.error = c.playerError?.let { e ->
                    val cause = generateSequence(e as Throwable) { it.cause }.last()
                    "Can't play this song: " + (cause.message ?: e.errorCodeName)
                }.orEmpty()
            }
            sync()
            val l = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync()
            }
            c.addListener(l)
            onDispose { c.removeListener(l) }
        }
    }
    LaunchedEffect(c) {
        while (c != null) {
            s.position = c.currentPosition
            if (s.duration == 0L) {
                val d = c.duration
                if (d != C.TIME_UNSET && d > 0) s.duration = d
            }
            delay(33)
        }
    }
    return s
}

enum class Tab { Library, Now, Get }

@Composable
fun App(c: MediaController?) {
    val s = rememberPState(c)
    // A fresh start opens on Home; while the app is still running (music playing), the last tab you used.
    var tab by rememberSaveable { mutableStateOf(HomeNav.lastTab) }
    LaunchedEffect(tab) { HomeNav.lastTab = tab }
    /** The last tab that wasn't Now Playing: where swiping Now Playing down goes back to. */
    var prevTab by rememberSaveable { mutableStateOf(Tab.Library) }
    LaunchedEffect(tab) { if (tab != Tab.Now) prevTab = tab }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val glassNow = tab == Tab.Now && NowGlass.mode != GlassMode.None
    Box(
        Modifier.fillMaxSize().background(Pal.White)
            .onGloballyPositioned { NowGlass.rootW = it.size.width.toFloat(); NowGlass.rootH = it.size.height.toFloat() }
    ) {
    // Glass: the status bar area shows the scene too.
    if (glassNow) GlassScene(
        Modifier.offset { androidx.compose.ui.unit.IntOffset(0, if (LookEditor.open) -LookEditor.pan.toInt() else 0) }
            .fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
            .graphicsLayer { alpha = 1f - NowFade.fraction() },
        page = true,
    )
    // Status bar icons (time, battery): white over Now Playing in Glass (Settings), black elsewhere.
    val hostView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(hostView) {
        val win = (hostView.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        val ctl = androidx.core.view.WindowCompat.getInsetsController(win, hostView)
        androidx.compose.runtime.snapshotFlow {
            val overGlass = tab == Tab.Now && NowGlass.mode != GlassMode.None && NowFade.fraction() < 0.5f
            // Pair(dark status icons, dark navigation icons)
            if (!overGlass) true to true else when (GlassSettings["statusIcons"]) {
                1 -> false to false
                2 -> true to true
                else -> (pageLum() > 0.55f) to (barLum() > 0.55f)
            }
        }.collect { (top, bottom) ->
            ctl.isAppearanceLightStatusBars = top
            ctl.isAppearanceLightNavigationBars = bottom
        }
    }
    // While the look editor is open the app slides up inside its preview window (see LookEditorPanel).
    val slide = Modifier.offset { androidx.compose.ui.unit.IntOffset(0, if (LookEditor.open) -LookEditor.pan.toInt() else 0) }
    // The bottom is handled by the tab bar itself, which reaches down behind the phone's buttons
    // (so that strip is always the tab bar's own background, never white or overlapped).
    Column(
        Modifier.fillMaxSize().then(slide)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .imePadding()
    ) {
        if (c == null && PlayerLink.problem.isNotBlank()) {
            val act = androidx.compose.ui.platform.LocalContext.current as? MainActivity
            Column(Modifier.fillMaxWidth().background(Pal.White).padding(12.dp)) {
                Panel(Pal.Red) {
                    Body(PlayerLink.problem, 15.sp, color = Pal.RedInk, maxLines = 4)
                    Spacer(Modifier.height(8.dp))
                    DButton({ act?.retryPlayer() }, Modifier.fillMaxWidth(), minHeight = 48.dp) { Cond("Retry", 18.sp) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            // Each tab keeps its state (open album, scroll position) while you're on another tab.
            // While Now Playing is open, the screen you came from (and the mini player) stay loaded
            // underneath it, so swiping Now Playing down reveals them exactly as they were.
            val holder = rememberSaveableStateHolder()
            val owner = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
            // Screens underneath must not react to Back while they're covered.
            val deaf = remember(owner) {
                object : androidx.activity.OnBackPressedDispatcherOwner {
                    override val onBackPressedDispatcher = androidx.activity.OnBackPressedDispatcher()
                    override val lifecycle: androidx.lifecycle.Lifecycle get() = owner!!.lifecycle
                }
            }
            val nowOpen = tab == Tab.Now
            Column(Modifier.fillMaxSize().background(Pal.White)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    for (t in listOf(Tab.Library, Tab.Get)) {
                        val visible = t == tab
                        val under = nowOpen && t == prevTab
                        if (!visible && !under) continue
                        androidx.compose.runtime.key(t) {
                            Box(Modifier.fillMaxSize().zIndex(if (visible) 1f else 0f).background(Pal.White)) {
                                androidx.compose.runtime.CompositionLocalProvider(
                                    androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides (if (visible) owner!! else deaf),
                                ) {
                                    // Home and Library each keep their own place.
                                    holder.SaveableStateProvider(if (t == Tab.Library) "Library-" + HomeNav.mode else t.name) {
                                        when (t) {
                                            Tab.Library -> if (HomeNav.mode == "home") HomeScreen(c)
                                                else LibraryScreen(c, onOpenNow = { tab = Tab.Now })
                                            else -> GetMusicScreen(c)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (s.hasItem) MiniPlayer(c, s) { YtImport.open = false; tab = Tab.Now }
            }
            // Now Playing sits on top of everything above the tabs, mini player included.
            if (nowOpen) androidx.compose.runtime.key(Tab.Now) {
                Box(Modifier.fillMaxSize().zIndex(2f)) {
                    holder.SaveableStateProvider(Tab.Now.name) {
                        NowPlayingScreen(c, s, onBack = { tab = prevTab })
                    }
                }
            }
        }
        if (landscape && tab == Tab.Now) Spacer(Modifier.navigationBarsPadding())
        if (!(landscape && tab == Tab.Now)) BottomNav(tab, prevTab, glassNow) { t ->
            if (t == tab) when (t) {
                // Tapping the tab you're on takes you to its top.
                // Tapping Home/Library again flips between them.
                Tab.Library -> HomeNav.flip()
                Tab.Now -> LibNav.nowTopTick++
                Tab.Get -> YtImport.view = null
            } else tab = t
        }
    }
    // The look editor covers the whole screen: preview window on top, settings below.
    if (tab == Tab.Now) SkipFlashLayer()
    if (LookEditor.open && tab == Tab.Now) LookEditorPanel()
    PopupLayer()
    }
    BackHandler(enabled = tab != Tab.Library && !(tab == Tab.Get && YtImport.view != null)) {
        tab = if (tab == Tab.Now) prevTab else Tab.Library
    }
    // Shares, "find this album" and the download notification switch to Get music.
    LaunchedEffect(YtImport.open) {
        if (YtImport.open) { tab = Tab.Get; YtImport.open = false }
    }
    // "Go to album", "Go to artist" and the like switch to the Library.
    LaunchedEffect(LibNav.go) {
        if (LibNav.go) { HomeNav.mode = "library"; tab = Tab.Library; LibNav.go = false }
    }
    LaunchedEffect(LibNav.goNow) {
        if (LibNav.goNow) { tab = Tab.Now; LibNav.goNow = false }
    }
    // The song details editor covers everything while it's open, wherever it was opened from.
    Edit.uri?.let { u ->
        Library.rawOf(u)?.let { raw ->
            Box(Modifier.fillMaxSize().background(Pal.White).safeDrawingPadding()) {
                BackHandler { Edit.uri = null }
                val queue = Library.tracks.filter { Library.needsCredits(it) && it.uri != raw.uri }
                CreditsEditor(
                    raw, hasNext = queue.isNotEmpty(),
                    onClose = { Edit.uri = null },
                    onSaved = { next -> Edit.uri = if (next) queue.firstOrNull()?.uri else null },
                )
            }
        } ?: run { Edit.uri = null }
    }
}

@Composable
fun MiniPlayer(c: MediaController?, s: PState, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Pal.Card).clickable(onClick = onOpen)) {
        // Song progress along the top edge.
        val bar = Hub.barColorValue()
        Box(
            Modifier.fillMaxWidth().height(5.dp).background(Pal.Line).drawBehind {
                val f = if (s.duration > 0) (s.position.toFloat() / s.duration).coerceIn(0f, 1f) else 0f
                val w = size.width * f
                drawRect(bar, size = Size(w, size.height))
            }
        )
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The song's cover.
            val cur = androidx.compose.runtime.remember(s.mediaId, Library.tracks) { Library.tracks.firstOrNull { it.uri == s.mediaId } }
            if (cur != null) {
                Thumb(cur, 52.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Cond(s.title.ifBlank { "Playing" }, 19.sp, Modifier.fillMaxWidth().marquee(), color = Pal.Ink)
                Row {
                    Body(s.artist, 14.sp, Modifier.weight(1f, fill = false).marquee(), maxLines = 1)
                    Body("  " + fmt(s.position) + " / " + fmt(s.duration), 14.sp, maxLines = 1)
                }
            }
            DButton(
                onClick = {
                    DebugLog.log("ui", "mini player play/pause: " + DebugLog.describe(c))
                    c?.let {
                        if (it.isPlaying) it.pause()
                        else {
                            if (it.playbackState == Player.STATE_IDLE) it.prepare()
                            if (it.playbackState == Player.STATE_ENDED) it.seekTo(0)
                            it.play()
                        }
                    }
                },
                bg = Pal.Ink, fg = Pal.White, border = Pal.Ink,
                desc = if (s.playing) "Pause" else "Play",
                modifier = Modifier.size(width = 72.dp, height = 56.dp),
            ) { Ic(if (s.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, 32.dp) }
        }
    }
}

@Composable
fun BottomNav(tab: Tab, prevTab: Tab, glass: Boolean, onSelect: (Tab) -> Unit) {
  androidx.compose.runtime.CompositionLocalProvider(LocalGlass provides (if (glass) NowGlass.mode else GlassMode.None)) {
  Box {
    // Glass: the tabs sit on a frosted strip of the same scene, fading to white as Now Playing is put away.
    if (glass) {
        GlassScene(Modifier.matchParentSize(), extraBlur = GlassSettings["barFrost"].dp, refract = GlassSettings["barRefract"].dp)
        Box(Modifier.matchParentSize().background(NowGlass.mode.tint().copy(alpha = GlassSettings["barTint"] / 100f)))
        Box(Modifier.matchParentSize().background(Pal.White.copy(alpha = NowFade.fraction())))
    }
    // While Now Playing is being swiped away (or sliding in), the highlight moves smoothly
    // between Now playing and the screen underneath.
    val f = if (tab == Tab.Now) NowFade.fraction() else 0f
    // How much the tabs are on glass: fades out with the swipe, so icons blend to their normal colours
    // instead of turning white on white.
    val onGlass = if (glass) 1f - f else 0f
    fun lit(t: Tab): Float = when {
        tab != Tab.Now -> if (t == tab) 1f else 0f
        t == Tab.Now -> 1f - f
        t == prevTab -> f
        else -> 0f
    }
    Row(
        Modifier.fillMaxWidth().background(if (glass) Color.Transparent else Pal.White)
            .drawBehind { drawRect(Pal.Line, size = Size(size.width, 1.dp.toPx())) }
            .navigationBarsPadding(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        val home = HomeNav.mode == "home"
        NavItem(
            if (home) Icons.Filled.Home else Icons.Filled.LibraryMusic, if (home) "Home" else "Library", lit(Tab.Library), onGlass, Modifier.weight(1f),
            alt = if (home) Icons.Filled.LibraryMusic else Icons.Filled.Home, altTopLeft = !home,
        ) { onSelect(Tab.Library) }
        NavItem(Icons.Filled.PlayArrow, "Now playing", lit(Tab.Now), onGlass, Modifier.weight(1f)) { onSelect(Tab.Now) }
        val dl = YtImport.downloading
        NavItem(
            Icons.Filled.Download,
            if (dl) "${YtImport.finished}/${YtImport.activeTotal}" else "Get music",
            lit(Tab.Get), onGlass, Modifier.weight(1f),
        ) { onSelect(Tab.Get) }
    }
  }
  }
}

@Composable
private fun NavItem(
    icon: ImageVector, label: String, lit: Float, onGlass: Float, modifier: Modifier,
    /** For the Home/Library tab: the other one, drawn small with a slash (top-left on Library, bottom-right on Home). */
    alt: ImageVector? = null, altTopLeft: Boolean = true,
    onClick: () -> Unit,
) {
    // The selected tab is in full black; the others are faded. No coloured bar, so it can't be mistaken for song progress.
    val dark = LocalGlass.current == GlassMode.Dark
    val plain = androidx.compose.ui.graphics.lerp(Pal.Faint, Pal.Ink, lit)
    val glassy = if (dark) androidx.compose.ui.graphics.lerp(Color(0xFF9AA0A8), Color.White, lit) else plain
    val color = androidx.compose.ui.graphics.lerp(plain, glassy, onGlass.coerceIn(0f, 1f))
    Column(
        modifier
            .heightIn(min = 64.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(top = 8.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // On glass, the tab icons and names can take the opposite of the bar behind them.
        val inv = if (onGlass > 0.5f) invertStrength("bars") else 0f
        val shade = NowGlass.mode.tint().copy(alpha = GlassSettings["barTint"] / 100f)
        InvertLayer(inv, shade) {
            if (alt == null) Icon(icon, null, Modifier.size(26.dp + 2.dp * lit), tint = color)
            else Box(Modifier.size(width = 52.dp, height = 32.dp)) {
                // Big icon for where you are, a slash, and the small one you'd flip to.
                val main = 26.dp + 2.dp * lit
                Icon(icon, null, Modifier.size(main).align(if (altTopLeft) Alignment.BottomEnd else Alignment.TopStart).padding(end = if (altTopLeft) 4.dp else 0.dp), tint = color)
                Box(Modifier.align(if (altTopLeft) Alignment.TopStart else Alignment.BottomEnd).padding(horizontal = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (altTopLeft) { Icon(alt, null, Modifier.size(13.dp), tint = color.copy(alpha = 0.6f)); Cond("/", 13.sp, color = color.copy(alpha = 0.6f)) }
                        else { Cond("/", 13.sp, color = color.copy(alpha = 0.6f)); Icon(alt, null, Modifier.size(13.dp), tint = color.copy(alpha = 0.6f)) }
                    }
                }
            }
        }
        InvertLayer(inv, shade) { Cond(label, 15.sp, color = color) }
    }
}
