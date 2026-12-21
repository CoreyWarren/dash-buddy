package com.coreywarren.dashbuddy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class SavedLoop(val id: Int, val a: Long, val b: Long, val made: Long) {
    val name: String get() = String.format(Locale.US, "Loop %04d", id)
    val madeText: String get() = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(made))
}

/** Saved A–B loops, kept on the phone only, per track. Numbers are never reused. */
object LoopStore {
    private var file: File? = null
    private val data = mutableStateMapOf<String, List<SavedLoop>>()
    private var next = 1

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "loops.json")
        file = f
        if (!f.exists()) return
        runCatching {
            val o = JSONObject(f.readText())
            next = o.optInt("next", 1)
            val tracks = o.getJSONObject("tracks")
            tracks.keys().forEach { k ->
                val arr = tracks.getJSONArray(k)
                data[k] = (0 until arr.length()).map {
                    val l = arr.getJSONObject(it)
                    SavedLoop(l.getInt("id"), l.getLong("a"), l.getLong("b"), l.getLong("made"))
                }
            }
        }
    }

    fun list(key: String): List<SavedLoop> = data[key].orEmpty()

    fun add(key: String, a: Long, b: Long): SavedLoop {
        val l = SavedLoop(next++, a, b, System.currentTimeMillis())
        data[key] = listOf(l) + list(key)
        save()
        return l
    }

    fun rekey(old: String, new: String) {
        val l = data.remove(old) ?: return
        data[new] = l + list(new)
        save()
    }

    fun delete(key: String, id: Int) {
        data[key] = list(key).filterNot { it.id == id }
        save()
    }

    private fun save() {
        val f = file ?: return
        val tracks = JSONObject()
        data.forEach { (k, v) ->
            if (v.isNotEmpty()) tracks.put(k, JSONArray(v.map {
                JSONObject().put("id", it.id).put("a", it.a).put("b", it.b).put("made", it.made)
            }))
        }
        runCatching { f.writeText(JSONObject().put("next", next).put("tracks", tracks).toString()) }
    }
}

/** Artwork: your own picture for an album (or track) first, then the picture built into the file. */
object ArtStore {
    var version by mutableIntStateOf(0)

    fun file(ctx: Context, key: String): File {
        val dir = File(ctx.filesDir, "art").apply { mkdirs() }
        val safe = key.hashCode().toUInt().toString(16) + "_" + key.length
        return File(dir, "$safe.img")
    }

    fun rekey(ctx: Context, old: String, new: String) {
        val f = file(ctx, old)
        if (f.exists()) { f.renameTo(file(ctx, new)); version++ }
    }

    fun set(ctx: Context, key: String, src: Uri) {
        ctx.contentResolver.openInputStream(src)?.use { input ->
            file(ctx, key).outputStream().use { input.copyTo(it) }
        }
        version++
    }

    fun load(ctx: Context, key: String, mediaUri: String, maxPx: Int): Bitmap? {
        val f = file(ctx, key)
        if (f.exists()) {
            decode(maxPx) { opts -> BitmapFactory.decodeFile(f.path, opts) }?.let { return it }
        }
        if (mediaUri.isEmpty()) return null
        val bytes = runCatching {
            val m = MediaMetadataRetriever()
            try {
                m.setDataSource(ctx, Uri.parse(mediaUri))
                m.embeddedPicture
            } finally {
                runCatching { m.release() }
            }
        }.getOrNull() ?: return null
        return decode(maxPx) { opts -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
    }

    fun decode(maxPx: Int, read: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
        return read(BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
