package com.coreywarren.dashbuddy

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One played song: its address, its fingerprint (so it's still found after a rename or move), and when. */
data class HEntry(val uri: String, val fp: String, val at: Long)

/** The last 50 songs you played, oldest first. Kept in history.json. */
object History {
    const val MAX = 50
    private var file: File? = null
    var list by mutableStateOf<List<HEntry>>(emptyList())
        private set

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "history.json")
        file = f
        if (f.exists()) runCatching {
            val a = JSONArray(f.readText())
            list = (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                HEntry(o.getString("u"), o.optString("f"), o.optLong("t"))
            }
        }
    }

    private fun save() {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("u", it.uri).put("f", it.fp).put("t", it.at)) }
        runCatching { file?.writeText(a.toString()) }
    }

    /** Records a song as played. Playing the same song twice in a row counts once. */
    fun add(uri: String) {
        if (uri.isEmpty()) return
        val fp = runCatching { Library.rawTracks.firstOrNull { it.uri == uri }?.fp }.getOrNull().orEmpty()
        val now = System.currentTimeMillis()
        val l = list.toMutableList()
        if (l.lastOrNull()?.uri == uri) l[l.size - 1] = l.last().copy(at = now, fp = fp.ifEmpty { l.last().fp })
        else l += HEntry(uri, fp, now)
        list = l.takeLast(MAX)
        save()
    }

    /** A song was renamed or moved. */
    fun rekey(old: String, new: String) {
        if (list.none { it.uri == old }) return
        list = list.map { if (it.uri == old) it.copy(uri = new) else it }
        save()
    }

    /** The history as library songs, oldest first, matched by address and then by fingerprint. */
    fun tracks(all: List<Track>): List<Pair<HEntry, Track>> {
        val byUri = all.associateBy { it.uri }
        val byFp = all.filter { it.fp.isNotEmpty() }.associateBy { it.fp }
        return list.mapNotNull { e -> (byUri[e.uri] ?: e.fp.takeIf { it.isNotEmpty() }?.let { byFp[it] })?.let { e to it } }
    }
}
