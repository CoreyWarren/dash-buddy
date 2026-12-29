package com.coreywarren.dashbuddy

import androidx.compose.ui.graphics.Color

import androidx.compose.ui.input.nestedscroll.nestedScroll

import kotlinx.coroutines.launch

import androidx.compose.material.icons.filled.QueueMusic

import androidx.compose.foundation.layout.offset

import androidx.compose.foundation.gestures.draggable

import androidx.compose.foundation.clickable

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.session.MediaController
import kotlin.math.roundToInt

/**
 * Queue rules:
 * - "Play next" stacks: each new one goes after the earlier Play next songs that haven't played yet.
 * - "Add to queue" goes to the end.
 * - Shuffle mixes the upcoming songs in the queue itself, so the queue shows the real order
 *   and Play next keeps working with shuffle on. Turning shuffle off puts them back in order.
 */
object QueueOps {
    var shuffled by mutableStateOf(false)
    private var originalOrder: List<String> = emptyList()
    private val stacked = ArrayList<String>()

    const val CHUNK = 150
    const val BACK = 30
    /** The whole list you started from, in play order; the player holds only part of it at a time. */
    private var source: List<Track> = emptyList()
    private var sourceOriginal: List<Track> = emptyList()
    /** The next song in [source] that hasn't been handed to the player yet. */
    private var nextIndex = 0

    fun reset(order: List<Track>, original: List<Track>, handedOut: Int, isShuffled: Boolean) {
        source = order
        sourceOriginal = original
        nextIndex = handedOut
        originalOrder = original.map { it.uri }
        shuffled = isShuffled
        stacked.clear()
    }

    /** Adds the next part of the list when the player gets near the end of what it has. Runs in the player service. */
    fun topUp(p: androidx.media3.common.Player) {
        if (nextIndex >= source.size) return
        if (p.mediaItemCount - p.currentMediaItemIndex > 25) return
        val end = (nextIndex + CHUNK).coerceAtMost(source.size)
        p.addMediaItems(source.subList(nextIndex, end).map { it.toItem() })
        nextIndex = end
    }

    /** Re-orders the part of the list the player hasn't been given yet. */
    private fun reorderRest(on: Boolean) {
        if (nextIndex >= source.size) return
        val rest = source.subList(nextIndex, source.size)
        val rank = sourceOriginal.withIndex().associate { it.value.uri to it.index }
        val newRest = if (on) rest.shuffled() else rest.sortedBy { rank[it.uri] ?: Int.MAX_VALUE }
        source = source.subList(0, nextIndex) + newRest
    }

    private fun idsAfterCurrent(c: androidx.media3.common.Player): List<String> {
        val cur = c.currentMediaItemIndex
        return (cur + 1 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
    }

    /** Adds songs after the current one, after any earlier Play next songs, in the order given. */
    fun playNext(c: MediaController?, ts: List<Track>) {
        val cc: androidx.media3.common.Player = PlaybackService.current ?: c ?: return
        if (ts.isEmpty()) return
        if (cc.mediaItemCount == 0) { Library.play(c, ts, 0); return }
        val cur = cc.currentMediaItemIndex
        // Forget Play next songs that have already played or were removed.
        stacked.retainAll(idsAfterCurrent(cc).toSet())
        var at = cur + 1
        for (i in cur + 1 until cc.mediaItemCount) {
            if (cc.getMediaItemAt(i).mediaId in stacked) at = i + 1
        }
        cc.addMediaItems(at, ts.map { it.toItem() })
        stacked.addAll(ts.map { it.uri })
        if (cc.playbackState == androidx.media3.common.Player.STATE_IDLE) cc.prepare()
    }

    fun addToQueue(c: MediaController?, ts: List<Track>) {
        val cc: androidx.media3.common.Player = PlaybackService.current ?: c ?: return
        if (ts.isEmpty()) return
        if (cc.mediaItemCount == 0) { Library.play(c, ts, 0); return }
        cc.addMediaItems(ts.map { it.toItem() })
        if (cc.playbackState == androidx.media3.common.Player.STATE_IDLE) cc.prepare()
    }

    fun setShuffle(c: MediaController?, on: Boolean) {
        val cc: androidx.media3.common.Player = PlaybackService.current ?: c ?: return
        cc.shuffleModeEnabled = false
        val cur = cc.currentMediaItemIndex
        val n = cc.mediaItemCount
        if (n == 0) { shuffled = on; return }
        reorderRest(on)
        val upcoming = (cur + 1 until n).map { cc.getMediaItemAt(it) }
        if (on) {
            if (source.isEmpty()) originalOrder = (0 until n).map { cc.getMediaItemAt(it).mediaId }
            if (upcoming.size > 1) {
                cc.removeMediaItems(cur + 1, n)
                cc.addMediaItems(upcoming.shuffled())
            }
        } else if (upcoming.size > 1) {
            val rank = originalOrder.withIndex().associate { it.value to it.index }
            cc.removeMediaItems(cur + 1, n)
            cc.addMediaItems(upcoming.sortedBy { rank[it.mediaId] ?: Int.MAX_VALUE })
        }
        stacked.clear()
        shuffled = on
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("DEPRECATION")
@Composable
fun QueueScreen(c: MediaController?, s: PState, onClose: () -> Unit, inSheet: Boolean = false) {
    BackHandler(onBack = onClose)
    @Suppress("UNUSED_VARIABLE") val version = s.queueVersion // refreshes when the queue changes
    val cc = c
    val n = cc?.mediaItemCount ?: 0
    val cur = cc?.currentMediaItemIndex ?: 0
    var showPlayed by rememberSaveable { mutableStateOf(false) }
    val byId = remember(Library.tracks) { Library.tracks.associateBy { it.uri } }
    var historyMenu by remember { mutableStateOf<String?>(null) }
    val historyRows = remember(History.list, Library.tracks) { History.tracks(Library.tracks) }
    historyMenu?.let { u -> Library.tracks.firstOrNull { it.uri == u }?.let { t -> SongMenu(t, c, onDismiss = { historyMenu = null }, onFixCredits = null) } }
    // Hold any song in the queue for its menu; songs still to come can also be taken out of the queue.
    var queueMenu by remember { mutableStateOf<Pair<String, Int>?>(null) }
    queueMenu?.let { (u, i) -> Library.tracks.firstOrNull { it.uri == u }?.let { t ->
        SongMenu(
            t, c, onDismiss = { queueMenu = null }, onFixCredits = null,
            extra = if (c != null && i > c.currentMediaItemIndex) listOf(
                MenuItem("Remove from the queue", Icons.Filled.Delete, Pal.RedInk) {
                    if (i < c.mediaItemCount && c.getMediaItemAt(i).mediaId == u) c.removeMediaItem(i)
                }
            ) else emptyList(),
        )
    } }
    // Pulling down at the top of the list opens Recently played.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pullOpen = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            var pulled = 0f
            override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y > 0f) {
                    pulled += available.y
                    if (pulled > with(density) { 56.dp.toPx() } && !showPlayed) { showPlayed = true; pulled = 0f }
                } else if (available.y < 0f || consumed.y != 0f) pulled = 0f
                return androidx.compose.ui.geometry.Offset.Zero
            }
            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity { pulled = 0f; return androidx.compose.ui.unit.Velocity.Zero }
        }
    }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableFloatStateOf(1f) }

    Column(Modifier.fillMaxSize().background(Pal.White)) {
        if (!inSheet) ScreenHeader("Queue", left = { IconBtn(Icons.Filled.ArrowBack, "Back to Now playing", onClick = onClose) })
        if (cc == null || n == 0) {
            Body("Nothing in the queue.", 16.sp, Modifier.padding(16.dp))
            return@Column
        }
        // The song playing now stays in sight: pinned at the top while you look further ahead, and at
        // the bottom while you look back through what's played. Tap the pin to jump back to it.
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val nowIndex = 2 + (if (showPlayed) historyRows.size else 0)
        val pin by remember(nowIndex) {
            androidx.compose.runtime.derivedStateOf {
                val vis = listState.layoutInfo.visibleItemsInfo
                val first = vis.firstOrNull()?.index ?: 0
                val last = vis.lastOrNull()?.index ?: 0
                when { first > nowIndex -> 1; last < nowIndex -> -1; else -> 0 }
            }
        }
        val pinScope = androidx.compose.runtime.rememberCoroutineScope()
        Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().nestedScroll(pullOpen).padding(horizontal = 16.dp), state = listState) {
            item { Spacer(Modifier.height(10.dp)) }
            // Recently played: folded away above Now playing. Tap it, or pull down at the top of the list, to open.
            val history = historyRows
            item {
                DButton({ showPlayed = !showPlayed }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    bg = Pal.White, fg = Pal.Dim, border = Pal.Line, minHeight = 44.dp) {
                    Ic(if (showPlayed) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, 22.dp)
                    Cond("Recently played · ${history.size}", 17.sp)
                }
            }
            if (showPlayed) items(history.size, key = { "h$it-${history[it].first.at}" }) { i ->
                val t = history[i].second
                StripeRow(
                    Pal.Line, t.title, t.shownArtist,
                    onClick = {
                        // Play it now, keeping the rest of the queue after it.
                        cc.addMediaItem(cur + 1, t.toItem()); cc.seekTo(cur + 1, 0); cc.play()
                    },
                    onLongClick = { historyMenu = t.uri },
                    tint = Pal.Card,
                    leading = { Thumb(t, 40.dp) },
                )
            }
            item {
                SectionLabel("Now playing")
                val m = cc.getMediaItemAt(cur).mediaMetadata
                StripeRow(Pal.Blue, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), onClick = {},
                    onLongClick = { queueMenu = cc.getMediaItemAt(cur).mediaId to cur }, tint = Pal.BlueTint,
                    leading = { byId[cc.getMediaItemAt(cur).mediaId]?.let { Thumb(it, 52.dp) } })
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Up next · ${n - cur - 1}", Modifier.weight(1f))
                    if (n - cur - 1 > 0) DButton({ cc.removeMediaItems(cur + 1, n) }, minHeight = 40.dp) { Cond("Clear", 16.sp) }
                }
            }
            items((cur + 1 until n).toList(), key = { "u$it-$version" }) { i ->
                val m = cc.getMediaItemAt(i).mediaMetadata
                val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
                    if (v != SwipeToDismissBoxValue.Settled) { cc.removeMediaItem(i); true } else false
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
                            if (dragging) Pal.Amber else Pal.Border,
                            m.title?.toString().orEmpty(),
                            m.artist?.toString().orEmpty(),
                            onClick = { cc.seekTo(i, 0); cc.play() },
                            onLongClick = { queueMenu = cc.getMediaItemAt(i).mediaId to i },
                            leading = { byId[cc.getMediaItemAt(i).mediaId]?.let { Thumb(it, 44.dp) } },
                            trailing = {
                                // Drag handle: hold and move up or down to reorder.
                                Box(
                                    Modifier.size(52.dp).pointerInput(i, version) {
                                        detectDragGestures(
                                            onDragStart = { dragIndex = i; dragOffset = 0f },
                                            onDrag = { ch, amount -> ch.consume(); dragOffset += amount.y },
                                            onDragEnd = {
                                                val to = (i + (dragOffset / rowPx).roundToInt()).coerceIn(cur + 1, n - 1)
                                                if (to != i) cc.moveMediaItem(i, to)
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
            item { Spacer(Modifier.height(24.dp)) }
        }
        if (pin != 0) {
            val m = cc.getMediaItemAt(cur).mediaMetadata
            Box(
                Modifier.align(if (pin > 0) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth()
                    .background(Pal.White).padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                StripeRow(
                    Pal.Blue, (if (pin > 0) "▲ Now · " else "▼ Now · ") + m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(),
                    onClick = { pinScope.launch { listState.animateScrollToItem(nowIndex - 1) } },
                    tint = Pal.BlueTint,
                    leading = { byId[cc.getMediaItemAt(cur).mediaId]?.let { Thumb(it, 44.dp) } },
                )
            }
        }
        }
    }
}


/**
 * The Up next sheet at the bottom of Now Playing, like YouTube Music's:
 * drag the bar up (or tap it) to see and rearrange the queue, drag it down (or press Back) to close.
 */
@Composable
fun QueueSheet(c: MediaController?, s: PState, open: Boolean, onOpenChange: (Boolean) -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = with(density) { maxHeight.toPx() }
        val barPx = with(density) { SHEET_BAR.toPx() }
        val closedY = full - barPx
        val y = remember { androidx.compose.animation.core.Animatable(if (open) 0f else closedY) }
        // Follow open/close from the Queue button, Back, or a finished drag.
        androidx.compose.runtime.LaunchedEffect(open, closedY) { y.animateTo(if (open) 0f else closedY) }
        fun settle(velocity: Float) {
            val toOpen = when {
                velocity < -800f -> true
                velocity > 800f -> false
                else -> y.value < closedY / 2
            }
            if (toOpen == open) scope.launch { y.animateTo(if (open) 0f else closedY) } else onOpenChange(toOpen)
        }
        val drag = Modifier.draggable(
            orientation = androidx.compose.foundation.gestures.Orientation.Vertical,
            state = androidx.compose.foundation.gestures.rememberDraggableState { d ->
                scope.launch { y.snapTo((y.value + d).coerceIn(0f, closedY)) }
            },
            onDragStopped = { v -> settle(v) },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .height(maxHeight)
                .offset { androidx.compose.ui.unit.IntOffset(0, y.value.roundToInt()) }
                .background(Pal.White)
        ) {
            // The bar: always visible at the bottom when closed.
            @Suppress("UNUSED_VARIABLE") val v = s.queueVersion
            val cc = c
            val nextIdx = (cc?.currentMediaItemIndex ?: 0) + 1
            val next = if (cc != null && nextIdx < cc.mediaItemCount) cc.getMediaItemAt(nextIdx).mediaMetadata.title?.toString() else null
            val left = if (cc != null) (cc.mediaItemCount - nextIdx).coerceAtLeast(0) else 0
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(SHEET_BAR)
                    .then(if (LocalGlass.current == GlassMode.None) Modifier.background(Pal.Card) else Modifier)
                    .then(drag)
                    .clickable { onOpenChange(!open) }
            ) {
              // Glass: the bar is a frosted strip of the scene, like the bottom tabs.
              val g = LocalGlass.current
              if (g != GlassMode.None) {
                  GlassScene(Modifier.matchParentSize(), extraBlur = GlassSettings["barFrost"].dp, refract = GlassSettings["barRefract"].dp)
                  Box(Modifier.matchParentSize().background(g.tint().copy(alpha = GlassSettings["barTint"] / 100f)))
              }
              Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(if (g == GlassMode.None) 3.dp else 1.dp).background(if (g == GlassMode.None) Pal.Line else Color.White.copy(alpha = 0.25f)))
                Box(Modifier.padding(top = 6.dp).align(Alignment.CenterHorizontally).size(width = 44.dp, height = 5.dp).background(Pal.Border, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)))
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val nextTrack = if (cc != null && nextIdx < cc.mediaItemCount) {
                        val id = cc.getMediaItemAt(nextIdx).mediaId
                        Library.tracks.firstOrNull { it.uri == id }
                    } else null
                    if (nextTrack != null && !open) Thumb(nextTrack, 40.dp)
                    else Icon(Icons.Filled.QueueMusic, null, Modifier.size(24.dp), tint = onGlass(Pal.Ink))
                    androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
                    val barInv = invertStrength("bars")
                    val barShade = NowGlass.mode.tint().copy(alpha = GlassSettings["barTint"] / 100f)
                    InvertLayer(barInv, barShade) { Cond(if (open) "Queue" else "Up next", 19.sp, color = onGlass(Pal.Ink)) }
                    androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
                    Box(Modifier.weight(1f)) {
                        InvertLayer(barInv, barShade) {
                            Body(if (open) "$left to go" else next ?: "Nothing after this song", 15.sp, maxLines = 1, color = onGlass(Pal.Dim))
                        }
                    }
                    InvertLayer(barInv, barShade) { Icon(if (open) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, null, Modifier.size(28.dp), tint = onGlass(Pal.Dim)) }
                }
              }
            }
            if (open || y.value < closedY - 1f) {
                QueueScreen(c, s, onClose = { onOpenChange(false) }, inSheet = true)
            }
        }
    }
}

val SHEET_BAR = 60.dp
