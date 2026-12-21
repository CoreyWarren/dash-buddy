package com.coreywarren.dashbuddy

import androidx.compose.runtime.setValue

import androidx.compose.runtime.getValue

import androidx.compose.ui.graphics.asComposeRenderEffect

import androidx.compose.ui.layout.positionInRoot

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.draw.drawBehind

import androidx.compose.ui.graphics.graphicsLayer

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
fun GlassMode.tint(): Color = (if (this == GlassMode.Dark) Color.Black else Color.White).copy(alpha = GlassSettings["paneTint"] / 100f)

/**
 * The Aero finish, drawn over the pane's fill and under its icon:
 * - a faint diagonal reflection across the whole pane (strongest top-left, gone by the middle);
 * - while pressed, a soft glow rising from the bottom edge, in [glow];
 * - a hairline light edge inside and a faint dark line outside.
 */
fun Modifier.glassFinish(mode: GlassMode, pressed: State<Boolean>, glow: Color, radius: Dp = GlassRadius): Modifier = drawWithContent {
    val r = radius.toPx()
    val dark = mode == GlassMode.Dark
    // Reflection: a faint diagonal sheen across the pane, as on Aero window frames.
    drawRoundRect(
        Brush.linearGradient(
            0f to Color.White.copy(alpha = (if (dark) 0.09f else 0.16f) * GlassSettings["paneShine"] / 100f),
            0.42f to Color.White.copy(alpha = (if (dark) 0.03f else 0.05f) * GlassSettings["paneShine"] / 100f),
            0.44f to Color.White.copy(alpha = 0f),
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
    // Edge: light catching the top-left of the glass and fading away round the pane, no hard outline.
    val w = 1.dp.toPx()
    drawRoundRect(
        Brush.linearGradient(
            listOf(Color.White.copy(alpha = ((if (dark) 0.22f else 0.38f) * GlassSettings["paneEdge"] / 100f).coerceAtMost(1f)), Color.White.copy(alpha = 0.04f * GlassSettings["paneEdge"] / 100f), Color.White.copy(alpha = ((if (dark) 0.08f else 0.14f) * GlassSettings["paneEdge"] / 100f).coerceAtMost(1f))),
            start = Offset(0f, 0f), end = Offset(size.width, size.height),
        ),
        topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r), style = Stroke(w),
    )
}

/** The lightest of the current cover colours, for glows. */
fun SongTheme.glowColor(): Color = cols.take(count).map { it.value }.maxByOrNull { 0.2126f * it.red + 0.7152f * it.green + 0.0722f * it.blue } ?: Color.White

/* ------------------------------------------------------------------------------------------------
 * Glass settings. Every number here is adjustable in Settings → Now Playing look → Glass.
 * ---------------------------------------------------------------------------------------------- */

object GlassSettings {
    /** name → (default, min, max, step, unit) */
    val spec: LinkedHashMap<String, IntArray> = linkedMapOf(
        "bgBlur" to intArrayOf(60, 0, 400, 5),
        "bgCover" to intArrayOf(85, 0, 100, 1),
        "bgHaze" to intArrayOf(28, 0, 100, 1),
        "bgPattern" to intArrayOf(35, 0, 100, 1),
        "fieldScale" to intArrayOf(100, 10, 500, 5),
        "fieldBalance" to intArrayOf(55, 0, 100, 1),
        "fieldBlend" to intArrayOf(1, 0, 5, 1),
        "paneFrost" to intArrayOf(14, 0, 200, 1),
        "paneTint" to intArrayOf(16, 0, 100, 1),
        "paneRefract" to intArrayOf(10, 0, 120, 1),
        "paneDisperse" to intArrayOf(30, 0, 300, 5),
        "paneShine" to intArrayOf(100, 0, 400, 5),
        "paneEdge" to intArrayOf(100, 0, 400, 5),
        "playFrost" to intArrayOf(0, 0, 200, 1),
        "playRefract" to intArrayOf(12, 0, 120, 1),
        "barFrost" to intArrayOf(24, 0, 200, 1),
        "barTint" to intArrayOf(30, 0, 100, 1),
        "barRefract" to intArrayOf(0, 0, 120, 1),
        "thumbStyle" to intArrayOf(0, 0, 3, 1),
        "thumbSize" to intArrayOf(100, 40, 250, 5),
        "thumbShine" to intArrayOf(100, 0, 400, 5),
        "artEdge" to intArrayOf(1, 0, 24, 1),
        "artEdgeAlpha" to intArrayOf(60, 0, 100, 1),
        "artEdgeColor" to intArrayOf(0, 0, 3, 1),
        "artShadow" to intArrayOf(0, 0, 60, 1),
    )
    val values = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    operator fun get(k: String): Int = values[k] ?: spec[k]!![0]
    fun set(k: String, v: Int) { val s = spec[k]!!; values[k] = v.coerceIn(s[1], s[2]) }
    fun load(p: android.content.SharedPreferences) { spec.keys.forEach { k -> if (p.contains("g_$k")) values[k] = p.getInt("g_$k", spec[k]!![0]) } }
    fun save(e: android.content.SharedPreferences.Editor) { spec.keys.forEach { k -> e.putInt("g_$k", this[k]) } }
    fun reset() { values.clear() }
}

/** What the glass scene needs, shared between Now Playing and the bars around it. */
object NowGlass {
    var art by androidx.compose.runtime.mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var theme by androidx.compose.runtime.mutableStateOf<SongTheme?>(null)
    var mode by androidx.compose.runtime.mutableStateOf(GlassMode.None)
    var rootW = 1080f
    var rootH = 2400f
}

/**
 * Bends what's behind a pane like a slab of glass: a gentle lens across the middle, a stronger bend
 * near the edges (where real glass refracts most), and a slight colour split at the edges.
 */
private const val REFRACT_SRC = """
uniform shader content;
uniform float2 size;
uniform float strength;
uniform float disperse;
half4 main(float2 xy) {
    float2 c = size * 0.5;
    float2 d = (xy - c) / max(c, float2(1.0));
    float2 edge = clamp((abs(d) - 0.72) / 0.28, 0.0, 1.0);
    float2 bend = sign(d) * edge * edge;
    float2 offs = -d * strength * 0.35 - bend * strength;
    float k = disperse * length(edge);
    half4 g = content.eval(xy + offs);
    half r = content.eval(xy + offs * (1.0 + 0.35 * k)).r;
    half b = content.eval(xy + offs * (1.0 - 0.35 * k)).b;
    return half4(r, g.g, b, g.a);
}
"""

private fun blurEffect(px: Float): android.graphics.RenderEffect? =
    if (android.os.Build.VERSION.SDK_INT >= 31 && px > 0.5f) android.graphics.RenderEffect.createBlurEffect(px, px, android.graphics.Shader.TileMode.CLAMP) else null

/** Blur (if any), then refraction (Android 13+), as one effect for a layer. */
fun glassEffect(blurPx: Float, refractPx: Float, disperse: Float, w: Float, h: Float, holder: Array<Any?>): androidx.compose.ui.graphics.RenderEffect? {
    val blur = blurEffect(blurPx)
    var out: android.graphics.RenderEffect? = blur
    if (android.os.Build.VERSION.SDK_INT >= 33 && refractPx > 0.5f) {
        val sh = (holder[0] as? android.graphics.RuntimeShader) ?: runCatching { android.graphics.RuntimeShader(REFRACT_SRC) }
            .onFailure { DebugLog.log("ui", "refraction shader failed: $it") }.getOrNull()?.also { holder[0] = it }
        if (sh != null) {
            sh.setFloatUniform("size", w, h)
            sh.setFloatUniform("strength", refractPx)
            sh.setFloatUniform("disperse", disperse)
            val refr = android.graphics.RenderEffect.createRuntimeShaderEffect(sh, "content")
            out = if (blur != null) android.graphics.RenderEffect.createChainEffect(refr, blur) else refr
        }
    }
    return if (android.os.Build.VERSION.SDK_INT >= 31) out?.asComposeEffect() else null
}

@androidx.annotation.RequiresApi(31)
private fun android.graphics.RenderEffect.asComposeEffect(): androidx.compose.ui.graphics.RenderEffect = this.asComposeRenderEffect()

/**
 * A window onto the glass scene (the blurred cover, a haze, and the cover's colour field), drawn at
 * this spot on screen so every pane lines up with the background. [extraBlur] frosts it further;
 * [refract] bends it like glass. [fieldColors]/[fieldAlpha] set how the colour field shows here.
 */
@androidx.compose.runtime.Composable
fun GlassScene(
    modifier: Modifier,
    extraBlur: Dp = 0.dp,
    coverBlur: Dp = GlassSettings["bgBlur"].dp,
    refract: Dp = 0.dp,
    disperse: Float = GlassSettings["paneDisperse"] / 100f,
    coverAlpha: Float = GlassSettings["bgCover"] / 100f,
    haze: Float = GlassSettings["bgHaze"] / 100f,
    fieldAlpha: Float = GlassSettings["bgPattern"] / 100f,
    fieldColors: ((SongTheme) -> List<Color>)? = null,
) {
    val art = NowGlass.art
    val theme = NowGlass.theme
    val dark = NowGlass.mode == GlassMode.Dark
    val density = androidx.compose.ui.platform.LocalDensity.current
    val o = androidx.compose.runtime.remember { FloatArray(2) }
    val shaderHolder = androidx.compose.runtime.remember { arrayOfNulls<Any>(1) }
    val field = androidx.compose.runtime.remember { NoiseBrush() }
    val coverPx = with(density) { (coverBlur + extraBlur).toPx() }
    val fieldPx = with(density) { extraBlur.toPx() }
    val refrPx = with(density) { refract.toPx() }
    androidx.compose.foundation.layout.Box(
        modifier
            .androidxOnPlaced(o)
            .graphicsLayer {
                clip = true
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                renderEffect = glassEffect(0f, refrPx, disperse, size.width, size.height, shaderHolder)
            }
    ) {
        // The cover, cropped to fill the whole screen, seen from this spot.
        androidx.compose.foundation.layout.Box(
            Modifier.matchParentSize()
                .graphicsLayer { renderEffect = glassEffect(coverPx, 0f, 0f, size.width, size.height, shaderHolder) }
                .drawBehind {
                    val img = art
                    if (img != null && coverAlpha > 0f) {
                        val sw = NowGlass.rootW; val sh = NowGlass.rootH
                        val sc = kotlin.math.max(sw / img.width, sh / img.height)
                        val dw = img.width * sc; val dh = img.height * sc
                        drawImage(
                            img,
                            dstOffset = androidx.compose.ui.unit.IntOffset(((sw - dw) / 2f - o[0]).toInt(), ((sh - dh) / 2f - o[1]).toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize(dw.toInt(), dh.toInt()),
                            alpha = coverAlpha,
                        )
                    }
                }
        )
        // The colour field, lined up with the one behind the page.
        // The colour pattern, blended with the cover (Settings → Pattern blend).
        if (theme != null && fieldAlpha > 0f) androidx.compose.foundation.layout.Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    renderEffect = glassEffect(fieldPx, 0f, 0f, size.width, size.height, shaderHolder)
                    blendMode = fieldBlendMode()
                }
                .drawBehind {
                    val b = field.brush ?: return@drawBehind
                    val cols = fieldColors?.invoke(theme) ?: theme.glassField()
                    if (field.update(theme, cols, size.width, SHARED_FIELD_PX, SHARED_SEED, fieldAlpha.coerceIn(0f, 1f), Offset(o[0], o[1]))) drawRect(b)
                }
        )
        // The haze goes over everything, so it always shows.
        if (haze > 0f) androidx.compose.foundation.layout.Box(
            Modifier.matchParentSize().drawBehind { drawRect(if (dark) Color.Black.copy(alpha = haze) else Color.White.copy(alpha = haze)) }
        )
    }
}

private fun Modifier.androidxOnPlaced(o: FloatArray): Modifier = this.then(
    Modifier.onGloballyPositioned { val p = it.positionInRoot(); o[0] = p.x; o[1] = p.y }
)


/** How the colour pattern mixes with the cover behind it. */
val FIELD_BLEND_NAMES = listOf("Normal", "Soft light", "Overlay", "Screen", "Multiply", "Colour")

fun fieldBlendMode(): androidx.compose.ui.graphics.BlendMode = when (GlassSettings["fieldBlend"]) {
    1 -> androidx.compose.ui.graphics.BlendMode.Softlight
    2 -> androidx.compose.ui.graphics.BlendMode.Overlay
    3 -> androidx.compose.ui.graphics.BlendMode.Screen
    4 -> androidx.compose.ui.graphics.BlendMode.Multiply
    5 -> androidx.compose.ui.graphics.BlendMode.Color
    else -> androidx.compose.ui.graphics.BlendMode.SrcOver
}
