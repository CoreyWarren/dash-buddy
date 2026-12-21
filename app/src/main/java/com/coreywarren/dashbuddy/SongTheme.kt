package com.coreywarren.dashbuddy

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/* ------------------------------------------------------------------------------------------------
 * Picking colours from a cover.
 * ---------------------------------------------------------------------------------------------- */

/** A colour in OKLab, a colour space where distances match how different colours look to people. */
private data class Lab(val l: Double, val a: Double, val b: Double) {
    val chroma get() = sqrt(a * a + b * b)
    val hue get() = atan2(b, a)
}

private fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }

private fun toLab(r: Int, g: Int, b: Int): Lab {
    val R = lin(r); val G = lin(g); val B = lin(b)
    val l = cbrt(0.4122214708 * R + 0.5363325363 * G + 0.0514459929 * B)
    val m = cbrt(0.2119034982 * R + 0.6806995451 * G + 0.1073969566 * B)
    val s = cbrt(0.0883024619 * R + 0.2817188376 * G + 0.6299787005 * B)
    return Lab(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

/**
 * How different two colours look: lightness difference (contrast) plus hue difference, the latter
 * counted more when both colours are actually colourful (two greys don't differ in hue).
 */
private fun apart(x: Lab, y: Lab): Double {
    val dl = kotlin.math.abs(x.l - y.l)
    var dh = kotlin.math.abs(x.hue - y.hue)
    if (dh > Math.PI) dh = 2 * Math.PI - dh
    val colourful = minOf(x.chroma, y.chroma) / 0.15 // 0 for greys, about 1 for strong colours
    val hueGap = (dh / Math.PI) * colourful.coerceAtMost(1.0)
    val dc = kotlin.math.abs(x.chroma - y.chroma)
    return dl * 1.3 + hueGap * 0.9 + dc * 1.0
}

object ThemeStore {
    private var file: File? = null
    private val data = mutableStateMapOf<String, List<Int>>()

    fun init(ctx: Context) {
        if (file != null) return
        // themes3.json: three colours plus how much of the cover each covers (older files are ignored,
        // so every song is re-picked with the current picker).
        // themes4.json: 0.1.43 could save a song with the previous song's colours, so start fresh.
        // themes6.json: always five colours (older saves are ignored and re-picked).
        val f = File(ctx.filesDir, "themes6.json")
        file = f
        if (f.exists()) runCatching {
            val o = JSONObject(f.readText())
            o.keys().forEach { k -> val a = o.getJSONArray(k); data[k] = (0 until a.length()).map { a.getInt(it) } }
        }
    }

    fun get(key: String): List<Int>? = data[key]

    private fun save() {
        val o = JSONObject()
        data.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        runCatching { file?.writeText(o.toString()) }
    }

    fun put(key: String, colors: List<Int>) { data[key] = colors; save() }
    fun clear(key: String) { if (data.remove(key) != null) save() }
    fun clearAll() { data.clear(); save() }
    val count get() = data.size

    /**
     * Three colours from a cover that are as different from each other as possible, while each
     * still covers a fair part of the picture:
     * 1. Shrink to 64×64 and group pixels into colour buckets.
     * 2. Ignore specks (under 0.8% of the picture).
     * 3. First pick: the most common colour, nudged towards colourful ones.
     * 4. Next picks: the bucket that is furthest from everything picked (in contrast and hue),
     *    weighed a little by how much of the cover it covers.
     */
    fun extract(src: Bitmap): List<Int> {
        val side = 64
        val bmp = Bitmap.createScaledBitmap(src, side, side, true)
        val px = IntArray(side * side)
        bmp.getPixels(px, 0, side, 0, 0, side, side)
        if (bmp !== src) bmp.recycle()
        class Bucket { var n = 0; var r = 0L; var g = 0L; var b = 0L }
        val buckets = HashMap<Int, Bucket>()
        for (c in px) {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            val k = buckets.getOrPut(key) { Bucket() }
            k.n++; k.r += r; k.g += g; k.b += b
        }
        // Merge neighbouring buckets loosely by keeping the averages; then rank.
        data class Cand(val rgb: Int, val lab: Lab, val share: Double)
        val total = px.size.toDouble()
        var cands = buckets.values.map {
            val r = (it.r / it.n).toInt(); val g = (it.g / it.n).toInt(); val b = (it.b / it.n).toInt()
            Cand((0xFF shl 24) or (r shl 16) or (g shl 8) or b, toLab(r, g, b), it.n / total)
        }
        // Fold near-identical colours together so one big area isn't split into many tiny buckets.
        cands = cands.sortedByDescending { it.share }
        val folded = ArrayList<Cand>()
        for (c in cands) {
            val i = folded.indexOfFirst { apart(it.lab, c.lab) < 0.05 }
            if (i >= 0) folded[i] = folded[i].copy(share = folded[i].share + c.share) else folded += c
        }
        val pool = folded.filter { it.share >= 0.006 }.ifEmpty { folded }
        // How much a colour counts: colourful ones most, but light and pale colours (cream, sky,
        // paper white) are welcome too now, in proportion to how much of the cover they cover.
        // Only murky dark greys and browns are held back.
        fun vivid(c: Cand): Double {
            val chroma = (c.lab.chroma / 0.12).coerceAtMost(1.0)
            val murky = c.lab.l < 0.25 && chroma < 0.5
            return (0.5 + 0.5 * chroma) * (if (murky) 0.5 else 1.0)
        }
        val first = pool.maxBy { it.share * vivid(it) }
        val picked = arrayListOf(first)
        // Five colours, each as different as possible from the ones already chosen. Only colours that
        // cover at least about 1% of the cover compete, so a tiny speck can't take a slot.
        val real = pool.filter { it.share >= 0.01 }.ifEmpty { pool }
        while (picked.size < 5) {
            val next = real.filter { it !in picked && picked.minOf { p -> apart(p.lab, it.lab) } >= 0.05 }
                .maxByOrNull { c -> picked.minOf { apart(it.lab, c.lab) } * c.share.pow(0.35) * vivid(c) } ?: break
            picked += next
        }
        // How much of the cover each picked colour stands for: every colour on the cover joins the
        // picked colour it's closest to.
        val amount = DoubleArray(picked.size)
        for (c in folded) {
            val i = picked.indices.minBy { apart(picked[it].lab, c.lab) }
            amount[i] += c.share
        }
        val colors = picked.map { it.rgb }.toMutableList()
        val weights = amount.toMutableList()
        // A plain cover may have fewer than five colours: add lighter, darker and richer versions
        // of its most colourful ones, so there are always five.
        val byColour = picked.sortedByDescending { it.lab.chroma }
        var k = 0
        while (colors.size < 5) {
            val base = Color(byColour[k % byColour.size].rgb)
            val made = when (k % 3) { 0 -> lerp(base, Color.White, 0.45f); 1 -> lerp(base, Color.Black, 0.45f); else -> base.saturated(1.8f) }
            colors += (0xFF shl 24) or ((made.red * 255).toInt() shl 16) or ((made.green * 255).toInt() shl 8) or (made.blue * 255).toInt()
            weights += 0.1
            k++
        }
        // Every colour gets at least a little room so it shows; then scale to 1000.
        val sum = weights.sum().coerceAtLeast(1e-6)
        val w = weights.map { (it / sum).coerceAtLeast(0.07) }
        val sum2 = w.sum()
        // Stored as: how many colours, the colours, then their amounts out of 1000.
        return listOf(colors.size) + colors + w.map { (it / sum2 * 1000).toInt() }
    }
}

/* ------------------------------------------------------------------------------------------------
 * Drawing with the colours.
 * ---------------------------------------------------------------------------------------------- */

private fun lum(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

/** Darkens a colour until it's at most [maxLum] bright, so text on or around it stays readable. */
fun Color.atMost(maxLum: Float): Color {
    var c = this
    var i = 0
    while (lum(c) > maxLum && i < 24) { c = Color(c.red * 0.88f, c.green * 0.88f, c.blue * 0.88f); i++ }
    return c
}

fun Color.inverted() = Color(1f - red, 1f - green, 1f - blue, alpha)

/** More (s > 1) or less colourful, keeping brightness; a touch more contrast too. */
fun Color.saturated(s: Float): Color {
    val l = 0.2126f * red + 0.7152f * green + 0.0722f * blue
    fun ch(v: Float) = (0.5f + ((l + (v - l) * s) - 0.5f) * (1f + (s - 1f) * 0.25f)).coerceIn(0f, 1f)
    return Color(ch(red), ch(green), ch(blue), alpha)
}

/** How loud the music is right now (0 to 1), smoothed; set by the player. */
object Loudness {
    @Volatile var level = 0f
}

/**
 * How a colour shows at a given strength (1.0 = 100%):
 * - below 100%: mixed towards black;
 * - 100% to 200%: the cover's colour, darkened less and less until it's untouched at 200%;
 * - 200% to 500%: brighter and brighter, leaning towards white.
 */
fun shade(col: Color, k: Float, darkAt100: Float): Color = when {
    k <= 1f -> lerp(Pal.Ink, col.atMost(darkAt100), k.coerceAtLeast(0f))
    k <= 2f -> col.atMost(darkAt100 + (k - 1f) * (1f - darkAt100))
    else -> lerp(col, Color.White, ((k - 2f) / 3f * 0.75f).coerceAtMost(0.75f))
}

/** The current song's colours (blending when the song changes), how much of each, and a running clock. */
class SongTheme(
    val cols: List<State<Color>>,
    val count: Int,
    val weights: State<List<Float>>,
    /** Seconds of movement so far (stands still when movement is off). */
    val time: State<Float>,
    val loud: State<Float>,
) {
    /** On a beat (or a loud moment) the colours get richer, not lighter: saturation goes up. */
    private fun pulseSat() = 1f + (Hub.themeLoudBoost / 100f) * loud.value * 0.9f
    /** Strengths for each part (1.0 = 100%). */
    fun playK() = Hub.playStrength / 100f
    fun buttonK() = Hub.themeStrength / 100f
    fun seekK() = Hub.seekStrength / 100f
    @Deprecated("use buttonK") fun strength() = buttonK()

    private fun base(invert: Boolean): List<Color> {
        val s = pulseSat()
        return cols.take(count).map { it.value }.map { if (invert) it.inverted() else it }.map { if (s > 1.001f) it.saturated(s) else it }
    }

    /** The colours for the shared glass field: the cover's own colours (richer on beats). */
    fun glassField(): List<Color> = base(false)

    /** The Play button's colours (the shadow under its symbol keeps it readable). */
    fun fill(invert: Boolean = false): List<Color> = base(invert).map { shade(it, playK(), 0.45f) }

    /** Ordinary buttons' colours. */
    fun wash(invert: Boolean = false): List<Color> = base(invert).map { shade(it, buttonK().coerceAtLeast(1f), 0.72f) }

    /** The seek bar's played part. */
    fun seek(): List<Color> = base(false).map { shade(it, seekK(), 0.72f) }

    /** Lines on white (kept for outlines). */
    fun line(invert: Boolean = false): List<Color> = base(invert).map { it.atMost(0.72f) }

    /**
     * The colours laid out in proportion to how much of the cover they cover, wrapping round so the
     * pattern repeats without a seam.
     */
    private fun stops(colors: List<Color>): Array<Pair<Float, Color>> {
        val n = colors.size
        val w0 = weights.value.take(n).let { if (it.size == n) it else List(n) { 1f / n } }
        val total = w0.sum().coerceAtLeast(0.001f)
        val w = w0.map { it / total }
        val centers = FloatArray(n)
        var acc = 0f
        for (i in 0 until n) { centers[i] = acc + w[i] / 2f; acc += w[i] }
        val wrapGap = (1f - centers[n - 1]) + centers[0]
        val edge = lerp(colors[n - 1], colors[0], ((1f - centers[n - 1]) / wrapGap).coerceIn(0f, 1f))
        return (listOf(0f to edge) + (0 until n).map { centers[it] to colors[it] } + listOf(1f to edge)).toTypedArray()
    }

    /**
     * A slowly wandering pattern: the colour bands drift one way, never back and forth, while their
     * direction turns very slowly, so it never visibly loops. [origin] is where this element sits on
     * screen, so neighbouring buttons look like windows onto one shared surface.
     */
    fun brush(colors: List<Color>, origin: Offset): Brush {
        val t = time.value
        val span = 760f // narrower bands: more detail on each button
        val angle = t * 0.11f + 0.6f * kotlin.math.sin(t * 0.037f)
        val dx = cos(angle.toDouble()).toFloat(); val dy = sin(angle.toDouble()).toFloat()
        val along = (t * 55f) % span
        val cx = 540f + 420f * sin(t * 0.21f) - origin.x
        val cy = 900f + 520f * sin(t * 0.13f + 1.3f) - origin.y
        val start = Offset(cx + dx * along, cy + dy * along)
        val end = Offset(start.x + dx * span, start.y + dy * span)
        return Brush.linearGradient(colorStops = stops(colors), start = start, end = end, tileMode = TileMode.Repeated)
    }

    /** Soft glows drifting on their own paths over the bands, for the wavy, detailed look. */
    fun glow(colors: List<Color>, origin: Offset, alpha: Float, which: Int): Brush {
        val t = time.value + which * 17.3f
        val gx = 540f + 600f * sin(t * (0.17f + which * 0.05f) + 2.1f * which) - origin.x
        val gy = 900f + 700f * cos(t * (0.11f + which * 0.03f)) - origin.y
        val c = colors[(1 + which) % colors.size]
        return Brush.radialGradient(
            listOf(c.copy(alpha = alpha), c.copy(alpha = 0f)),
            center = Offset(gx, gy), radius = 520f - which * 120f,
        )
    }
}

val LocalSongTheme = compositionLocalOf<SongTheme?> { null }

/** Turns stored values (count, colours, amounts out of 1000) into a theme. */
@Composable
fun rememberSongTheme(stored: List<Int>?): SongTheme? {
    val n = stored?.firstOrNull()?.takeIf { it in 1..5 } ?: 0
    val base = if (n > 0) stored!!.subList(1, 1 + n).map { Color(it) } else null
    val w = if (n > 0) stored!!.drop(1 + n).take(n).map { it / 1000f } else emptyList()
    // Always five animated slots, so changing songs blends smoothly even if the count changes.
    val cols = (0 until 5).map { i ->
        animateColorAsState(base?.let { it[i % it.size] } ?: Pal.Ink, tween(900), label = "theme$i")
    }
    val weights = remember { androidx.compose.runtime.mutableStateOf(w) }
    weights.value = w
    val time = remember { mutableFloatStateOf(0f) }
    val speed = when (Hub.themeSpeed) { 0 -> 0f; 1 -> 0.45f; 3 -> 2.2f; else -> 1f }
    LaunchedEffect(speed, base != null) {
        if (speed == 0f || base == null) return@LaunchedEffect
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last != 0L) time.floatValue += (now - last) / 1e9f * speed
            last = now
        }
    }
    val loud = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Hub.themeLoudBoost, Hub.pulseMode, base != null) {
        if (Hub.themeLoudBoost == 0 || base == null) { loud.floatValue = 0f; return@LaunchedEffect }
        while (true) withFrameNanos {
            val now = Loudness.level
            if (Hub.pulseMode == 0) {
                // Beats: snap up on a hit, fade after it, and give the colour field a little shove.
                if (now > loud.floatValue + 0.25f) time.floatValue += 0.12f * now * (Hub.themeLoudBoost / 100f).coerceAtMost(2f)
                loud.floatValue = max(now, loud.floatValue * 0.86f)
            } else {
                loud.floatValue = loud.floatValue * 0.6f + now * 0.4f
            }
        }
    }
    return if (base == null) null else SongTheme(cols, n, weights, time, loud)
}

/* ------------------------------------------------------------------------------------------------
 * The colour field: an animated noise map drawn on the graphics chip (Android 13 and up).
 *
 * A smooth random "height map" (fractal noise) is bent by two more noise maps that slowly drift,
 * so the shapes keep swirling and never repeat. Each height range gets one cover colour, with the
 * ranges sized by how much of the cover each colour covers, and soft edges between them. The field
 * is placed by screen position, so every button and the seek bar are windows onto one surface.
 * ---------------------------------------------------------------------------------------------- */

private const val NOISE_SRC = """
uniform float2 size;
uniform float2 origin;
uniform float2 seed;
uniform float time;
uniform float detail;
uniform float warp;
uniform float fine;
uniform float count;
uniform float4 cuts;
uniform float soft;
uniform float alpha;
layout(color) uniform half4 c0;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
layout(color) uniform half4 c3;
layout(color) uniform half4 c4;

float3 mod289(float3 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float2 mod289(float2 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float3 permute(float3 x) { return mod289(((x * 34.0) + 1.0) * x); }

// Simplex noise (Gustavson / Ashima): smooth everywhere, no blocks or seams, values about -1..1.
float snoise(float2 v) {
    float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
    float2 i = floor(v + dot(v, C.yy));
    float2 x0 = v - i + dot(i, C.xx);
    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod289(i);
    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
    float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
    m = m * m;
    m = m * m;
    float3 x = 2.0 * fract(p * C.www) - 1.0;
    float3 h = abs(x) - 0.5;
    float3 ox = floor(x + 0.5);
    float3 a0 = x - ox;
    m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
    float3 g = float3(a0.x * x0.x + h.x * x0.y, a0.y * x12.x + h.y * x12.y, a0.z * x12.z + h.z * x12.w);
    return 130.0 * dot(m, g);
}

half4 main(float2 xy) {
    // Coordinates follow the element itself: one unit = its height, so the pattern fits each
    // button (and runs along the seek bar), and [seed] gives each element its own patch.
    float2 p = (xy + origin) / size.y * detail + seed;
    // A slow drift along the element plus a gentle sway: no looping, no sliding back and forth.
    float2 drift = float2(time * 0.06, 0.35 * sin(time * 0.045));
    float2 q = float2(snoise(p * 0.6 + drift), snoise(p * 0.6 + float2(4.1, 2.7) - drift));
    float v = snoise(p + warp * q + float2(-time * 0.035, time * 0.02));
    v += fine * snoise(p * 2.3 + q + float2(time * 0.05, 0.0));
    v = clamp(0.5 + 0.5 * v / (1.0 + fine), 0.0, 1.0);
    float3 col = float3(c0.rgb);
    col = mix(col, float3(c1.rgb), smoothstep(cuts.x - soft, cuts.x + soft, v) * step(1.5, count));
    col = mix(col, float3(c2.rgb), smoothstep(cuts.y - soft, cuts.y + soft, v) * step(2.5, count));
    col = mix(col, float3(c3.rgb), smoothstep(cuts.z - soft, cuts.z + soft, v) * step(3.5, count));
    col = mix(col, float3(c4.rgb), smoothstep(cuts.w - soft, cuts.w + soft, v) * step(4.5, count));
    return half4(half3(col * alpha), half(alpha));
}
"""

private var loggedFailure = false

/** One element's window onto the colour field. Null brush on phones older than Android 13. */
class NoiseBrush {
    private val shader: android.graphics.Shader? =
        if (android.os.Build.VERSION.SDK_INT >= 33) runCatching { android.graphics.RuntimeShader(NOISE_SRC) }
            .onFailure { if (!loggedFailure) { loggedFailure = true; DebugLog.log("ui", "colour field shader failed, using bands: $it") } }
            .getOrNull() else null
    val brush: Brush? = shader?.let { androidx.compose.ui.graphics.ShaderBrush(it) }

    /**
     * Sets this frame's colours and opacity for an element of [w]×[h] pixels. [seed] picks this
     * element's own patch of pattern. Returns false if the field isn't available.
     */
    fun update(theme: SongTheme, colors: List<Color>, w: Float, h: Float, seed: Offset, alpha: Float, origin: Offset = Offset.Zero): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33) return false
        val sh = shader as? android.graphics.RuntimeShader ?: return false
        val n = colors.size.coerceIn(1, 5)
        // Colour balance: 100 = exactly in proportion to the cover, 0 = every colour gets the same room.
        val bal = GlassSettings["fieldBalance"] / 100f
        val w0 = theme.weights.value.take(n).let { if (it.size == n) it else List(n) { 1f / n } }.map { it.toDouble().pow(bal.toDouble()).toFloat() }
        val total = w0.sum().coerceAtLeast(0.001f)
        val cuts = FloatArray(4) { 2f }
        var acc = 0f
        for (i in 0 until n - 1) { acc += w0[i] / total; cuts[i] = acc }
        // Calm, Medium or Busy (Settings): how big the shapes are, how much they bend, and fine detail.
        val (detail, warp, fine) = when (Hub.themeDetail) { 2 -> Triple(1.35f, 1.5f, 0.35f); 1 -> Triple(0.9f, 1.0f, 0.18f); else -> Triple(0.6f, 0.6f, 0f) }
        val hh = if (h == SHARED_FIELD_PX) h * GlassSettings["fieldScale"] / 100f else h
        sh.setFloatUniform("size", w.coerceAtLeast(1f), hh.coerceAtLeast(1f))
        sh.setFloatUniform("seed", seed.x, seed.y)
        sh.setFloatUniform("origin", origin.x, origin.y)
        sh.setFloatUniform("time", theme.time.value)
        sh.setFloatUniform("detail", detail)
        sh.setFloatUniform("warp", warp)
        sh.setFloatUniform("fine", fine)
        sh.setFloatUniform("count", n.toFloat())
        sh.setFloatUniform("cuts", cuts[0], cuts[1], cuts[2], cuts[3])
        sh.setFloatUniform("soft", if (Hub.themeDetail == 2) 0.06f else 0.12f)
        sh.setFloatUniform("alpha", alpha.coerceIn(0f, 1f))
        for (i in 0 until 5) {
            val c = colors[minOf(i, n - 1)]
            sh.setColorUniform("c$i", android.graphics.Color.argb(1f, c.red, c.green, c.blue))
        }
        return true
    }
}

/** The shared glass field's scale and starting point (the backdrop, Play button and seek bar all use these). */
const val SHARED_FIELD_PX = 620f
val SHARED_SEED = Offset(2.3f, 5.9f)

/** Remembers where an element is on screen, for the shared pattern. */
private fun Modifier.trackOrigin(holder: FloatArray): Modifier = this.onGloballyPositioned {
    val p = it.positionInRoot(); holder[0] = p.x; holder[1] = p.y
}

/** A moving gradient outline (no longer used on buttons, kept for other uses). */
fun Modifier.themeOutline(theme: SongTheme, pressed: State<Boolean>, width: Dp = 2.dp, radius: Dp = 12.dp): Modifier = composed {
    val o = remember { FloatArray(2) }
    trackOrigin(o).drawWithCache {
        val r = radius.toPx()
        onDrawWithContent {
            drawContent()
            val w = width.toPx()
            val inv = pressed.value && Hub.themeInvertPress
            drawRoundRect(
                theme.brush(theme.line(inv), Offset(o[0], o[1])), topLeft = Offset(w / 2, w / 2),
                size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r), style = Stroke(w),
            )
        }
    }
}

/** The Play button: the colour field (or, on older phones, the moving bands with glows). */
fun Modifier.themeFill(theme: SongTheme, pressed: State<Boolean>, radius: Dp = 12.dp, shared: Boolean = false): Modifier = composed {
    val o = remember { FloatArray(2) }
    val field = remember { NoiseBrush() }
    trackOrigin(o).drawWithCache {
        val r = radius.toPx()
        onDrawBehind {
            val inv = pressed.value && Hub.themeInvertPress
            val cols = if (shared) theme.glassField().map { shade(it, theme.playK(), 0.45f) } else theme.fill(inv)
            val origin = Offset(o[0], o[1])
            val b = field.brush
            val ok = b != null && (if (shared) field.update(theme, cols, size.width, SHARED_FIELD_PX, SHARED_SEED, 1f, origin)
                else field.update(theme, cols, size.width, size.height, Offset(o[0] / 97f, o[1] / 113f), 1f))
            if (ok && b != null) {
                drawRoundRect(b, cornerRadius = CornerRadius(r))
            } else {
                drawRoundRect(theme.brush(cols, origin), cornerRadius = CornerRadius(r))
                drawRoundRect(theme.glow(cols, origin, 0.55f, 0), cornerRadius = CornerRadius(r))
                drawRoundRect(theme.glow(cols, origin, 0.4f, 1), cornerRadius = CornerRadius(r))
            }
        }
    }
}

/**
 * Ordinary buttons: the colour field laid over light grey. Its opacity rises with strength:
 * about 10% at 100%, half at 300%, nearly solid at 500% (where the colours are also light).
 */
fun Modifier.themeWash(theme: SongTheme, pressed: State<Boolean>, radius: Dp = 12.dp): Modifier = composed {
    val o = remember { FloatArray(2) }
    val field = remember { NoiseBrush() }
    trackOrigin(o).drawWithCache {
        val r = radius.toPx()
        onDrawBehind {
            val inv = pressed.value && Hub.themeInvertPress
            val k = theme.buttonK()
            val alpha = if (inv) 0.45f else (0.1f * k.toDouble().pow(1.45).toFloat()).coerceIn(0.03f, 0.92f)
            val cols = theme.wash(inv)
            val origin = Offset(o[0], o[1])
            val b = field.brush
            if (b != null && field.update(theme, cols, size.width, size.height, Offset(o[0] / 97f, o[1] / 113f), alpha)) {
                drawRoundRect(b, cornerRadius = CornerRadius(r))
            } else {
                drawRoundRect(theme.brush(cols.map { it.copy(alpha = alpha) }, origin), cornerRadius = CornerRadius(r))
                drawRoundRect(theme.glow(cols, origin, alpha * 0.8f, 0), cornerRadius = CornerRadius(r))
            }
        }
    }
}

/**
 * Listens to the audio the player is sending to the speaker (no microphone, no permission) and keeps
 * [Loudness.level] up to date. Only does any work while "Pulse with the music" is on.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object LoudnessSink : androidx.media3.exoplayer.audio.TeeAudioProcessor.AudioBufferSink {
    private var encoding = androidx.media3.common.C.ENCODING_PCM_16BIT

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.encoding = encoding
        Rhythm.configure(sampleRateHz, channelCount, encoding)
    }

    override fun handleBuffer(buffer: java.nio.ByteBuffer) {
        if (Hub.themeLoudBoost == 0) return
        // Beat mode: the rhythm tracker decides how strong each moment is.
        if (Hub.pulseMode == 0) {
            Rhythm.feed(buffer)
            Loudness.level = Rhythm.pulse
            return
        }
        val b = buffer.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var sum = 0.0
        var n = 0
        when (encoding) {
            androidx.media3.common.C.ENCODING_PCM_16BIT -> {
                var i = b.position()
                while (i + 1 < b.limit()) { val v = b.getShort(i) / 32768.0; sum += v * v; n++; i += 16 }
            }
            androidx.media3.common.C.ENCODING_PCM_FLOAT -> {
                var i = b.position()
                while (i + 3 < b.limit()) { val v = b.getFloat(i).toDouble(); sum += v * v; n++; i += 32 }
            }
            else -> return
        }
        if (n == 0) return
        val rms = sqrt(sum / n).toFloat()
        // Typical music sits around 0.1 to 0.3 RMS; map that onto 0..1 and let it fall back gently.
        val now = ((rms - 0.05f) / 0.3f).coerceIn(0f, 1f)
        Loudness.level = if (now > Loudness.level) now else Loudness.level * 0.9f + now * 0.1f
    }
}
