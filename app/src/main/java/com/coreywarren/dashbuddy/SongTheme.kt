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
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

/**
 * Colours taken from a song's cover: the three most common distinct shades. Worked out once per song,
 * the first time it's on Now Playing, then kept in themes.json so it's never redone.
 */
object ThemeStore {
    private var file: File? = null
    private val data = mutableStateMapOf<String, List<Int>>()

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "themes.json")
        file = f
        if (f.exists()) runCatching {
            val o = JSONObject(f.readText())
            o.keys().forEach { k -> val a = o.getJSONArray(k); data[k] = (0 until a.length()).map { a.getInt(it) } }
        }
    }

    fun get(key: String): List<Int>? = data[key]

    fun put(key: String, colors: List<Int>) {
        data[key] = colors
        val o = JSONObject()
        data.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        runCatching { file?.writeText(o.toString()) }
    }

    /** Forget one song's colours so they're worked out again (after its cover changes). */
    fun clear(key: String) {
        if (data.remove(key) != null) {
            val o = JSONObject(); data.forEach { (k, v) -> o.put(k, JSONArray(v)) }
            runCatching { file?.writeText(o.toString()) }
        }
    }

    /**
     * The three most common distinct colours in a picture. The cover is shrunk to 48×48, colours are
     * grouped into buckets, and the biggest buckets win, skipping any that look too much like one already picked.
     */
    fun extract(src: Bitmap): List<Int> {
        val b = Bitmap.createScaledBitmap(src, 48, 48, true)
        val px = IntArray(48 * 48)
        b.getPixels(px, 0, 48, 0, 0, 48, 48)
        class Bucket { var n = 0; var r = 0L; var g = 0L; var bl = 0L }
        val buckets = HashMap<Int, Bucket>()
        for (c in px) {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val bl = c and 255
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (bl shr 4)
            val k = buckets.getOrPut(key) { Bucket() }
            k.n++; k.r += r; k.g += g; k.bl += bl
        }
        val ranked = buckets.values.sortedByDescending { it.n }.map {
            Triple((it.r / it.n).toInt(), (it.g / it.n).toInt(), (it.bl / it.n).toInt())
        }
        fun dist(a: Triple<Int, Int, Int>, c: Triple<Int, Int, Int>): Double {
            val dr = (a.first - c.first).toDouble(); val dg = (a.second - c.second).toDouble(); val db = (a.third - c.third).toDouble()
            return sqrt(dr * dr * 0.3 + dg * dg * 0.59 + db * db * 0.11) // weighted like the eye sees it
        }
        val picked = ArrayList<Triple<Int, Int, Int>>()
        for (minGap in listOf(60.0, 35.0, 18.0)) {
            for (c in ranked) {
                if (picked.size == 3) break
                if (picked.none { dist(it, c) < minGap }) picked += c
            }
            if (picked.size == 3) break
        }
        while (picked.size < 3) picked += picked.lastOrNull() ?: Triple(21, 23, 26)
        if (b !== src) b.recycle()
        return picked.map { (r, g, bl) -> (0xFF shl 24) or (r shl 16) or (g shl 8) or bl }
    }
}

private fun lum(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

/** Darkens a colour until it's at most [maxLum] bright, so white or black text stays readable. */
fun Color.atMost(maxLum: Float): Color {
    var c = this
    var i = 0
    while (lum(c) > maxLum && i < 20) { c = Color(c.red * 0.88f, c.green * 0.88f, c.blue * 0.88f); i++ }
    return c
}

/** The current song's colours, gently blending when the song changes, and a slow drift for the gradient. */
class SongTheme(val a: State<Color>, val b: State<Color>, val c: State<Color>, val phase: State<Float>) {
    /** Colours for filled buttons (white icons on top): kept dark enough to read. */
    fun fill() = listOf(a.value.atMost(0.30f), b.value.atMost(0.30f), c.value.atMost(0.30f))
    /** Colours for outlines and lines on white: kept dark enough to see. */
    fun line() = listOf(a.value.atMost(0.55f), b.value.atMost(0.55f), c.value.atMost(0.55f))

    /** A gradient that slides along slowly. The same spread is used everywhere, so the buttons look like one surface. */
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
    val drift = rememberInfiniteTransition(label = "themeDrift")
    val phase = drift.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "phase")
    return if (base == null) null else SongTheme(a, b, c, phase)
}

/** A thin moving gradient outline, drawn without redoing the layout every frame. */
fun Modifier.themeOutline(theme: SongTheme, width: Dp = 2.dp, radius: Dp = 12.dp): Modifier = drawWithCache {
    val w = width.toPx(); val r = radius.toPx()
    onDrawWithContent {
        drawContent()
        drawRoundRect(
            theme.brush(theme.line(), size.width), topLeft = Offset(w / 2, w / 2),
            size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r), style = Stroke(w),
        )
    }
}

/** A moving gradient fill behind the content (for the Play button). */
fun Modifier.themeFill(theme: SongTheme, radius: Dp = 12.dp): Modifier = drawWithCache {
    val r = radius.toPx()
    onDrawBehind { drawRoundRect(theme.brush(theme.fill(), size.width), cornerRadius = CornerRadius(r)) }
}

/** A very light wash of the colours behind the content (for ordinary buttons). */
fun Modifier.themeWash(theme: SongTheme, radius: Dp = 12.dp): Modifier = drawWithCache {
    val r = radius.toPx()
    onDrawBehind {
        drawRoundRect(theme.brush(theme.line().map { it.copy(alpha = 0.09f) }, size.width), cornerRadius = CornerRadius(r))
    }
}

@Suppress("unused") private fun Color.hex() = Integer.toHexString(toArgb())
