package com.coreywarren.dashbuddy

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

    fun reset(order: List<String>, isShuffled: Boolean) {
        originalOrder = order
        shuffled = isShuffled
        stacked.clear()
    }

    private fun idsAfterCurrent(c: MediaController): List<String> {
        val cur = c.currentMediaItemIndex
        return (cur + 1 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
    }

    /** Adds songs after the current one, after any earlier Play next songs, in the order given. */
    fun playNext(c: MediaController?, ts: List<Track>) {
        val cc = c ?: return
        if (ts.isEmpty()) return
        if (cc.mediaItemCount == 0) { Library.play(cc, ts, 0); return }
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
        val cc = c ?: return
        if (ts.isEmpty()) return
        if (cc.mediaItemCount == 0) { Library.play(cc, ts, 0); return }
        cc.addMediaItems(ts.map { it.toItem() })
        if (cc.playbackState == androidx.media3.common.Player.STATE_IDLE) cc.prepare()
    }

    fun setShuffle(c: MediaController?, on: Boolean) {
        val cc = c ?: return
        cc.shuffleModeEnabled = false
        val cur = cc.currentMediaItemIndex
        val n = cc.mediaItemCount
        if (n == 0) { shuffled = on; return }
        val upcoming = (cur + 1 until n).map { cc.getMediaItemAt(it) }
        if (on) {
            originalOrder = (0 until n).map { cc.getMediaItemAt(it).mediaId }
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
fun QueueScreen(c: MediaController?, s: PState, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    @Suppress("UNUSED_VARIABLE") val version = s.queueVersion // refreshes when the queue changes
    val cc = c
    val n = cc?.mediaItemCount ?: 0
    val cur = cc?.currentMediaItemIndex ?: 0
    var showPlayed by rememberSaveable { mutableStateOf(false) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableFloatStateOf(1f) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Queue", left = { IconBtn(Icons.Filled.ArrowBack, "Back to Now playing", onClick = onClose) })
        if (cc == null || n == 0) {
            Body("Nothing in the queue.", 16.sp, Modifier.padding(16.dp))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item { Spacer(Modifier.height(10.dp)) }
            if (cur > 0) {
                item {
                    DButton({ showPlayed = !showPlayed }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        bg = Pal.White, fg = Pal.Dim, border = Pal.Line, minHeight = 44.dp) {
                        Ic(if (showPlayed) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, 22.dp)
                        Cond("Played · $cur", 17.sp)
                    }
                }
                if (showPlayed) items((0 until cur).toList(), key = { "p$it-$version" }) { i ->
                    val m = cc.getMediaItemAt(i).mediaMetadata
                    StripeRow(Pal.Line, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(),
                        onClick = { cc.seekTo(i, 0); cc.play() }, tint = Pal.Card)
                }
            }
            item {
                SectionLabel("Now playing")
                val m = cc.getMediaItemAt(cur).mediaMetadata
                StripeRow(Pal.Red, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), onClick = {})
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
    }
}
