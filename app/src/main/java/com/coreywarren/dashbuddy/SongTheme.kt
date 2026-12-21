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
        // themes2.json: colours from the newer picker (the old file is ignored, so every song is re-picked).
        val f = File(ctx.filesDir, "themes2.json")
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
        val first = pool.maxBy { it.share * (1.0 + 2.0 * it.lab.chroma) }
        val picked = arrayListOf(first)
        while (picked.size < 3 && picked.size < pool.size) {
            val next = pool.filter { it !in picked }.maxByOrNull { c ->
                val gap = picked.minOf { apart(it.lab, c.lab) }
                gap * c.share.pow(0.25)
            } ?: break
            picked += next
        }
        // A plain cover may have fewer than three colours: make lighter and darker versions of what's there.
        val out = picked.map { it.rgb }.toMutableList()
        while (out.size < 3) {
            val base = Color(out.first())
            out += (if (out.size == 1) lerp(base, Color.White, 0.45f) else lerp(base, Color.Black, 0.45f)).let {
                (0xFF shl 24) or ((it.red * 255).toInt() shl 16) or ((it.green * 255).toInt() shl 8) or (it.blue * 255).toInt()
            }
        }
        return out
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

/** The current song's colours, blending when the song changes, with a slow drift and loudness pulse. */
class SongTheme(
    val a: State<Color>, val b: State<Color>, val c: State<Color>,
    val phase: State<Float>, val loud: State<Float>,
) {
    /** How strong the colours are now: the Settings strength, raised by the music's loudness if that's on. */
    fun strength(): Float = (Hub.themeStrength / 100f) * (1f + (Hub.themeLoudBoost / 100f) * loud.value)

    private fun base(invert: Boolean) = listOf(a.value, b.value, c.value).map { if (invert) it.inverted() else it }

    /** Filled buttons (white icon on top): dark enough to read, blended from black by strength. */
    fun fill(invert: Boolean = false): List<Color> {
        val k = strength()
        return base(invert).map { lerp(Pal.Ink, it.atMost(0.26f + 0.08f * (k - 1f).coerceIn(0f, 1.5f)), k.coerceIn(0f, 1f)) }
    }

    /** Outlines and lines on white: dark enough to see. */
    fun line(invert: Boolean = false): List<Color> = base(invert).map { it.atMost(0.55f) }

    fun brush(colors: List<Color>, width: Float): Brush {
        val span = 900f
        val shift = phase.value * span * 2f
        return Brush.linearGradient(
            colors + colors.first(),
            start = Offset(-shift, 0f),
            end = Offset(-shift + span, width * 0.15f),
            tileMode = TileMode.Mirror,
        )
    }
}

val LocalSongTheme = compositionLocalOf<SongTheme?> { null }

@Composable
fun rememberSongTheme(colors: List<Int>?): SongTheme? {
    val base = colors?.map { Color(it) }
    val a = animateColorAsState(base?.getOrNull(0) ?: Pal.Ink, tween(900), label = "themeA")
    val b = animateColorAsState(base?.getOrNull(1) ?: Pal.Ink, tween(900), label = "themeB")
    val c = animateColorAsState(base?.getOrNull(2) ?: Pal.Ink, tween(900), label = "themeC")
    // Drift speed from Settings: off, slow, normal or fast.
    val ms = when (Hub.themeSpeed) { 1 -> 16000; 3 -> 4500; else -> 9000 }
    val phase = key(Hub.themeSpeed) {
        val drift = rememberInfiniteTransition(label = "themeDrift")
        drift.animateFloat(0f, 1f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Reverse), label = "phase")
    }
    val still = remember { mutableFloatStateOf(0f) }
    // Follow the music's loudness every frame, but only while that option is on.
    val loud = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Hub.themeLoudBoost, base != null) {
        if (Hub.themeLoudBoost == 0 || base == null) { loud.floatValue = 0f; return@LaunchedEffect }
        while (true) withFrameNanos { loud.floatValue = loud.floatValue * 0.6f + Loudness.level * 0.4f }
    }
    return if (base == null) null else SongTheme(a, b, c, if (Hub.themeSpeed == 0) still else phase, loud)
}

/** A moving gradient outline (inverted while [pressed], if that option is on). */
fun Modifier.themeOutline(theme: SongTheme, pressed: State<Boolean>, width: Dp = 2.dp, radius: Dp = 12.dp): Modifier = drawWithCache {
    val r = radius.toPx()
    onDrawWithContent {
        drawContent()
        val w = width.toPx() * (0.75f + 0.5f * theme.strength().coerceIn(0f, 2f))
        val inv = pressed.value && Hub.themeInvertPress
        drawRoundRect(
            theme.brush(theme.line(inv), size.width), topLeft = Offset(w / 2, w / 2),
            size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r), style = Stroke(w),
        )
    }
}

/** A moving gradient fill (for the Play button). */
fun Modifier.themeFill(theme: SongTheme, pressed: State<Boolean>, radius: Dp = 12.dp): Modifier = drawWithCache {
    val r = radius.toPx()
    onDrawBehind {
        val inv = pressed.value && Hub.themeInvertPress
        drawRoundRect(theme.brush(theme.fill(inv), size.width), cornerRadius = CornerRadius(r))
    }
}

/** A light wash of the colours (for ordinary buttons). */
fun Modifier.themeWash(theme: SongTheme, pressed: State<Boolean>, radius: Dp = 12.dp): Modifier = drawWithCache {
    val r = radius.toPx()
    onDrawBehind {
        val inv = pressed.value && Hub.themeInvertPress
        val alpha = if (inv) 0.35f else (0.09f * theme.strength()).coerceIn(0f, 0.45f)
        drawRoundRect(theme.brush(theme.line(inv).map { it.copy(alpha = alpha) }, size.width), cornerRadius = CornerRadius(r))
    }
}

@Suppress("unused") private fun unused() = cos(0.0) + sin(0.0)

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
