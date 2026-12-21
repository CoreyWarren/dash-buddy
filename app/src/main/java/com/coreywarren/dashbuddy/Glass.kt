package com.coreywarren.dashbuddy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The Glass style (Settings → Now Playing look), modelled on Windows 7 Aero:
 * thin see-through panes over a blurred copy of the cover, a faint diagonal reflection, a hairline
 * light edge, and a soft glow rising from below when pressed. Over a dark cover the glass is
 * smoked dark with white text; over a light cover it's clear with black text.
 */
enum class GlassMode { None, Light, Dark }

val LocalGlass = compositionLocalOf { GlassMode.None }

/** Corner radius for glass panes: smaller, like Aero tiles. */
val GlassRadius = 8.dp

/** Swaps the usual dark text colours for light ones on dark glass. */
@Composable
fun onGlass(c: Color): Color {
    if (LocalGlass.current != GlassMode.Dark) return c
    return when (c) {
        Pal.Ink -> Color.White
        Pal.Dim -> Color(0xFFD3D8DE)
        Pal.Blue -> Color(0xFFA9CBFF)
        else -> c
    }
}

/** The pane's tint: clear for light glass, smoked for dark. */
fun GlassMode.tint(): Color = if (this == GlassMode.Dark) Color.Black.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.26f)

/**
 * The Aero finish, drawn over the pane's fill and under its icon:
 * - a faint diagonal reflection across the whole pane (strongest top-left, gone by the middle);
 * - while pressed, a soft glow rising from the bottom edge, in [glow];
 * - a hairline light edge inside and a faint dark line outside.
 */
fun Modifier.glassFinish(mode: GlassMode, pressed: State<Boolean>, glow: Color, radius: Dp = GlassRadius): Modifier = drawWithContent {
    val r = radius.toPx()
    val dark = mode == GlassMode.Dark
    // Reflection: a broad diagonal sheen, then a thin brighter streak, as on Aero window frames.
    drawRoundRect(
        Brush.linearGradient(
            0f to Color.White.copy(alpha = if (dark) 0.16f else 0.30f),
            0.42f to Color.White.copy(alpha = if (dark) 0.05f else 0.08f),
            0.43f to Color.White.copy(alpha = 0f),
            1f to Color.White.copy(alpha = 0f),
            start = Offset(0f, 0f), end = Offset(size.width * 0.75f, size.height * 1.4f),
        ),
        cornerRadius = CornerRadius(r),
    )
    if (pressed.value) {
        drawRoundRect(
            Brush.radialGradient(
                listOf(glow.copy(alpha = 0.75f), glow.copy(alpha = 0f)),
                center = Offset(size.width / 2f, size.height * 1.05f), radius = size.width * 0.6f,
            ),
            cornerRadius = CornerRadius(r),
        )
    }
    drawContent()
    val w = 1.dp.toPx()
    drawRoundRect(Color.White.copy(alpha = if (dark) 0.35f else 0.70f), topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r), style = Stroke(w))
    drawRoundRect(Color.Black.copy(alpha = if (dark) 0.35f else 0.12f), topLeft = Offset(-w / 2, -w / 2), size = Size(size.width + w, size.height + w), cornerRadius = CornerRadius(r + w / 2), style = Stroke(w))
}

/** The lightest of the current cover colours, for glows. */
fun SongTheme.glowColor(): Color = cols.take(count).map { it.value }.maxByOrNull { 0.2126f * it.red + 0.7152f * it.green + 0.0722f * it.blue } ?: Color.White
