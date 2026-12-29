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
        // Whole page (Now Playing background)
        "bgBright" to intArrayOf(100, 0, 200, 5),
        "bgSat" to intArrayOf(100, 0, 300, 5),
        "pageFrost" to intArrayOf(0, 0, 400, 5),
        "pageTint" to intArrayOf(0, 0, 100, 1),
        "pageTintColor" to intArrayOf(0, 0, 12, 1),
        "pageTintHue" to intArrayOf(0, 0, 360, 5),
        "statusIcons" to intArrayOf(0, 0, 2, 1),
        // Liquid inside the playhead
        "fillLevel" to intArrayOf(0, 0, 100, 1),
        "fillColor" to intArrayOf(1, 0, 12, 1),
        "fillHue" to intArrayOf(0, 0, 360, 5),
        "fillAlpha" to intArrayOf(90, 0, 100, 1),
        "fillWave" to intArrayOf(40, 0, 100, 1),
        "fillSlosh" to intArrayOf(50, 0, 100, 1),
        "fillBeat" to intArrayOf(30, 0, 100, 1),
        "thumbRing" to intArrayOf(0, 0, 12, 1),
        "thumbRingHue" to intArrayOf(0, 0, 360, 5),
        "thumbRingW" to intArrayOf(2, 0, 20, 1),
        // Timeline
        "seekThick" to intArrayOf(10, 4, 40, 1),
        "seekPlayed" to intArrayOf(0, 0, 12, 1),
        "seekPlayedHue" to intArrayOf(0, 0, 360, 5),
        "seekRest" to intArrayOf(0, 0, 12, 1),
        "seekRestHue" to intArrayOf(210, 0, 360, 5),
        "seekRestAlpha" to intArrayOf(40, 0, 100, 1),
        "seekGlow" to intArrayOf(0, 0, 100, 1),
        "seekShine" to intArrayOf(100, 0, 300, 5),
        "seekBeat" to intArrayOf(0, 0, 100, 1),
        "playMatch" to intArrayOf(0, 0, 1, 1),
        // Invert (Settings → Look → Overall)
        "inv_on" to intArrayOf(1, 0, 1, 1),
        "inv_str" to intArrayOf(100, 0, 100, 1),
        "inv_gap" to intArrayOf(50, 10, 100, 1),
        "inv_smooth" to intArrayOf(12, 0, 120, 1),
        // Glow feathering: 0 = a solid band, 100 = fades all the way
        "seekGlowFeather" to intArrayOf(70, 0, 100, 1),
        "onGlowFeather" to intArrayOf(70, 0, 100, 1),
        // Pop-ups (Settings → Pop-ups)
        "pop_on" to intArrayOf(1, 0, 1, 1),
        "pop_words" to intArrayOf(1, 0, 1, 1),
        "pop_size" to intArrayOf(100, 60, 200, 5),
        "pop_time" to intArrayOf(1300, 400, 4000, 100),
        "pop_glass" to intArrayOf(0, 0, 1, 1),
        "pop_ok" to intArrayOf(0, 0, 12, 1),
        "pop_okHue" to intArrayOf(140, 0, 360, 5),
        "pop_info" to intArrayOf(0, 0, 12, 1),
        "pop_infoHue" to intArrayOf(215, 0, 360, 5),
        "pop_bad" to intArrayOf(0, 0, 12, 1),
        "pop_badHue" to intArrayOf(0, 0, 360, 5),
        // Shuffle and Repeat while on
        "onStyle" to intArrayOf(0, 0, 2, 1),
        "onColor" to intArrayOf(0, 0, 12, 1),
        "onHue" to intArrayOf(140, 0, 360, 5),
        "offDim" to intArrayOf(45, 0, 90, 1),
        // Glass for the Settings pages (not part of look presets)
        "s_on" to intArrayOf(0, 0, 1, 1),
        "s_bg" to intArrayOf(0, 0, 1, 1),
        "s_blur" to intArrayOf(50, 0, 300, 5),
        "s_haze" to intArrayOf(35, 0, 100, 1),
        "s_swirl" to intArrayOf(30, 0, 100, 1),
        "s_frost" to intArrayOf(16, 0, 200, 1),
        "s_shade" to intArrayOf(55, 0, 100, 1),
        "s_shine" to intArrayOf(100, 0, 300, 5),
    ).apply {
        TextLook.allSpecs.forEach { (k, v) -> put(k, v) }
        INVERT_PARTS.forEach { (p, _) ->
            put("inv_p_$p", intArrayOf(if (p == "timeline") 1 else 0, 0, 2, 1))
            put("inv_s_$p", intArrayOf(100, 0, 100, 1))
        }
    }
    val values = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    /** Temporary values while the look editor shows a setting off (not saved). */
    val preview = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    operator fun get(k: String): Int = preview[k] ?: values[k] ?: spec[k]!![0]
    /** The saved value, ignoring any preview. */
    fun base(k: String): Int = values[k] ?: spec[k]!![0]
    fun set(k: String, v: Int) { val s = spec[k]!!; values[k] = v.coerceIn(s[1], s[2]) }
    fun load(p: android.content.SharedPreferences) { spec.keys.forEach { k -> if (p.contains("g_$k")) values[k] = p.getInt("g_$k", spec[k]!![0]) } }
    fun save(e: android.content.SharedPreferences.Editor) { spec.keys.forEach { k -> e.putInt("g_$k", base(k)) } }
    fun reset() { values.clear() }
}

/** What the glass scene needs, shared between Now Playing and the bars around it. */
object NowGlass {
    var art by androidx.compose.runtime.mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var theme by androidx.compose.runtime.mutableStateOf<SongTheme?>(null)
    var mode by androidx.compose.runtime.mutableStateOf(GlassMode.None)
    /** How light the current cover is, 0 to 1 (from its saved colours). */
    var lum by androidx.compose.runtime.mutableFloatStateOf(0.8f)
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
    /** The page itself (background and status strip): adds the page frost and tint. */
    page: Boolean = false,
) {
    val art = NowGlass.art
    val theme = NowGlass.theme
    val dark = NowGlass.mode == GlassMode.Dark
    val density = androidx.compose.ui.platform.LocalDensity.current
    val o = androidx.compose.runtime.remember { FloatArray(2) }
    // Bumped when the pane moves, so its view of the scene is redrawn (panning the look editor's preview).
    val moved = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val shaderHolder = androidx.compose.runtime.remember { arrayOfNulls<Any>(1) }
    val field = androidx.compose.runtime.remember { NoiseBrush() }
    val coverPx = with(density) { coverBlur.toPx() }
    val frostPx = with(density) { (extraBlur + (if (page) GlassSettings["pageFrost"].dp else 0.dp)).toPx() }
    val pageTint = if (page) GlassSettings["pageTint"] / 100f else 0f
    val pageTintCol = if (pageTint > 0f) (pickColour(GlassSettings["pageTintColor"], GlassSettings["pageTintHue"], theme)
        ?: (if (dark) Color.Black else Color.White)) else Color.Transparent
    val coverFilter = coverColorFilter()
    val refrPx = with(density) { refract.toPx() }
    // Layers: the cover (blurred by the background blur), the colour pattern blended onto it, the haze
    // over both; then the whole window is frosted (extra blur) and bent (refraction) as one piece of glass.
    androidx.compose.foundation.layout.Box(
        modifier
            .androidxOnPlaced(o, moved)
            .graphicsLayer {
                clip = true
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                renderEffect = glassEffect(frostPx, refrPx, disperse, size.width, size.height, shaderHolder)
            }
            // The page always has a solid base, so nothing behind it shows through (no cover yet, low Cover showing).
            .drawBehind { if (page) drawRect(if (dark) Color(0xFF15171A) else Color.White) }
            .drawWithContent {
                drawContent()
                moved.intValue
                if (theme != null && fieldAlpha > 0f) {
                    val b = field.brush
                    val cols = fieldColors?.invoke(theme) ?: theme.glassField()
                    if (b != null && field.update(theme, cols, size.width, SHARED_FIELD_PX, SHARED_SEED, fieldAlpha.coerceIn(0f, 1f), Offset(o[0], o[1])))
                        drawRect(b, blendMode = fieldBlendMode())
                }
                if (haze > 0f) drawRect(if (dark) Color.Black.copy(alpha = haze) else Color.White.copy(alpha = haze))
                if (pageTint > 0f) drawRect(pageTintCol.copy(alpha = pageTint))
            }
    ) {
        // The cover, cropped to fill the whole screen, seen from this spot.
        androidx.compose.foundation.layout.Box(
            Modifier.matchParentSize()
                .graphicsLayer { renderEffect = glassEffect(coverPx, 0f, 0f, size.width, size.height, arrayOfNulls(1)) }
                .drawBehind {
                    moved.intValue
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
                            colorFilter = coverFilter,
                        )
                    }
                }
        )
    }
}

private fun Modifier.androidxOnPlaced(o: FloatArray, moved: androidx.compose.runtime.MutableIntState): Modifier = this.then(
    Modifier.onGloballyPositioned {
        val p = it.positionInRoot()
        if (p.x != o[0] || p.y != o[1]) { o[0] = p.x; o[1] = p.y; moved.intValue++ }
    }
)


/** How the colour pattern mixes with the cover behind it. */
val FIELD_BLEND_NAMES = listOf("Paint over", "Soft tint", "Strong tint", "Lighten", "Darken", "Recolour")

fun fieldBlendMode(): androidx.compose.ui.graphics.BlendMode = when (GlassSettings["fieldBlend"]) {
    1 -> androidx.compose.ui.graphics.BlendMode.Softlight
    2 -> androidx.compose.ui.graphics.BlendMode.Overlay
    3 -> androidx.compose.ui.graphics.BlendMode.Screen
    4 -> androidx.compose.ui.graphics.BlendMode.Multiply
    5 -> androidx.compose.ui.graphics.BlendMode.Color
    else -> androidx.compose.ui.graphics.BlendMode.SrcOver
}


/** Brightness and colour strength of the cover in the glass scene (Settings → Background). */
fun coverColorFilter(): androidx.compose.ui.graphics.ColorFilter? {
    val b = GlassSettings["bgBright"] / 100f
    val sat = GlassSettings["bgSat"] / 100f
    if (kotlin.math.abs(b - 1f) < 0.01f && kotlin.math.abs(sat - 1f) < 0.01f) return null
    val m = androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(sat) }
    m.timesAssign(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
        b, 0f, 0f, 0f, 0f,
        0f, b, 0f, 0f, 0f,
        0f, 0f, b, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )))
    return androidx.compose.ui.graphics.ColorFilter.colorMatrix(m)
}

/* Colour choices used by several settings. 0 means each setting's own default. */
val COLOUR_NAMES = listOf("Default", "Swirl", "Main colour", "Opposite", "Red", "Orange", "Yellow", "Green", "Blue", "Purple", "White", "Black", "Custom")
const val COLOUR_PATTERN = 1
const val COLOUR_CUSTOM = 12
private val FIXED_COLOURS = listOf(
    Color(0xFFE8202A), Color(0xFFFF8A00), Color(0xFFFFD21F), Color(0xFF22C55E),
    Color(0xFF2D7FF9), Color(0xFF9B4DFF), Color.White, Color(0xFF111418),
)

/** The cover colour that covers the most of the cover. */
fun SongTheme.mainColour(): Color {
    val cs = cols.take(count).map { it.value }
    if (cs.isEmpty()) return Color(0xFF2D7FF9)
    val w = weights.value
    return cs.indices.maxByOrNull { w.getOrElse(it) { 0f } }?.let { cs[it] } ?: cs[0]
}

/** The colour across the colour wheel, kept bright enough to see. */
fun Color.opposite(): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.argb(255, (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()), hsv)
    hsv[0] = (hsv[0] + 180f) % 360f
    hsv[1] = hsv[1].coerceAtLeast(0.55f)
    hsv[2] = hsv[2].coerceAtLeast(0.6f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** The chosen colour, or null for Default and Pattern (the caller draws those its own way). */
fun pickColour(choice: Int, hue: Int, theme: SongTheme?): Color? = when (choice) {
    2 -> theme?.mainColour() ?: Color(0xFF2D7FF9)
    3 -> (theme?.mainColour() ?: Color(0xFF2D7FF9)).opposite()
    in 4..11 -> FIXED_COLOURS[choice - 4]
    COLOUR_CUSTOM -> Color.hsv(hue.toFloat().coerceIn(0f, 359.9f), 0.85f, 0.95f)
    else -> null
}


/** How light the Now Playing page looks, 0 to 1: the cover, then the milky layer and page shade over it. */
fun pageLum(): Float {
    val dark = NowGlass.mode == GlassMode.Dark
    var l = NowGlass.lum
    val h = GlassSettings["bgHaze"] / 100f
    l = l * (1f - h) + (if (dark) 0f else 1f) * h
    val t = GlassSettings["pageTint"] / 100f
    if (t > 0f) {
        val c = pickColour(GlassSettings["pageTintColor"], GlassSettings["pageTintHue"], NowGlass.theme) ?: (if (dark) Color.Black else Color.White)
        l = l * (1f - t) + (0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue) * t
    }
    return l
}

/** How light the bottom bars look: the page with the bar shade over it. */
fun barLum(): Float {
    val t = GlassSettings["barTint"] / 100f
    return pageLum() * (1f - t) + (if (NowGlass.mode == GlassMode.Dark) 0f else 1f) * t
}
