package com.coreywarren.dashbuddy

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
class PullDownState(startHidden: Boolean = false) {
    /** How far down the page is, from 0 (fully open) to 1 (gone). */
    fun fraction(): Float = (offset / ((root?.size?.height ?: 2000).toFloat())).coerceIn(0f, 1f)

    internal val zones = mutableStateListOf<LayoutCoordinates>()
    internal var root: LayoutCoordinates? = null
    /** How far the page is pulled down, in pixels. Read only while drawing, so following the finger is cheap. */
    internal var offset by androidx.compose.runtime.mutableFloatStateOf(if (startHidden) 100_000f else 0f)

    /** Slides the page up from the bottom (under half a second), e.g. after tapping the mini player. */
    suspend fun enter() {
        while (root == null) androidx.compose.runtime.withFrameNanos { }
        val h = (root?.size?.height ?: 2000).toFloat()
        offset = h
        androidx.compose.animation.core.animate(
            h, 0f, animationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        ) { v, _ -> offset = v }
    }
    internal var settling: kotlinx.coroutines.Job? = null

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
fun rememberPullDown(startHidden: Boolean = false) = remember { PullDownState(startHidden) }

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
    val stillPx = with(density) { 450.dp.toPx() } // moving up faster than this (per second) sends it home
    val throwPx = with(density) { 300.dp.toPx() } // moving down faster than this closes it
    this
        .onGloballyPositioned { state.root = it }
        .graphicsLayer {
            // The page moves with your finger and fades away, revealing the screen underneath.
            val f = (state.offset / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
            translationY = state.offset
            alpha = (1f - f * 1.5f).coerceIn(0f, 1f)
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!on) return@awaitEachGesture
                val atTop = (scroll?.value ?: 0) == 0
                val winPos = state.root?.let { r -> runCatching { r.localToWindow(down.position) }.getOrNull() } ?: down.position
                if (!atTop || state.excluded(winPos)) return@awaitEachGesture
                // Catch a page that's still springing back.
                state.settling?.cancel()
                val startOffset = state.offset
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var total = Offset.Zero
                var taking = startOffset > 0f
                var takeY = 0f
                var furthest = state.offset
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
                                takeY = total.y // start from here, so the page doesn't jump
                                DebugLog.log("ui", "swipe down started")
                            } else return@awaitEachGesture
                        }
                    }
                    if (taking) {
                        ch.consume()
                        state.offset = (startOffset + total.y - takeY).coerceAtLeast(0f)
                        if (state.offset > furthest) furthest = state.offset
                    }
                }
                if (taking) {
                    val v = tracker.calculateVelocity().y
                    val height = (state.root?.size?.height ?: 2000).toFloat()
                    // Both where the page is and where your finger was heading decide it:
                    // - moving back up when you let go: it glides home, wherever it is;
                    // - a real downward throw: it closes;
                    // - otherwise, where the page would coast to decides: past 40% of the screen
                    //   it closes, above that it goes back up. So a slow drag that ends low on the
                    //   screen closes, and one that ends near the top goes back.
                    // Leans towards putting it away: a modest pull or any real downward throw closes it.
                    val coast = state.offset + v * 0.2f
                    val now = state.offset / height
                    val most = furthest / height
                    val go = when {
                        // Pulled a good way down: it always closes, whatever the finger did as it lifted.
                        now > 0.3f -> true
                        // Slammed far down and only came back a little: still closes.
                        most > 0.45f && now > 0.12f -> true
                        v > throwPx -> true
                        // Only a clear move back up sends it home.
                        v < -stillPx -> false
                        else -> coast > height * 0.2f
                    }
                    DebugLog.log("ui", "swipe down released: pulled=${state.offset.toInt()}px (furthest ${furthest.toInt()}) of ${height.toInt()} speed=${v.toInt()}px/s coast=${coast.toInt()} -> " + if (go) "close" else "spring back")
                    state.settling = scope.launch {
                        if (go) {
                            // Carry the throw through and off the bottom, then leave.
                            androidx.compose.animation.core.animate(
                                state.offset, height, v.coerceAtLeast(800f),
                                androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 900f),
                            ) { value, _ -> state.offset = value }
                            close()
                            kotlinx.coroutines.delay(60)
                            state.offset = 0f
                        } else {
                            // Glide back up, carrying the upward speed of your finger, with no bounce.
                            androidx.compose.animation.core.animate(
                                state.offset, 0f, v.coerceAtMost(0f),
                                androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 300f),
                            ) { value, _ -> state.offset = value.coerceAtLeast(0f) }
                        }
                    }
                }
            }
        }
}


/** The open Now Playing page's swipe, so the bottom tabs can follow it. */
object NowFade {
    var state by androidx.compose.runtime.mutableStateOf<PullDownState?>(null)
    /** 0 = Now Playing fully showing, 1 = swiped away (or not open). */
    fun fraction(): Float = state?.fraction() ?: 1f
}
