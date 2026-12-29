package com.coreywarren.dashbuddy

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Styles for the Now Playing text (title, artist, album, times): colour, outline, drop shadow,
 * glow (behind or in front) and a glass shine on the letters. All in Settings → Glass → Now Playing text.
 */
object TextLook {
    val groups = listOf("title" to "Title", "artist" to "Artist", "album" to "Album", "time" to "Times")

    /** Per-group setting names → (default, min, max, step). */
    fun specFor(g: String): List<Pair<String, IntArray>> = listOf(
        "t_${g}_col" to intArrayOf(0, 0, 12, 1),
        "t_${g}_hue" to intArrayOf(0, 0, 360, 5),
        "t_${g}_line" to intArrayOf(3, 0, 20, 1),
        "t_${g}_lineCol" to intArrayOf(0, 0, 12, 1),
        "t_${g}_lineHue" to intArrayOf(0, 0, 360, 5),
        "t_${g}_lineA" to intArrayOf(80, 0, 100, 1),
        "t_${g}_shadow" to intArrayOf(0, 0, 30, 1),
        "t_${g}_shadowA" to intArrayOf(50, 0, 100, 1),
        "t_${g}_glow" to intArrayOf(0, 0, 40, 1),
        "t_${g}_glowCol" to intArrayOf(0, 0, 12, 1),
        "t_${g}_glowHue" to intArrayOf(0, 0, 360, 5),
        "t_${g}_glowA" to intArrayOf(70, 0, 100, 1),
        "t_${g}_glowFront" to intArrayOf(0, 0, 1, 1),
        "t_${g}_glass" to intArrayOf(0, 0, 100, 1),
        "t_${g}_glowFeather" to intArrayOf(70, 0, 100, 1),
        "t_${g}_glowAfter" to intArrayOf(1, 0, 1, 1),
    )

    val allSpecs: List<Pair<String, IntArray>> get() = groups.flatMap { specFor(it.first) }
}

private fun lumOf(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

/**
 * One line of Now Playing text drawn in layers: glow behind, outline, the letters (with shadow and
 * glass shine), glow in front. [defaultColor] is used when the colour setting is Default.
 */
@Composable
fun FancyText(text: String, group: String, style: TextStyle, defaultColor: Color, modifier: Modifier = Modifier) {
    fun v(k: String) = GlassSettings["t_${group}_$k"]
    val theme = LocalSongTheme.current
    val density = LocalDensity.current
    val col = pickColour(v("col"), v("hue"), theme) ?: defaultColor
    val inv = invertStrength(group)
    val lineW = v("line") * 0.5f
    // Default outline: opposite of the letters. With inverted letters, that's the background's own side.
    val lineCol = (pickColour(v("lineCol"), v("lineHue"), theme)
        ?: if (inv > 0.5f) (if (pageLum() > 0.5f) Color.White else Color.Black)
        else (if (lumOf(col) < 0.5f) Color.White else Color.Black))
        .copy(alpha = v("lineA") / 100f)
    val shadow = v("shadow")
    val glow = v("glow")
    val glowCol = (pickColour(v("glowCol"), v("glowHue"), theme) ?: col).copy(alpha = v("glowA") / 100f)
    val glass = v("glass") / 100f

    val base = style.copy(color = col)
    @Composable
    fun layer(s: TextStyle, m: Modifier = Modifier) =
        Text(text, m, style = s, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)

    Box(modifier) {
        val glowLayer: @Composable () -> Unit = {
            // Size = how far it reaches; feathering = how much of that is soft (0 = a solid band).
            val feather = v("glowFeather") / 100f
            val start = if (v("glowAfter") == 1) lineW else 0f
            val solid = glow * (1f - feather) + start
            val soft = (glow * feather).coerceAtLeast(0.5f)
            val px = with(density) { (solid * 2f).dp.toPx() }
            if (solid > 0f) layer(
                base.copy(color = glowCol, drawStyle = Stroke(px, join = StrokeJoin.Round)),
                Modifier.blur(soft.dp, BlurredEdgeTreatment.Unbounded),
            )
            layer(base.copy(color = glowCol), Modifier.blur(soft.dp, BlurredEdgeTreatment.Unbounded))
        }
        if (glow > 0 && v("glowFront") == 0) glowLayer()
        if (lineW > 0f) {
            val px = with(density) { (lineW * 2f).dp.toPx() }
            val lineBrush: Brush? = if (glass > 0f) Brush.verticalGradient(
                listOf(lerp(lineCol, Color.White, 0.6f * glass), lineCol, lineCol.copy(alpha = lineCol.alpha * (1f - 0.5f * glass)))
            ) else null
            layer(
                if (lineBrush != null) base.copy(brush = lineBrush, drawStyle = Stroke(px, join = StrokeJoin.Round))
                else base.copy(color = lineCol, drawStyle = Stroke(px, join = StrokeJoin.Round)),
            )
        }
        val sh = if (shadow > 0) Shadow(
            Color.Black.copy(alpha = v("shadowA") / 100f),
            Offset(0f, with(density) { (shadow * 0.35f).dp.toPx() }),
            with(density) { shadow.dp.toPx() },
        ) else null
        // The letters themselves, inverted against what's behind them if Invert is on.
        if (sh != null && inv > 0f) layer(base.copy(color = Color.Transparent, shadow = sh))
        InvertLayer(inv) {
            if (glass > 0f) {
                // Glass letters: a bright upper half with a hard edge across the middle, like Aero.
                val top = lerp(col, Color.White, 0.75f * glass)
                val mid = lerp(col, Color.White, 0.35f * glass)
                val bottom = lerp(col, Color.Black, 0.2f * glass)
                layer(base.copy(
                    brush = Brush.verticalGradient(0f to top, 0.48f to mid, 0.52f to col, 1f to bottom),
                    shadow = if (inv > 0f) null else sh,
                ))
            } else layer(base.copy(shadow = if (inv > 0f) null else sh))
        }
        if (glow > 0 && v("glowFront") == 1) Box(Modifier.graphicsLayer { alpha = 0.8f }) { glowLayer() }
    }
}
