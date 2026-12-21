package com.coreywarren.dashbuddy

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Listening time and play counts per song, kept on the phone. */
data class Stat(val secs: Long, val plays: Int, val last: Long)

object Stats {
    private var file: File? = null
    private val data = mutableStateMapOf<String, Stat>()
    private var dirty = false

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "stats.json")
        file = f
        if (f.exists()) runCatching {
            val o = JSONObject(f.readText())
            o.keys().forEach { k ->
                val s = o.getJSONObject(k)
                data[k] = Stat(s.optLong("s"), s.optInt("p"), s.optLong("l"))
            }
        }
    }

    fun get(uri: String): Stat? = data[uri]

    /** Adds listening time; [countPlay] adds one play (once per listen, after 30 seconds). */
    fun add(uri: String, secs: Long, countPlay: Boolean) {
        if (uri.isEmpty()) return
        val o = data[uri] ?: Stat(0, 0, 0)
        data[uri] = Stat(o.secs + secs, o.plays + if (countPlay) 1 else 0, System.currentTimeMillis())
        dirty = true
    }

    fun rekey(old: String, new: String) {
        val s = data.remove(old) ?: return
        val n = data[new]
        data[new] = if (n == null) s else Stat(s.secs + n.secs, s.plays + n.plays, maxOf(s.last, n.last))
        dirty = true
        saveIfDirty()
    }

    fun saveIfDirty() {
        if (!dirty) return
        val f = file ?: return
        val o = JSONObject()
        data.forEach { (k, v) -> o.put(k, JSONObject().put("s", v.secs).put("p", v.plays).put("l", v.last)) }
        runCatching { f.writeText(o.toString()) }
        dirty = false
    }
}

/** Your own title, artist and album for a song. Kept in the app; the music file is not changed. */
data class Credit(val title: String, val artist: String, val album: String)

object Credits {
    private var file: File? = null
    private val data = mutableStateMapOf<String, Credit>()
    private var undo: Map<String, Credit?>? = null

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "credits.json")
        file = f
        if (f.exists()) runCatching {
            val o = JSONObject(f.readText())
            o.keys().forEach { k ->
                val c = o.getJSONObject(k)
                data[k] = Credit(c.optString("t"), c.optString("a"), c.optString("b"))
            }
        }
    }

    fun get(uri: String): Credit? = data[uri]

    fun set(uri: String, c: Credit?) {
        if (c == null) data.remove(uri) else data[uri] = c
        save()
    }

    fun rekey(old: String, new: String) {
        val c = data.remove(old) ?: return
        if (data[new] == null) data[new] = c
        save()
    }

    /** Applies several changes at once and remembers how to undo them. */
    fun setMany(changes: Map<String, Credit>) {
        undo = changes.keys.associateWith { data[it] }
        changes.forEach { (k, v) -> data[k] = v }
        save()
    }

    fun canUndo() = undo != null

    fun undoLast() {
        val u = undo ?: return
        u.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
        undo = null
        save()
    }

    private fun save() {
        val f = file ?: return
        val o = JSONObject()
        data.forEach { (k, v) -> o.put(k, JSONObject().put("t", v.title).put("a", v.artist).put("b", v.album)) }
        runCatching { f.writeText(o.toString()) }
    }
}

/** A name that keeps showing up in song titles: likely an artist, album, game or collective. */
data class Suggestion(val name: String, val uris: List<String>, val withoutArtist: Int, val played: Int)

/** Simple pattern matching for credits. No AI, just rules that cover most song titles. */
object Smart {
    private val noise = Regex(
        """[(\[【]\s*(official\s*)?(music\s*)?(video|audio|lyrics?|lyric\s*video|visuali[sz]er|hd|hq|4k|mv|m/v|free\s*download|out\s*now|explicit|clean)(\s*video)?\s*[)\]】]""",
        RegexOption.IGNORE_CASE,
    )
    private val leadingNumber = Regex("""^\d{1,3}\s*[.\-_)]\s+""")
    private val separators = listOf(" - ", " – ", " — ", " | ", " ~ ", " // ", " : ")
    private val byPattern = Regex("""^(.+?)\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)

    private val stop = setOf(
        "the", "a", "an", "and", "of", "to", "in", "on", "for", "with", "at", "by", "from", "is", "it", "my", "your",
        "feat", "feat.", "ft", "ft.", "featuring", "official", "video", "audio", "lyrics", "lyric", "music", "song",
        "remix", "mix", "edit", "version", "live", "hd", "hq", "mp3", "ost", "soundtrack", "original", "full",
        "theme", "extended", "remastered", "instrumental", "cover", "op", "ed", "part", "pt", "vol", "no",
        "de", "la", "le", "el", "y", "i", "you", "me", "we", "x", "vs", "vs.",
    )

    fun clean(s: String): String =
        noise.replace(s.replace('_', ' '), " ").replace(Regex("""\s+"""), " ").trim()

    fun trimSeps(s: String): String =
        s.replace(Regex("""\s+"""), " ").trim().trim('-', '–', '—', '|', '~', '/', ':', '·', ',', ' ').trim()

    fun removePhrase(text: String, phrase: String): String =
        if (phrase.isBlank()) text else trimSeps(text.replace(phrase, " ", ignoreCase = true))

    fun lower(s: String) = s.lowercase()
    fun upper(s: String) = s.uppercase()
    fun titleCase(s: String) = s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }

    data class Guess(val title: String, val artist: String)

    /** Best guess at title and artist from a messy song title or file name. */
    fun guess(source: String, knownNames: List<String>): Guess {
        val s = leadingNumber.replace(clean(source), "")
        val hit = knownNames.filter { it.length >= 2 }.sortedByDescending { it.length }
            .firstOrNull { Regex("""(^|[^\p{L}\p{N}])${Regex.escape(it)}($|[^\p{L}\p{N}])""", RegexOption.IGNORE_CASE).containsMatchIn(s) }
        if (hit != null) {
            val i = s.indexOf(hit, ignoreCase = true)
            val rest = trimSeps(s.substring(0, i) + " " + s.substring(i + hit.length))
            if (rest.isNotBlank()) return Guess(rest, s.substring(i, i + hit.length))
        }
        for (sep in separators) {
            val i = s.indexOf(sep)
            if (i > 0) {
                val left = trimSeps(s.substring(0, i))
                val right = trimSeps(s.substring(i + sep.length))
                if (left.isNotBlank() && right.isNotBlank()) return Guess(right, left)
            }
        }
        byPattern.find(s)?.let { return Guess(trimSeps(it.groupValues[1]), trimSeps(it.groupValues[2])) }
        return Guess(trimSeps(s), "")
    }

    private val wordRe = Regex("""[\p{L}\p{N}][\p{L}\p{N}'&.]*""")

    /**
     * Finds words and short phrases that appear in the titles of 3 or more songs.
     * Songs you've played count extra, so names you listen to rise to the top.
     */
    fun suggestions(tracks: List<Track>, rawTitles: Map<String, String>, ignored: Set<String>): List<Suggestion> {
        val songs = HashMap<String, MutableSet<String>>()
        val casing = HashMap<String, HashMap<String, Int>>()
        for (t in tracks) {
            val title = clean(rawTitles[t.uri] ?: t.title)
            val words = wordRe.findAll(title).map { it.value.trimEnd('.') }.filter { it.isNotEmpty() }.toList()
            for (n in 1..3) {
                for (i in 0..words.size - n) {
                    val gram = words.subList(i, i + n)
                    val low = gram.joinToString(" ").lowercase()
                    if (gram.first().lowercase() in stop || gram.last().lowercase() in stop) continue
                    if (n == 1 && (low.length < 3 || low.all { it.isDigit() })) continue
                    if (gram.all { w -> w.all { it.isDigit() } }) continue
                    if (low in ignored) continue
                    songs.getOrPut(low) { HashSet() }.add(t.uri)
                    val shown = gram.joinToString(" ")
                    val m = casing.getOrPut(low) { HashMap() }
                    m[shown] = (m[shown] ?: 0) + 1
                }
            }
        }
        val byUri = tracks.associateBy { it.uri }
        var found = songs.filter { it.value.size >= 3 }
        // Prefer the longer phrase when it covers most of the same songs ("midori" vs "midori sound").
        found = found.filter { (low, set) ->
            found.none { (other, os) -> other != low && other.contains(low) && os.size >= set.size * 0.8 }
        }
        return found.map { (low, set) ->
            val name = casing[low]?.maxByOrNull { it.value }?.key ?: low
            val list = set.toList()
            val without = list.count { u -> byUri[u]?.let { it.artist.isBlank() && it.albumArtist.isBlank() } == true }
            val played = list.count { (Stats.get(it)?.secs ?: 0L) > 0L }
            Suggestion(name, list, without, played)
        }
            .filter { s -> s.withoutArtist > 0 || s.uris.any { u -> byUri[u]?.shownArtist?.equals(s.name, true) != true } }
            .sortedByDescending { it.uris.size + 2 * it.played }
            .take(12)
    }

    @Suppress("unused")
    private fun jsonList(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
}
