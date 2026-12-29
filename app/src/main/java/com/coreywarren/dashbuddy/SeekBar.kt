package com.coreywarren.dashbuddy

import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.clipPath

import androidx.compose.ui.graphics.Brush

import androidx.compose.ui.layout.positionInRoot

import androidx.compose.ui.layout.onGloballyPositioned

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt

/** Distance from where you first touched (up or down) at which each slower speed starts. */
val TIER_DP = floatArrayOf(0f, 75f, 103f, 132f, 160f)
val TIER_SPEED = floatArrayOf(1f, 1f / 3f, 1f / 8f, 1f / 15f, 1f / 25f)
val TIER_NAME = arrayOf("Normal", "1/3 speed", "1/8 speed", "1/15 speed", "1/25 speed")

private fun tierFor(dist: Float, tierPx: List<Float>): Int {
    for (i in tierPx.indices.reversed()) if (dist >= tierPx[i]) return i
    return 0
}

/**
 * The seek bar. Only the big circle grabs the needle; touching anywhere else lets the page scroll.
 * While dragging, moving your finger up or down switches to slower, finer speeds.
 */
@Composable
fun PrecisionSeekBar(
    position: Long,
    duration: Long,
    a: Long?,
    b: Long?,
    rangeEnd: Long?,
    vibrate: Boolean,
    onScrub: (Long) -> Unit,
    onRelease: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val songTheme = LocalSongTheme.current
    val glassMode = LocalGlass.current
    val glass = glassMode != GlassMode.None
    val darkGlass = glassMode == GlassMode.Dark
    val seekField = remember { NoiseBrush() }
    val seekOrigin = remember { FloatArray(2) }
    val tm = rememberTextMeasurer()
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableLongStateOf(0L) }
    var tier by remember { mutableIntStateOf(0) }

    val posNow by rememberUpdatedState(position)
    val durNow by rememberUpdatedState(duration)
    val scrub by rememberUpdatedState(onScrub)
    val release by rememberUpdatedState(onRelease)
    val vib by rememberUpdatedState(vibrate)

    // The liquid in the playhead: a cheap spring (no fluid simulation). Moving the playhead tips the
    // surface the other way, it swings back and settles; a clock keeps the surface rippling.
    val liquid = remember { Liquid() }
    val liquidOn = GlassSettings["fillLevel"] > 0
    androidx.compose.runtime.LaunchedEffect(liquidOn) {
        if (!liquidOn) return@LaunchedEffect
        var lastNs = 0L
        var lastX = liquid.x
        var lastV = 0f
        var w = 0f
        while (true) {
            androidx.compose.runtime.withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1e9f).coerceIn(0.001f, 0.05f)
                    val v = (liquid.x - lastX) / dt
                    val acc = ((v - lastV) / dt).coerceIn(-60000f, 60000f)
                    val slosh = GlassSettings["fillSlosh"] / 100f
                    // spring towards level, damped, pushed by the playhead's acceleration
                    w += (-90f * liquid.tilt - 7f * w - acc * 0.00004f * slosh) * dt
                    liquid.tilt = (liquid.tilt + w * dt).coerceIn(-0.9f, 0.9f)
                    liquid.time += dt * (0.6f + GlassSettings["fillWave"] / 100f)
                    lastV = v
                }
                lastNs = ns; lastX = liquid.x
            }
        }
    }

    val shown = if (dragging) dragPos else position
    val frac = if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val markStyle = TextStyle(fontFamily = BarlowCond, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Pal.White)

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .onGloballyPositioned { val p = it.positionInRoot(); seekOrigin[0] = p.x; seekOrigin[1] = p.y }
            .semantics {
                contentDescription = "Playback position"
                stateDescription = "${fmt(shown)} of ${fmt(duration)}"
            }
    ) {
        val padPx = with(density) { 26.dp.toPx() }
        val cy = with(density) { 40.dp.toPx() }
        val widthPx = constraints.maxWidth.toFloat()
        val trackW = (widthPx - 2 * padPx).coerceAtLeast(1f)
        val thumbX = padPx + frac * trackW

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    val hit = 38.dp.toPx()
                    val tierPx = TIER_DP.map { it.dp.toPx() }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val d = durNow
                        if (d <= 0L) return@awaitEachGesture
                        val tw = (size.width - 2 * padPx).coerceAtLeast(1f)
                        val tx = padPx + (posNow.toFloat() / d).coerceIn(0f, 1f) * tw
                        if (abs(down.position.x - tx) > hit || abs(down.position.y - cy) > hit) return@awaitEachGesture
                        down.consume()
                        var acc = posNow.toFloat()
                        dragPos = posNow
                        tier = 0
                        dragging = true
                        var lastX = down.position.x
                        val y0 = down.position.y
                        var lastSent = 0L
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { ch.consume(); break }
                            val k = tierFor(abs(ch.position.y - y0), tierPx)
                            if (k != tier) {
                                tier = k
                                if (vib) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            val dx = ch.position.x - lastX
                            lastX = ch.position.x
                            acc = (acc + dx / tw * d * TIER_SPEED[tier]).coerceIn(0f, d.toFloat())
                            dragPos = acc.toLong()
                            val now = SystemClock.uptimeMillis()
                            if (now - lastSent > 40) { lastSent = now; scrub(dragPos) }
                            ch.consume()
                        }
                        release(dragPos)
                        dragging = false
                        tier = 0
                    }
                }
        ) {
            val beat = songTheme?.loud?.value ?: 0f
            val r5 = GlassSettings["seekThick"].dp.toPx() / 2f * (1f + GlassSettings["seekBeat"] / 100f * beat * 0.8f)
            // The cover's colour pattern for this bar (used by the played part, and wherever Pattern is chosen).
            val fb: Brush? = if (songTheme == null) null else seekField.brush?.takeIf {
                if (glass) seekField.update(songTheme, songTheme.glassField().map { shade(it, songTheme.seekK(), 0.72f) }, trackW, SHARED_FIELD_PX, SHARED_SEED, 1f, Offset(seekOrigin[0], seekOrigin[1]))
                else seekField.update(songTheme, songTheme.seek(), trackW, trackW / 5f, Offset(3.1f, 7.7f), 1f)
            }
            val main = songTheme?.mainColour() ?: Pal.Ink
            // The part still to play.
            val restChoice = GlassSettings["seekRest"]
            val restA = GlassSettings["seekRestAlpha"] / 100f
            val tubeR = r5 + 2.dp.toPx()
            if (restChoice == 0) {
                if (glass) {
                    drawRoundRect(if (darkGlass) Color.Black.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.22f), Offset(padPx, cy - tubeR), Size(trackW, 2 * tubeR), CornerRadius(tubeR))
                    drawRoundRect(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Transparent), startY = cy - tubeR, endY = cy),
                        Offset(padPx, cy - tubeR), Size(trackW, tubeR), CornerRadius(tubeR),
                    )
                    drawRoundRect(Color.White.copy(alpha = if (darkGlass) 0.12f else 0.25f), Offset(padPx, cy - tubeR), Size(trackW, 2 * tubeR), CornerRadius(tubeR), style = Stroke(1.dp.toPx()))
                } else drawRoundRect(Pal.Track, Offset(padPx, cy - r5), Size(trackW, 2 * r5), CornerRadius(r5))
            } else {
                val restCol = pickColour(restChoice, GlassSettings["seekRestHue"], songTheme)
                if (restChoice == COLOUR_PATTERN && fb != null) drawRoundRect(fb, Offset(padPx, cy - r5), Size(trackW, 2 * r5), CornerRadius(r5), alpha = restA)
                else drawRoundRect((restCol ?: main).copy(alpha = restA), Offset(padPx, cy - r5), Size(trackW, 2 * r5), CornerRadius(r5))
            }
            // loop range
            if (a != null && rangeEnd != null && duration > 0) {
                val x1 = padPx + (a.toFloat() / duration).coerceIn(0f, 1f) * trackW
                val x2 = padPx + (rangeEnd.toFloat() / duration).coerceIn(0f, 1f) * trackW
                if (x2 > x1) drawRect(Pal.Range, Offset(x1, cy - 11.dp.toPx()), Size(x2 - x1, 22.dp.toPx()))
            }
            // The played part: the cover's pattern by default, or a chosen colour.
            val playedW = (thumbX - padPx).coerceAtLeast(0f)
            val played = Size(playedW, 2 * r5)
            val playedChoice = GlassSettings["seekPlayed"]
            val playedCol: Color? = when {
                playedChoice != 0 -> pickColour(playedChoice, GlassSettings["seekPlayedHue"], songTheme)
                songTheme != null && Hub.themeSeek -> null
                else -> Pal.Ink
            }
            val glow = GlassSettings["seekGlow"] / 100f
            if (glow > 0f && playedW > 0f) {
                val gc = playedCol ?: main
                for (i in 1..4) {
                    val e = i * 3.dp.toPx() * glow
                    val feather = GlassSettings["seekGlowFeather"] / 100f
                    drawRoundRect(gc.copy(alpha = 0.16f * glow * (1f - feather * i / 5f)), Offset(padPx - e, cy - r5 - e), Size(playedW + 2 * e, 2 * (r5 + e)), CornerRadius(r5 + e))
                }
            }
            when {
                playedCol != null -> drawRoundRect(playedCol, Offset(padPx, cy - r5), played, CornerRadius(r5))
                fb != null -> drawRoundRect(fb, Offset(padPx, cy - r5), played, CornerRadius(r5))
                else -> drawRoundRect(songTheme!!.brush(songTheme.seek(), Offset.Zero), Offset(padPx, cy - r5), played, CornerRadius(r5))
            }
            // Glass: a shine along the top of the filled part.
            val seekShine = GlassSettings["seekShine"] / 100f
            if (glass && thumbX > padPx && seekShine > 0f) {
                drawRoundRect(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = (0.45f * seekShine).coerceAtMost(1f)), Color.White.copy(alpha = 0f)), startY = cy - r5, endY = cy),
                    Offset(padPx, cy - r5), Size(thumbX - padPx, r5), CornerRadius(r5),
                )
            }
            // A and B markers
            fun marker(ms: Long, color: Color, label: String) {
                if (duration <= 0) return
                val x = padPx + (ms.toFloat() / duration).coerceIn(0f, 1f) * trackW
                val top = cy - 34.dp.toPx()
                drawRect(color, Offset(x - 2.dp.toPx(), top), Size(4.dp.toPx(), 52.dp.toPx()))
                val rr = 15.dp.toPx()
                drawCircle(color, rr, Offset(x, top + rr))
                val t = tm.measure(label, markStyle)
                drawText(t, topLeft = Offset(x - t.size.width / 2f, top + rr - t.size.height / 2f))
            }
            if (a != null) marker(a, Pal.Red, "A")
            if (b != null) marker(b, Pal.Blue, "B")
            // the big needle
            liquid.x = thumbX
            val sc = if (dragging) 1.25f else 1f
            // The playhead: style, size and shine from Settings.
            val style = GlassSettings["thumbStyle"]
            val sz = sc * GlassSettings["thumbSize"] / 100f
            val shine = GlassSettings["thumbShine"] / 100f
            val coverCol = songTheme?.glowColor()?.let { it.atMost(0.6f) } ?: Pal.Blue
            val body = when (style) { 1 -> Color(0xFFF4F6F8); 2 -> coverCol; 3 -> Color.White.copy(alpha = 0.12f); else -> Pal.Ink }
            val ringChoice = GlassSettings["thumbRing"]
            val ringCol = pickColour(ringChoice, GlassSettings["thumbRingHue"], songTheme)
            val ringW = GlassSettings["thumbRingW"]
            val c = Offset(thumbX, cy)
            // Liquid inside the playhead, sloshing as it moves and bobbing with the beat.
            fun liquidIn(ir: Float) {
                val level = GlassSettings["fillLevel"] / 100f
                if (level <= 0f) return
                val choice = GlassSettings["fillColor"]
                val la = GlassSettings["fillAlpha"] / 100f
                val wave = GlassSettings["fillWave"] / 100f * (1f + GlassSettings["fillBeat"] / 100f * beat * 1.6f)
                val t = liquid.time
                val surf = c.y + ir - 2f * ir * level
                val pts = 28
                val top = androidx.compose.ui.graphics.Path()
                val body2 = androidx.compose.ui.graphics.Path()
                for (i in 0..pts) {
                    val u = -1f + 2f * i / pts
                    val x = c.x + u * ir
                    val y = surf + liquid.tilt * u * ir +
                        wave * ir * 0.09f * (kotlin.math.sin(u * 2.7f + t * 2.3f) + 0.55f * kotlin.math.sin(u * 5.9f - t * 3.4f + 1.3f))
                    if (i == 0) { top.moveTo(x, y); body2.moveTo(x, y) } else { top.lineTo(x, y); body2.lineTo(x, y) }
                }
                body2.lineTo(c.x + ir, c.y + ir + 2f); body2.lineTo(c.x - ir, c.y + ir + 2f); body2.close()
                val clip = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, ir)) }
                clipPath(clip) {
                    val lc = pickColour(choice, GlassSettings["fillHue"], songTheme)
                    if (lc == null && fb != null) drawPath(body2, fb, alpha = la)
                    else {
                        val col = lc ?: main
                        drawPath(body2, Brush.verticalGradient(listOf(lerp(col, Color.White, 0.18f), lerp(col, Color.Black, 0.25f)), startY = surf - ir * 0.2f, endY = c.y + ir), alpha = la)
                    }
                    // The bright line where the surface meets the glass.
                    drawPath(top, Color.White.copy(alpha = 0.55f * la), style = Stroke(1.5.dp.toPx()))
                }
            }
            if (glass) {
                // A glossy bead.
                val rr = 20.dp.toPx() * sz
                drawCircle(Color.Black.copy(alpha = 0.22f), rr + 2.dp.toPx(), c + Offset(0f, 2.dp.toPx()))
                if (style == 3) drawCircle(body, rr, c)
                else drawCircle(Brush.radialGradient(listOf(lerp(body, Color.White, 0.25f), body), center = c + Offset(-rr * 0.3f, -rr * 0.35f), radius = rr * 1.4f), rr, c)
                liquidIn(rr)
                if (shine > 0f) drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = (0.8f * shine).coerceAtMost(1f)), Color.White.copy(alpha = 0f)), startY = c.y - rr, endY = c.y), rr * 0.78f, c + Offset(0f, -rr * 0.32f))
                if (ringW > 0) drawCircle(ringCol ?: Color.White.copy(alpha = if (style == 3) 0.85f else 0.6f), rr, c, style = Stroke((ringW * 0.75f).dp.toPx()))
            } else {
                val ring = ringCol ?: Pal.Ink
                if (ringW > 0) drawCircle(ring, 22.dp.toPx() * sz + (ringW * 0.5f).dp.toPx(), c)
                drawCircle(Pal.White, 22.dp.toPx() * sz, c)
                drawCircle(if (style == 3) Pal.White else body, 18.dp.toPx() * sz, c)
                liquidIn(18.dp.toPx() * sz)
                if (style == 3) drawCircle(Pal.Ink, 18.dp.toPx() * sz, c, style = Stroke(2.dp.toPx()))
                if (shine > 0f) drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = (0.45f * shine).coerceAtMost(1f)), Color.White.copy(alpha = 0f)), startY = c.y - 18.dp.toPx() * sz, endY = c.y), 14.dp.toPx() * sz, c + Offset(0f, -5.dp.toPx() * sz))
            }
        }

        // Speed and time label above the needle while dragging. It may overlap the title.
        if (dragging) {
            val bubbleW = with(density) { 140.dp.toPx() }
            val x = (thumbX - bubbleW / 2).coerceIn(0f, (widthPx - bubbleW).coerceAtLeast(0f))
            val y = cy - with(density) { 104.dp.toPx() }
            Column(
                Modifier
                    .zIndex(5f)
                    .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .width(140.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Pal.White)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Pal.Ink)
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Cond(TIER_NAME[tier], 16.sp, color = Pal.White)
                Cond(fmt(dragPos, 2), 26.sp, color = Pal.White)
            }
        }
    }
}

/**
 * The drag area in the A/B adjust panel: a zoomed 4-second window centred on the marker.
 * Drag sideways to move it; move up or down while dragging for finer control.
 */
@Composable
fun ScrubPad(
    value: Long,
    color: Color,
    vibrate: Boolean,
    onChange: (Long) -> Long,
    onTier: (Int) -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val valueNow by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val tierCb by rememberUpdatedState(onTier)
    val endCb by rememberUpdatedState(onEnd)
    val vib by rememberUpdatedState(vibrate)
    val windowMs = 4000f

    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .height(110.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Pal.Card)
            .drawBehind {
                drawRoundRect(
                    Pal.Border, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
                    cornerRadius = CornerRadius(10.dp.toPx()),
                )
            }
            .pointerInput(Unit) {
                val tierPx = TIER_DP.map { it.dp.toPx() }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var tier = 0
                    tierCb(0)
                    var acc = valueNow.toFloat()
                    var lastX = down.position.x
                    val y0 = down.position.y
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) { ch.consume(); break }
                        val k = tierFor(abs(ch.position.y - y0), tierPx)
                        if (k != tier) {
                            tier = k; tierCb(k)
                            if (vib) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        val dx = ch.position.x - lastX
                        lastX = ch.position.x
                        // Dragging right moves the marker later.
                        acc += dx / size.width * windowMs * TIER_SPEED[tier]
                        // The panel clamps the value (A stays before B); follow the clamped value.
                        val applied = change(acc.toLong())
                        if (abs(applied - acc) >= 1f) acc = applied.toFloat()
                        ch.consume()
                    }
                    endCb()
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) { drawTicks(value, windowMs, color) }
    }
}

private fun DrawScope.drawTicks(value: Long, windowMs: Float, color: Color) {
    val pxPerMs = size.width / windowMs
    val center = size.width / 2
    val half = (windowMs / 2).toLong() + 100
    var t = Math.floorDiv(value - half, 100L) * 100L
    while (t <= value + half) {
        val x = center + (t - value) * pxPerMs
        val major = Math.floorMod(t, 1000L) == 0L
        val h = if (major) 46.dp.toPx() else 22.dp.toPx()
        drawLine(
            if (major) Color(0xFF8A929B) else Color(0xFFC9CED5),
            Offset(x, size.height - h), Offset(x, size.height),
            strokeWidth = if (major) 2.dp.toPx() else 1.dp.toPx(),
        )
        t += 100
    }
    drawRect(color, Offset(center - 2.dp.toPx(), 0f), Size(4.dp.toPx(), size.height))
}


/** State of the playhead's liquid. Read while drawing, so only the bar redraws. */
private class Liquid {
    var x = 0f
    var tilt by androidx.compose.runtime.mutableFloatStateOf(0f)
    var time by androidx.compose.runtime.mutableFloatStateOf(0f)
}
