package com.coreywarren.dashbuddy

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
 * The Glass style (Settings → Now Playing style): frosted, glossy controls over a blurred copy
 * of the cover, in the spirit of Windows Aero.
 */
val LocalGlass = compositionLocalOf { false }

/**
 * The glass finish drawn over a button's fill, under its icon:
 * - a glossy shine across the top half (gone while pressed, Aero-style);
 * - a slight darkening while pressed;
 * - a bright edge just inside the border and a faint dark line outside it.
 */
fun Modifier.glassFinish(pressed: State<Boolean>, radius: Dp = 12.dp, strongShine: Boolean = false): Modifier = drawWithContent {
    val r = radius.toPx()
    val down = pressed.value
    if (down) drawRoundRect(Color.Black.copy(alpha = 0.14f), cornerRadius = CornerRadius(r))
    else {
        val inset = 3.dp.toPx()
        drawRoundRect(
            Brush.verticalGradient(
                listOf(Color.White.copy(alpha = if (strongShine) 0.72f else 0.85f), Color.White.copy(alpha = 0.08f)),
                startY = inset, endY = size.height * 0.5f,
            ),
            topLeft = Offset(inset, inset),
            size = Size(size.width - 2 * inset, size.height * 0.48f),
            cornerRadius = CornerRadius((r - inset).coerceAtLeast(2f), (r - inset).coerceAtLeast(2f)),
        )
    }
    drawContent()
    val w = 1.dp.toPx()
    drawRoundRect(Color.White.copy(alpha = if (down) 0.5f else 0.9f), topLeft = Offset(w, w), size = Size(size.width - 2 * w, size.height - 2 * w), cornerRadius = CornerRadius(r - w), style = Stroke(w))
    drawRoundRect(Color.Black.copy(alpha = 0.14f), cornerRadius = CornerRadius(r), style = Stroke(w * 0.8f))
}

/** The lightest of the current cover colours, for the Play button's glow. */
fun SongTheme.glowColor(): Color = cols.take(count).map { it.value }.maxByOrNull { 0.2126f * it.red + 0.7152f * it.green + 0.0722f * it.blue } ?: Color.White
