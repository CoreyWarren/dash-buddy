package com.coreywarren.dashbuddy

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Swipe down anywhere on a page to leave it, like YouTube Music's player: the page follows your finger,
 * and letting go far enough (or flicking) goes back; otherwise it springs back into place.
 *
 * It only takes over a drag that starts while the page is scrolled to the top and heads downward.
 * Places that use vertical drags themselves (the seek bar, the fine-adjust pads) are marked with
 * [PullDownState.exclude] and are left alone.
 */
class PullDownState {
    internal val zones = mutableStateListOf<LayoutCoordinates>()
    internal var root: LayoutCoordinates? = null
    internal val offset = Animatable(0f)

    /** Marks an area that keeps its own vertical drags. */
    fun exclude(): Modifier = Modifier.composed {
        var mine: LayoutCoordinates? = null
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { mine?.let { zones.remove(it) } } }
        Modifier.onGloballyPositioned { c ->
            mine?.let { zones.remove(it) }
            mine = c
            zones.add(c)
        }
    }

    internal fun excluded(windowPos: Offset): Boolean = zones.any { z ->
        runCatching { z.isAttached && z.boundsInWindow().inflate(8f).contains(windowPos) }.getOrDefault(false)
    }
}

@Composable
fun rememberPullDown() = remember { PullDownState() }

fun Modifier.pullDownToClose(
    state: PullDownState,
    scroll: ScrollState?,
    enabled: Boolean,
    onClose: () -> Unit,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop
    val close by rememberUpdatedState(onClose)
    val on by rememberUpdatedState(enabled)
    val farPx = with(density) { 120.dp.toPx() }
    val flickPx = with(density) { 900.dp.toPx() }
    this
        .onGloballyPositioned { state.root = it }
        .graphicsLayer {
            translationY = state.offset.value
            alpha = 1f - (state.offset.value / (size.height.coerceAtLeast(1f))).coerceIn(0f, 0.4f)
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!on) return@awaitEachGesture
                val atTop = (scroll?.value ?: 0) == 0
                val winPos = state.root?.let { r -> runCatching { r.localToWindow(down.position) }.getOrNull() } ?: down.position
                if (!atTop || state.excluded(winPos)) return@awaitEachGesture
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var total = Offset.Zero
                var taking = false
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    tracker.addPosition(ch.uptimeMillis, ch.position)
                    total += ch.position - ch.previousPosition
                    if (!taking) {
                        if (abs(total.y) > slop || abs(total.x) > slop) {
                            // Only a mostly-downward drag is ours; anything else goes to the page as usual.
                            if (total.y > 0 && abs(total.y) > abs(total.x) * 1.4f && (scroll?.value ?: 0) == 0) {
                                taking = true
                                DebugLog.log("ui", "swipe down started")
                            } else return@awaitEachGesture
                        }
                    }
                    if (taking) {
                        ch.consume()
                        // A little resistance so it feels attached, not loose.
                        val pulled = (total.y - slop).coerceAtLeast(0f) * 0.85f
                        scope.launch { state.offset.snapTo(pulled) }
                    }
                }
                if (taking) {
                    val v = tracker.calculateVelocity().y
                    val go = state.offset.value > farPx || (v > flickPx && state.offset.value > slop)
                    DebugLog.log("ui", "swipe down released: pulled=${state.offset.value.toInt()}px speed=${v.toInt()}px/s -> " + if (go) "close" else "spring back")
                    if (go) {
                        close()
                        scope.launch { state.offset.snapTo(0f) }
                    } else {
                        scope.launch { state.offset.animateTo(0f) }
                    }
                }
            }
        }
}
