package com.coreywarren.dashbuddy

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Remembers what was playing (the queue the player had, which song, and how far in) in resume.json.
 * When the player starts again after an update, a crash or the app being closed, it reloads that
 * queue at the same song and time, paused, so pressing Play carries on.
 */
object Resume {
    private fun file(ctx: Context) = File(ctx.filesDir, "resume.json")

    fun save(ctx: Context, p: Player) {
        runCatching {
            val n = p.mediaItemCount
            if (n == 0) return
            val items = JSONArray()
            for (i in 0 until n) {
                val m = p.getMediaItemAt(i)
                items.put(
                    JSONObject().put("id", m.mediaId)
                        .put("t", m.mediaMetadata.title?.toString().orEmpty())
                        .put("a", m.mediaMetadata.artist?.toString().orEmpty())
                        .put("al", m.mediaMetadata.albumTitle?.toString().orEmpty())
                )
            }
            val o = JSONObject()
                .put("items", items)
                .put("index", p.currentMediaItemIndex)
                .put("pos", p.currentPosition.coerceAtLeast(0L))
                .put("repeat", p.repeatMode)
                .put("shuffled", QueueOps.shuffled)
                .put("at", System.currentTimeMillis())
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        }
    }

    fun restore(ctx: Context, p: Player) {
        if (p.mediaItemCount > 0) return
        val f = file(ctx)
        if (!f.exists()) return
        val o = JSONObject(f.readText())
        val arr = o.getJSONArray("items")
        val known = runCatching { Library.tracks.associateBy { it.uri } }.getOrDefault(emptyMap())
        val items = (0 until arr.length()).map { i ->
            val j = arr.getJSONObject(i)
            val id = j.getString("id")
            known[id]?.toItem() ?: MediaItem.Builder()
                .setMediaId(id).setUri(Uri.parse(id))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(j.optString("t").ifBlank { null })
                        .setArtist(j.optString("a").ifBlank { null })
                        .setAlbumTitle(j.optString("al").ifBlank { null })
                        .build()
                ).build()
        }
        if (items.isEmpty()) return
        val index = o.optInt("index").coerceIn(0, items.size - 1)
        val pos = o.optLong("pos")
        p.setMediaItems(items, index, pos)
        p.repeatMode = o.optInt("repeat", Player.REPEAT_MODE_OFF)
        QueueOps.shuffled = o.optBoolean("shuffled")
        p.playWhenReady = false
        p.prepare()
        DebugLog.log("svc", "resumed ${items.size} songs at #$index, ${pos / 1000}s (saved ${(System.currentTimeMillis() - o.optLong("at")) / 1000}s ago)")
    }
}
