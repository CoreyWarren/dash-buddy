package com.coreywarren.dashbuddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/*
 * Invert: a part (text, icons, timeline…) takes the colour opposite to whatever is right behind it.
 *
 * How: the part draws, in its own little layer, the glass scene as seen from its spot on screen,
 * blurred a bit more (Invert smoothness) so neighbouring areas blend into soft gradients. A small GPU
 * program turns every point of that into its opposite: the complementary hue, and a brightness
 * always [gap] away (darker if the background is light, lighter if it's dark), so grey never lands
 * on grey. Then only the part's own shape is kept. Everything stays on the graphics chip.
 */

private const val INVERT_SRC = """
uniform shader content;
uniform float gap;
half4 main(float2 p) {
    half4 c = content.eval(p);
    float a = max(float(c.a), 0.0001);
    float3 rgb = clamp(float3(c.rgb) / a, 0.0, 1.0);
    float3 W = float3(0.2126, 0.7152, 0.0722);
    float L = dot(rgb, W);
    float mx = max(max(rgb.r, rgb.g), rgb.b);
    float mn = min(min(rgb.r, rgb.g), rgb.b);
    // The opposite hue, same lightness.
    float3 comp = float3(mx + mn) - rgb;
    // Always [gap] away in brightness.
    float Lt = clamp(L < 0.5 ? L + gap : L - gap, 0.0, 1.0);
    float3 o = comp + (Lt - dot(comp, W));
    // Keep it a real colour: pull towards grey of that brightness if it overflows.
    float hi = max(max(o.r, o.g), o.b);
    float lo = min(min(o.r, o.g), o.b);
    float k = 1.0;
    if (hi > 1.0) k = min(k, (1.0 - Lt) / max(hi - Lt, 0.0001));
    if (lo < 0.0) k = min(k, Lt / max(Lt - lo, 0.0001));
    o = Lt + (o - Lt) * k;
    return half4(half3(o), 1.0);
}
"""

/** How strongly a part is inverted (0 = not at all), from the global setting and the part's own. */
fun invertStrength(part: String): Float {
    if (NowGlass.mode == GlassMode.None || android.os.Build.VERSION.SDK_INT < 33) return 0f
    return when (GlassSettings["inv_p_$part"]) {
        1 -> 0f
        2 -> GlassSettings["inv_s_$part"] / 100f
        else -> if (GlassSettings["inv_on"] == 1) GlassSettings["inv_str"] / 100f else 0f
    }
}

/** The parts that can be inverted, with their names in Settings. */
val INVERT_PARTS = listOf(
    "title" to "Title", "artist" to "Artist", "album" to "Album", "time" to "Times",
    "header" to "Header and its icons", "buttons" to "Button symbols", "bars" to "Up next bar and tabs", "timeline" to "Timeline",
)

/**
 * Draws [content] in the colours opposite to what's behind it, at [strength] (blending with its
 * normal colours below 1). [tintOver] is any glass shade between the page and this part (a pane or bar).
 */
@Composable
fun InvertLayer(strength: Float, tintOver: Color = Color.Transparent, content: @Composable () -> Unit) {
    if (strength <= 0.01f) { content(); return }
    val holder = remember { arrayOfNulls<Any>(1) }
    val gap = GlassSettings["inv_gap"] / 100f
    Box {
        if (strength < 0.99f) content()
        Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = strength.coerceIn(0f, 1f) }) {
            // What's behind, inverted.
            Box(Modifier.matchParentSize().graphicsLayer { renderEffect = invertEffect(gap, holder) }) {
                GlassScene(Modifier.matchParentSize(), extraBlur = GlassSettings["inv_smooth"].dp, page = true)
                if (tintOver.alpha > 0f) Box(Modifier.matchParentSize().background(tintOver))
            }
            // Keep only the part's own shape.
            Box(Modifier.drawWithContent {
                drawIntoCanvas { c ->
                    c.saveLayer(Rect(Offset(-size.width, -size.height), Offset(size.width * 2, size.height * 2)), Paint().apply { blendMode = BlendMode.DstIn })
                    drawContent()
                    c.restore()
                }
            }) { content() }
        }
    }
}

private fun invertEffect(gap: Float, holder: Array<Any?>): androidx.compose.ui.graphics.RenderEffect? {
    if (android.os.Build.VERSION.SDK_INT < 33) return null
    val sh = (holder[0] as? android.graphics.RuntimeShader) ?: runCatching { android.graphics.RuntimeShader(INVERT_SRC) }
        .onFailure { DebugLog.log("ui", "invert shader failed: $it") }.getOrNull()?.also { holder[0] = it }
        ?: return null
    sh.setFloatUniform("gap", gap)
    return android.graphics.RenderEffect.createRuntimeShaderEffect(sh, "content").asComposeRenderEffect()
}
