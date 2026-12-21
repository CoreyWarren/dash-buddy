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
        val f = File(ctx.filesDir, "themes4.json")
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
        val pool = folded.filter { it.share >= 0.008 }.ifEmpty { folded }
        // How much a colour counts as a colour: greys, near-black and near-white count less, so dark
        // shadows and warm greys (which read as brown) don't push out the cover's real reds and blues.
        fun vivid(c: Cand): Double {
            val chroma = (c.lab.chroma / 0.12).coerceAtMost(1.0)
            val extreme = if (c.lab.l < 0.18 || c.lab.l > 0.94) 0.45 else 1.0
            return (0.25 + 0.75 * chroma) * extreme
        }
        val first = pool.maxBy { it.share * vivid(it) }
        val picked = arrayListOf(first)
        while (picked.size < 3 && picked.size < pool.size) {
            val next = pool.filter { it !in picked }.maxByOrNull { c ->
                val gap = picked.minOf { apart(it.lab, c.lab) }
                gap * c.share.pow(0.3) * vivid(c)
            } ?: break
            // Too similar to what we have: stop rather than add a near-duplicate.
            if (picked.minOf { apart(it.lab, next.lab) } < 0.06) break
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
        // A plain cover may have fewer than three colours: add lighter and darker versions of the main one.
        while (colors.size < 3) {
            val base = Color(colors.first())
            val made = if (colors.size == 1) lerp(base, Color.White, 0.4f) else lerp(base, Color.Black, 0.4f)
            colors += (0xFF shl 24) or ((made.red * 255).toInt() shl 16) or ((made.green * 255).toInt() shl 8) or (made.blue * 255).toInt()
            weights += 0.15
        }
        // Every colour gets at least a little room so it's visible; then scale to 1000.
        val sum = weights.sum().coerceAtLeast(1e-6)
        val w = weights.map { (it / sum).coerceAtLeast(0.12) }
        val sum2 = w.sum()
        return colors + w.map { (it / sum2 * 1000).toInt() }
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

/** How loud the music is right now (0 to 1), smoothed; set by the player. */
object Loudness {
    @Volatile var level = 0f
}

/** The current song's colours (blending when the song changes), how much of each, and a running clock. */
class SongTheme(
    val a: State<Color>, val b: State<Color>, val c: State<Color>,
    val weights: State<List<Float>>,
    /** Seconds of movement so far (stands still when movement is off). */
    val time: State<Float>,
    val loud: State<Float>,
) {
    /** How strong the colours are now: the Settings strength, raised by the music's loudness if that's on. */
    fun strength(): Float = (Hub.themeStrength / 100f) * (1f + (Hub.themeLoudBoost / 100f) * loud.value)

    private fun base(invert: Boolean) = listOf(a.value, b.value, c.value).map { if (invert) it.inverted() else it }

    /**
     * The Play button's colours, by its own strength setting (the shadow under the symbol keeps it readable):
     * - up to 100%: from black towards the cover colours, darkened a little;
     * - 100% to 200%: less and less darkening, until the cover's own colours show untouched;
     * - 200% to 300%: brighter still, leaning towards white.
     */
    fun fill(invert: Boolean = false): List<Color> {
        val k = (Hub.playStrength / 100f) * (1f + (Hub.themeLoudBoost / 100f) * loud.value)
        return base(invert).map { col ->
            when {
                k <= 1f -> lerp(Pal.Ink, col.atMost(0.45f), k.coerceAtLeast(0f))
                k <= 2f -> col.atMost(0.45f + (k - 1f) * 0.55f)
                else -> lerp(col, Color.White, ((k - 2f) * 0.45f).coerceAtMost(0.6f))
            }
        }
    }

    /** Outlines and lines on white: only very light colours are darkened, so they stay visible. */
    fun line(invert: Boolean = false): List<Color> = base(invert).map { it.atMost(0.72f) }

    /**
     * The colours laid out in proportion to how much of the cover they cover, wrapping round so the
     * pattern repeats without a seam.
     */
    private fun stops(colors: List<Color>): Array<Pair<Float, Color>> {
        val w = weights.value.let { if (it.size == 3) it else listOf(1f / 3, 1f / 3, 1f / 3) }
        val total = w.sum().coerceAtLeast(0.001f)
        val n = w.map { it / total }
        val centers = FloatArray(3)
        var acc = 0f
        for (i in 0 until 3) { centers[i] = acc + n[i] / 2f; acc += n[i] }
        val wrapGap = (1f - centers[2]) + centers[0]
        val edge = lerp(colors[2], colors[0], ((1f - centers[2]) / wrapGap).coerceIn(0f, 1f))
        return arrayOf(0f to edge, centers[0] to colors[0], centers[1] to colors[1], centers[2] to colors[2], 1f to edge)
    }

    /**
     * A slowly wandering pattern: the colour bands drift one way, never back and forth, while their
     * direction turns very slowly, so it never visibly loops. [origin] is where this element sits on
     * screen, so neighbouring buttons look like windows onto one shared surface.
     */
    fun brush(colors: List<Color>, origin: Offset): Brush {
        val t = time.value
        val span = 1100f
        val angle = t * 0.11f + 0.6f * kotlin.math.sin(t * 0.037f)
        val dx = cos(angle.toDouble()).toFloat(); val dy = sin(angle.toDouble()).toFloat()
        val along = (t * 55f) % span
        // A point that wanders on a slow figure-eight, so the bands bend and breathe a little.
        val cx = 540f + 420f * sin(t * 0.21f) - origin.x
        val cy = 900f + 520f * sin(t * 0.13f + 1.3f) - origin.y
        val start = Offset(cx + dx * along, cy + dy * along)
        val end = Offset(start.x + dx * span, start.y + dy * span)
        return Brush.linearGradient(colorStops = stops(colors), start = start, end = end, tileMode = TileMode.Repeated)
    }

    /** A soft second layer that drifts on its own path, giving the wavy look. */
    fun glow(colors: List<Color>, origin: Offset, alpha: Float): Brush {
        val t = time.value
        val gx = 540f + 600f * sin(t * 0.17f + 2.1f) - origin.x
        val gy = 900f + 700f * cos(t * 0.11f) - origin.y
        return Brush.radialGradient(
            listOf(colors[1].copy(alpha = alpha), colors[1].copy(alpha = 0f)),
            center = Offset(gx, gy), radius = 650f,
        )
    }
}

val LocalSongTheme = compositionLocalOf<SongTheme?> { null }

/** Turns stored values (three colours, then three amounts out of 1000) into a theme. */
@Composable
fun rememberSongTheme(stored: List<Int>?): SongTheme? {
    val base = stored?.take(3)?.map { Color(it) }
    val w = stored?.drop(3)?.take(3)?.map { it / 1000f }?.takeIf { it.size == 3 } ?: listOf(1f / 3, 1f / 3, 1f / 3)
    val a = animateColorAsState(base?.getOrNull(0) ?: Pal.Ink, tween(900), label = "themeA")
    val b = animateColorAsState(base?.getOrNull(1) ?: Pal.Ink, tween(900), label = "themeB")
    val c = animateColorAsState(base?.getOrNull(2) ?: Pal.Ink, tween(900), label = "themeC")
    val weights = remember { androidx.compose.runtime.mutableStateOf(w) }
    weights.value = w
    // The clock: runs every frame at the chosen speed, and simply stops when movement is off.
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
    // Follow the music's loudness every frame, but only while that option is on.
    val loud = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Hub.themeLoudBoost, base != null) {
        if (Hub.themeLoudBoost == 0 || base == null) { loud.floatValue = 0f; return@LaunchedEffect }
        while (true) withFrameNanos { loud.floatValue = loud.floatValue * 0.6f + Loudness.level * 0.4f }
    }
    return if (base == null) null else SongTheme(a, b, c, weights, time, loud)
}

/** Remembers where an element is on screen, for the shared pattern. */
private fun Modifier.trackOrigin(holder: FloatArray): Modifier = this.onGloballyPositioned {
    val p = it.positionInRoot(); holder[0] = p.x; holder[1] = p.y
}

/** A moving gradient outline (inverted while [pressed], if that option is on). */
fun Modifier.themeOutline(theme: SongTheme, pressed: State<Boolean>, width: Dp = 2.dp, radius: Dp = 12.dp): Modifier = composed {
    val o = remember { FloatArray(2) }
    trackOrigin(o).drawWithCache {
        val r = radius.toPx()
        onDrawWithContent {
            drawContent()
            val w = width.toPx() * (0.75f + 0.5f * theme.strength().coerceIn(0f, 2f))
            val inv = pressed.value && Hub.themeInvertPress
            drawRoundRect(
                theme.brush(theme.line(inv), Offset(o[0], o[1])), topLeft = Offset(w / 2, w / 2),
                size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r), style = Stroke(w),
            )
        }
    }
}

/** A moving gradient fill with a soft wandering glow (for the Play button). */
fun Modifier.themeFill(theme: SongTheme, pressed: State<Boolean>, radius: Dp = 12.dp): Modifier = composed {
    val o = remember { FloatArray(2) }
    trackOrigin(o).drawWithCache {
        val r = radius.toPx()
        onDrawBehind {
            val inv = pressed.value && Hub.themeInvertPress
            val cols = theme.fill(inv)
            val origin = Offset(o[0], o[1])
            drawRoundRect(theme.brush(cols, origin), cornerRadius = CornerRadius(r))
            drawRoundRect(theme.glow(cols, origin, 0.55f), cornerRadius = CornerRadius(r))
        }
    }
}

/** A light wash of the colours (for ordinary buttons). */
fun Modifier.themeWash(theme: SongTheme, pressed: State<Boolean>, radius: Dp = 12.dp): Modifier = composed {
    val o = remember { FloatArray(2) }
    trackOrigin(o).drawWithCache {
        val r = radius.toPx()
        onDrawBehind {
            val inv = pressed.value && Hub.themeInvertPress
            val alpha = if (inv) 0.35f else (0.10f * theme.strength()).coerceIn(0f, 0.45f)
            val cols = theme.line(inv)
            val origin = Offset(o[0], o[1])
            drawRoundRect(theme.brush(cols.map { it.copy(alpha = alpha) }, origin), cornerRadius = CornerRadius(r))
            drawRoundRect(theme.glow(cols, origin, alpha), cornerRadius = CornerRadius(r))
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

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) { this.encoding = encoding }

    override fun handleBuffer(buffer: java.nio.ByteBuffer) {
        if (Hub.themeLoudBoost == 0) return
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
