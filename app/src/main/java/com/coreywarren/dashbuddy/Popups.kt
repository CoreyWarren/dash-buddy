package com.coreywarren.dashbuddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Work that should finish even if the screen that started it closes (a dialog, a menu). */
val AppScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** What a pop-up is about: it went fine, it's just so you know, or something went wrong. */
enum class PopKind { Ok, Info, Bad }

class Pop(val id: Long, val kind: PopKind, val symbol: ImageVector, val text: String, val at: Offset?, val jitter: Float)

/**
 * Small pop-ups that rise and fade near where something happened (one system for the whole app;
 * Settings → Pop-ups sets how they look).
 */
object Popups {
    val list = mutableStateListOf<Pop>()
    /** Where the next pop-up should appear (root pixels), set just before the action; used once. */
    var anchor: Offset? = null
    private var next = 0L

    fun show(kind: PopKind, symbol: ImageVector, text: String) {
        val at = anchor; anchor = null
        if (GlassSettings["pop_on"] == 0) return
        list += Pop(next++, kind, symbol, text, at, (Math.random().toFloat() - 0.5f))
        while (list.size > 4) list.removeAt(0)
    }

    fun ok(text: String, symbol: ImageVector = Icons.Filled.Check) = show(PopKind.Ok, symbol, text)
    fun info(text: String, symbol: ImageVector = Icons.Filled.DragHandle) = show(PopKind.Info, symbol, text)
    fun bad(text: String, symbol: ImageVector = Icons.Filled.Close) = show(PopKind.Bad, symbol, text)

    fun colour(kind: PopKind): Color = when (kind) {
        PopKind.Ok -> pickColour(GlassSettings["pop_ok"], GlassSettings["pop_okHue"], NowGlass.theme) ?: Color(0xFF1F9D55)
        PopKind.Info -> pickColour(GlassSettings["pop_info"], GlassSettings["pop_infoHue"], NowGlass.theme) ?: Color(0xFF2D6FD8)
        PopKind.Bad -> pickColour(GlassSettings["pop_bad"], GlassSettings["pop_badHue"], NowGlass.theme) ?: Color(0xFFD2312B)
    }
}

/** Results of adding songs to a playlist, shown as a pop-up. */
fun popPlaylistResult(name: String, added: Int, already: Int) {
    when {
        added == 0 && already > 0 -> Popups.info(if (already == 1) "Already in $name" else "All already in $name")
        added > 0 && already > 0 -> Popups.ok("$added added · $already already in $name", Icons.Filled.PlaylistAdd)
        added > 0 -> Popups.ok(if (added == 1) "Added to $name" else "$added added to $name", Icons.Filled.PlaylistAdd)
        else -> Popups.bad("Couldn't add to $name")
    }
}

/** Draws the pop-ups over everything. */
@Composable
fun PopupLayer() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        Popups.list.toList().forEach { p ->
            key(p.id) { PopView(p, w, h, density.density) }
        }
    }
}

@Composable
private fun PopView(p: Pop, w: Float, h: Float, dens: Float) {
    val t = remember { Animatable(0f) }
    val ms = GlassSettings["pop_time"]
    LaunchedEffect(p.id) {
        t.animateTo(1f, tween(ms, easing = LinearEasing))
        Popups.list.removeAll { it.id == p.id }
    }
    val scale = GlassSettings["pop_size"] / 100f
    val col = Popups.colour(p.kind)
    val glass = GlassSettings["pop_glass"] == 1
    val words = GlassSettings["pop_words"] == 1
    val size = remember { intArrayOf(0, 0) }
    // Rise a little and fade: quick in, hold, fade out.
    val v = t.value
    val alpha = when { v < 0.12f -> v / 0.12f; v > 0.7f -> (1f - v) / 0.3f; else -> 1f }
    val pop = if (v < 0.12f) 0.7f + 0.3f * (v / 0.12f) else 1f
    val rise = v * 26f * dens
    // Default spot: low in the middle, above the mini player and tabs.
    val base = p.at ?: Offset(w / 2f, h - 210f * dens)
    val x = base.x + p.jitter * 36f * dens
    Box(
        Modifier.wrapContentSize()
            .onSizeChanged { size[0] = it.width; size[1] = it.height }
            .offset { IntOffset((x - size[0] / 2f).toInt().coerceIn(8, (w - size[0] - 8).toInt().coerceAtLeast(8)), (base.y - size[1] - rise).toInt()) }
            .graphicsLayer { this.alpha = alpha.coerceIn(0f, 1f); scaleX = pop; scaleY = pop }
            .clip(RoundedCornerShape(50))
            .background(if (glass) Color.White.copy(alpha = 0.72f) else col)
            .then(if (glass) Modifier.border(1.5.dp, col, RoundedCornerShape(50)) else Modifier)
            .padding(horizontal = (if (words) 10 else 6).dp * scale, vertical = 5.dp * scale),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(p.symbol, null, Modifier.size(18.dp * scale), tint = if (glass) col else Color.White)
            if (words) {
                Spacer(Modifier.width(5.dp * scale))
                Body(p.text, (13 * scale).sp, color = if (glass) Pal.Ink else Color.White, maxLines = 1)
            }
        }
    }
}
