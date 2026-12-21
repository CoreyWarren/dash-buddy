package com.coreywarren.dashbuddy

import androidx.compose.foundation.layout.padding

import androidx.compose.ui.zIndex

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File

/** Small cover pictures for lists, cached in memory and on the phone so scrolling stays smooth. */
object Thumbs {
    private const val PX = 192
    private val mem = LruCache<String, ImageBitmap>(300)
    private val none = HashSet<String>()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(3)

    private fun memKey(t: Track) = t.uri + "#" + ArtStore.version

    fun peek(t: Track): ImageBitmap? = mem.get(memKey(t))

    suspend fun load(ctx: Context, t: Track): ImageBitmap? {
        val key = memKey(t)
        mem.get(key)?.let { return it }
        if (key in none) return null
        val bmp = withContext(io) { runCatching { read(ctx, t) }.getOrNull() }
        if (bmp == null) none.add(key) else mem.put(key, bmp)
        return bmp
    }

    private fun read(ctx: Context, t: Track): ImageBitmap? {
        // 1. Artwork you added for this album or song.
        val custom = ArtStore.file(ctx, t.artKey)
        if (custom.exists()) {
            return ArtStore.decode(PX) { o -> BitmapFactory.decodeFile(custom.path, o) }?.let { scale(it).asImageBitmap() }
        }
        // 2. Picture built into the file, cached as a small JPEG.
        val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
        val name = t.uri.hashCode().toUInt().toString(16) + "_" + t.size + "_" + t.modified
        val jpg = File(dir, "$name.jpg")
        val miss = File(dir, "$name.none")
        if (jpg.exists()) return BitmapFactory.decodeFile(jpg.path)?.asImageBitmap()
        if (miss.exists()) return null
        val bytes = runCatching {
            val m = MediaMetadataRetriever()
            try { m.setDataSource(ctx, Uri.parse(t.uri)); m.embeddedPicture } finally { runCatching { m.release() } }
        }.getOrNull()
        if (bytes == null) { runCatching { miss.createNewFile() }; return null }
        val b = ArtStore.decode(PX) { o -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) } ?: return null
        val small = scale(b)
        runCatching { jpg.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        return small.asImageBitmap()
    }

    private fun scale(b: Bitmap): Bitmap {
        val longest = maxOf(b.width, b.height)
        if (longest <= PX) return b
        val f = PX.toFloat() / longest
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }
}

/** Cover thumbnail. Grey box when there's no picture. Corner rounding follows the setting. */
@Composable
fun Thumb(t: Track, size: Dp = 56.dp) {
    val ctx = LocalContext.current
    val bmp by produceState(Thumbs.peek(t), t.uri, t.artKey, ArtStore.version) { value = Thumbs.load(ctx, t) }
    val shape = RoundedCornerShape(Hub.thumbRadius().dp)
    Box(Modifier.size(size).clip(shape).background(Pal.Line)) {
        bmp?.let { Image(it, null, Modifier.size(size), contentScale = ContentScale.Crop) }
    }
}


/**
 * Up to three different covers from an artist's songs, overlapping like a small fan, so artists are
 * easy to recognise at a glance. Each cover loads on its own in the background.
 */
@Composable
fun ArtistCovers(tracks: List<Track>, size: Dp = 48.dp) {
    val covers = androidx.compose.runtime.remember(tracks) {
        tracks.distinctBy { it.artKey }
            .sortedWith(compareByDescending<Track> { it.album.isNotBlank() }.thenByDescending { t -> tracks.count { it.artKey == t.artKey } })
            .take(3)
    }
    val step = size * 0.42f
    Box(Modifier.size(width = size + step * (covers.size - 1).coerceAtLeast(0), height = size)) {
        covers.forEachIndexed { i, t ->
            Box(
                Modifier
                    .padding(start = step * i)
                    .zIndex((covers.size - i).toFloat())
                    .clip(RoundedCornerShape(Hub.thumbRadius().dp))
                    .background(Pal.White)
                    .padding(1.5.dp)
            ) { Thumb(t, size - 3.dp) }
        }
    }
}
