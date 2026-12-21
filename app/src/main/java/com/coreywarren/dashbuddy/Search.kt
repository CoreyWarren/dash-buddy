package com.coreywarren.dashbuddy

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.Normalizer

/* ------------------------------------------------------------------------------------------------
 * The search engine.
 *
 * Words are matched against title, artist, album, album artist and file name, ignoring case,
 * accents and full-width characters. Each word must match somewhere (unless negated). Scoring:
 * whole word > start of a word > inside a word > one or two typos, weighted by field (title most).
 *
 * Extras you can type:
 *   artist:sheena   album:"kalk samen"   title:blue   file:2045   year:2019   year:2010-2019
 *   year:>2015   -live (leave out)   "exact words"
 * ---------------------------------------------------------------------------------------------- */

private val marks = Regex("\\p{Mn}+")
private val junk = Regex("[^\\p{L}\\p{N}]+")

/** Lowercase, no accents, full-width letters folded, punctuation turned into spaces. */
fun norm(s: String): String {
    val k = Normalizer.normalize(s, Normalizer.Form.NFKC)
    val d = Normalizer.normalize(k, Normalizer.Form.NFKD).replace(marks, "")
    return d.lowercase().replace(junk, " ").trim()
}

/** Edit distance with an early stop once it passes [max]. */
private fun within(a: String, b: String, max: Int): Boolean {
    if (kotlin.math.abs(a.length - b.length) > max) return false
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        var best = cur[0]
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            if (cur[j] < best) best = cur[j]
        }
        if (best > max) return false
        prev = cur
    }
    return prev[b.length] <= max
}

enum class Field(val label: String, val weight: Float) {
    Title("Title", 1.0f), Artist("Artist", 0.85f), Album("Album", 0.7f), File("File name", 0.35f)
}

/** One piece of what you typed. */
data class Term(val text: String, val field: Field?, val negate: Boolean, val phrase: Boolean)

data class Query(
    val terms: List<Term>,
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
) {
    val positive get() = terms.filter { !it.negate }
    val isEmpty get() = terms.isEmpty() && yearFrom == null && yearTo == null
}

fun parseQuery(raw: String): Query {
    val out = ArrayList<Term>()
    var yFrom: Int? = null
    var yTo: Int? = null
    // Split on spaces, keeping "quoted words" together, including after field: and -.
    val parts = Regex("""-?(?:\w+:)?"[^"]*"?|\S+""").findAll(raw).map { it.value }.toList()
    for (p0 in parts) {
        var p = p0
        val neg = p.startsWith("-") && p.length > 1
        if (neg) p = p.substring(1)
        var field: Field? = null
        val colon = p.indexOf(':')
        if (colon > 0) {
            val key = p.substring(0, colon).lowercase()
            val value = p.substring(colon + 1)
            when (key) {
                "title", "t", "song" -> field = Field.Title
                "artist", "a", "by" -> field = Field.Artist
                "album", "al" -> field = Field.Album
                "file", "f" -> field = Field.File
                "year", "y" -> {
                    val v = value.trim('"')
                    when {
                        v.startsWith(">") -> yFrom = v.drop(1).toIntOrNull()?.plus(1)
                        v.startsWith("<") -> yTo = v.drop(1).toIntOrNull()?.minus(1)
                        v.contains('-') -> { yFrom = v.substringBefore('-').toIntOrNull(); yTo = v.substringAfter('-').toIntOrNull() }
                        else -> v.toIntOrNull()?.let { yFrom = it; yTo = it }
                    }
                    continue
                }
            }
            if (field != null) p = value
        }
        val phrase = p.startsWith("\"")
        val text = norm(p.trim('"'))
        if (text.isEmpty()) continue
        if (phrase || field != null) out += Term(text, field, neg, phrase)
        else text.split(' ').filter { it.isNotEmpty() }.forEach { out += Term(it, null, neg, false) }
    }
    return Query(out, yFrom, yTo)
}

/** A song with its search fields prepared once. */
class Indexed(val t: Track) {
    val title = norm(t.title)
    val artist = norm(t.artist + " " + t.albumArtist)
    val album = norm(t.album)
    val file = norm(t.name.substringBeforeLast('.'))
    val year = t.year.take(4).toIntOrNull()
    fun of(f: Field) = when (f) { Field.Title -> title; Field.Artist -> artist; Field.Album -> album; Field.File -> file }
}

/** How well one word matches one field: 0 if not at all. */
private fun scoreIn(text: String, term: Term): Float {
    if (text.isEmpty()) return 0f
    if (term.phrase) return if (text.contains(term.text)) 90f else 0f
    var best = 0f
    for (w in text.split(' ')) {
        val s = when {
            w == term.text -> 100f
            w.startsWith(term.text) -> 70f
            w.contains(term.text) -> 45f
            term.text.length >= 8 && within(w, term.text, 2) -> 22f
            term.text.length >= 4 && within(w, term.text, 1) -> 25f
            // CJK and other unspaced scripts: a match anywhere in the text counts.
            else -> if (text.contains(term.text)) 40f else 0f
        }
        if (s > best) best = s
        if (best >= 100f) break
    }
    return best
}

/** The score of a song, or null if it doesn't match. [scope] limits plain words to one field. */
fun scoreSong(x: Indexed, q: Query, scope: Field?): Float? {
    if (q.yearFrom != null || q.yearTo != null) {
        val y = x.year ?: return null
        if (q.yearFrom != null && y < q.yearFrom) return null
        if (q.yearTo != null && y > q.yearTo) return null
    }
    var total = 0f
    for (term in q.terms) {
        val fields = term.field?.let { listOf(it) } ?: scope?.let { listOf(it) } ?: Field.entries
        var best = 0f
        for (f in fields) {
            val s = scoreIn(x.of(f), term) * f.weight
            if (s > best) best = s
        }
        if (term.negate) { if (best > 0f) return null } else { if (best <= 0f) return null; total += best }
    }
    return total
}

/** Bolds the parts of [text] that match what you typed. */
fun highlight(text: String, q: Query): AnnotatedString {
    val words = q.positive.map { it.text }.filter { it.isNotBlank() }
    if (words.isEmpty()) return AnnotatedString(text)
    // Map positions in the folded text back to the original, character by character.
    val folded = StringBuilder()
    val back = ArrayList<Int>()
    text.forEachIndexed { i, ch ->
        val n = norm(ch.toString()).ifEmpty { " " }
        n.forEach { c -> folded.append(c); back.add(i) }
    }
    val f = folded.toString()
    val hit = BooleanArray(text.length)
    for (w in words.flatMap { it.split(' ') }.filter { it.isNotEmpty() }) {
        var from = 0
        while (true) {
            val at = f.indexOf(w, from)
            if (at < 0) break
            for (k in at until (at + w.length).coerceAtMost(back.size)) hit[back[k]] = true
            from = at + 1
        }
    }
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val on = hit[i]
            var j = i
            while (j < text.length && hit[j] == on) j++
            if (on) pushStyle(SpanStyle(fontWeight = FontWeight.Bold, background = Pal.AmberTint))
            append(text.substring(i, j))
            if (on) pop()
            i = j
        }
    }
}

/* ------------------------------------------------------------------------------------------------
 * Search settings, kept while you move around the app.
 * ---------------------------------------------------------------------------------------------- */

enum class SortBy(val label: String) {
    Best("Best match"), Title("Title"), Artist("Artist"), Album("Album"), Year("Year"),
    Plays("Most played"), Listened("Time listened"), Recent("Last played"), Added("Date added"), Length("Length"),
}

object Search {
    var open by mutableStateOf(false)
    var text by mutableStateOf("")

    var songs by mutableStateOf(true)
    var albums by mutableStateOf(true)
    var artists by mutableStateOf(true)
    var lists by mutableStateOf(true)

    var scope by mutableStateOf<Field?>(null)
    /** any, never, once, often (5+), favourite (20+) */
    var played by mutableStateOf("any")
    /** any, short (<3 min), mid (3–6), long (>6) */
    var length by mutableStateOf("any")
    /** any, day, week, month, year */
    var added by mutableStateOf("any")
    /** any, day, week, month, ages (not in 3 months) */
    var lastPlayed by mutableStateOf("any")
    var needsCredits by mutableStateOf(false)
    var hasLoops by mutableStateOf(false)
    var customArt by mutableStateOf(false)
    /** any, in, out */
    var inPlaylist by mutableStateOf("any")
    var sort by mutableStateOf(SortBy.Best)
    var desc by mutableStateOf(false)
    var showFilters by mutableStateOf(false)

    val recent = mutableStateListOf<String>()
    private var loaded = false

    fun activeFilters(): Int = listOf(
        scope != null, played != "any", length != "any", added != "any", lastPlayed != "any",
        needsCredits, hasLoops, customArt, inPlaylist != "any",
    ).count { it }

    fun resetFilters() {
        scope = null; played = "any"; length = "any"; added = "any"; lastPlayed = "any"
        needsCredits = false; hasLoops = false; customArt = false; inPlaylist = "any"
        sort = SortBy.Best; desc = false
    }

    fun loadRecent(ctx: Context) {
        if (loaded) return
        loaded = true
        val s = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).getString("recentSearches", null) ?: return
        runCatching { val a = JSONArray(s); recent.clear(); for (i in 0 until a.length()) recent += a.getString(i) }
    }

    fun remember(ctx: Context, q: String) {
        val t = q.trim()
        if (t.length < 2) return
        recent.remove(t); recent.add(0, t)
        while (recent.size > 12) recent.removeAt(recent.size - 1)
        save(ctx)
    }

    fun forget(ctx: Context, q: String) { recent.remove(q); save(ctx) }

    private fun save(ctx: Context) {
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit()
            .putString("recentSearches", JSONArray(recent.toList()).toString()).apply()
    }
}

/** What a search found. */
class Results(
    val query: Query,
    val songs: List<Track>,
    val albums: List<Album>,
    val artists: List<Pair<String, List<Track>>>,
    val playlists: List<Playlist>,
    val millis: Long,
)

private const val DAY = 24L * 60 * 60 * 1000

/** Runs a search with every filter and sort applied. Pure: safe to run off the main thread. */
fun runSearch(text: String, all: List<Track>, playlists: List<Playlist>, ctx: Context): Results {
    val start = System.nanoTime()
    val q = parseQuery(text)
    val now = System.currentTimeMillis()
    val inAnyList: Set<String> by lazy { playlists.flatMap { Playlists.tracksOf(it, all) }.map { it.uri }.toSet() }

    fun keep(t: Track): Boolean {
        val st = Stats.get(t.uri)
        val plays = st?.plays ?: 0
        when (Search.played) {
            "never" -> if (plays > 0 || (st?.secs ?: 0) > 0) return false
            "once" -> if (plays < 1) return false
            "often" -> if (plays < 5) return false
            "fav" -> if (plays < 20) return false
        }
        val min = t.durationMs / 60000.0
        when (Search.length) {
            "short" -> if (t.durationMs <= 0 || min >= 3) return false
            "mid" -> if (min < 3 || min > 6) return false
            "long" -> if (min <= 6) return false
        }
        val age = now - t.modified
        when (Search.added) {
            "day" -> if (age > DAY) return false
            "week" -> if (age > 7 * DAY) return false
            "month" -> if (age > 31 * DAY) return false
            "year" -> if (age > 366 * DAY) return false
        }
        val last = st?.last ?: 0L
        when (Search.lastPlayed) {
            "day" -> if (last == 0L || now - last > DAY) return false
            "week" -> if (last == 0L || now - last > 7 * DAY) return false
            "month" -> if (last == 0L || now - last > 31 * DAY) return false
            "ages" -> if (last != 0L && now - last < 92 * DAY) return false
        }
        if (Search.needsCredits && !Library.needsCredits(t)) return false
        if (Search.hasLoops && LoopStore.list(t.uri).isEmpty()) return false
        if (Search.customArt && !ArtStore.file(ctx, t.artKey).exists()) return false
        when (Search.inPlaylist) {
            "in" -> if (t.uri !in inAnyList) return false
            "out" -> if (t.uri in inAnyList) return false
        }
        return true
    }

    val scored = ArrayList<Pair<Track, Float>>()
    for (t in all) {
        if (!keep(t)) continue
        val s = if (q.isEmpty) 0f else scoreSong(Indexed(t), q, Search.scope) ?: continue
        // A small nudge for songs you play a lot, so ties favour your favourites.
        val bonus = kotlin.math.ln(1.0 + (Stats.get(t.uri)?.plays ?: 0)).toFloat()
        scored += t to (s + bonus)
    }

    val cmp: Comparator<Pair<Track, Float>> = when (Search.sort) {
        SortBy.Best -> compareByDescending<Pair<Track, Float>> { it.second }.thenBy { it.first.title.lowercase() }
        SortBy.Title -> compareBy { it.first.title.lowercase() }
        SortBy.Artist -> compareBy<Pair<Track, Float>> { it.first.shownArtist.lowercase() }.thenBy { it.first.album.lowercase() }.thenBy { it.first.trackNo }
        SortBy.Album -> compareBy<Pair<Track, Float>> { it.first.shownAlbum.lowercase() }.thenBy { it.first.disc }.thenBy { it.first.trackNo }
        SortBy.Year -> compareBy<Pair<Track, Float>> { it.first.year.take(4).toIntOrNull() ?: 0 }.thenBy { it.first.title.lowercase() }
        SortBy.Plays -> compareByDescending { Stats.get(it.first.uri)?.plays ?: 0 }
        SortBy.Listened -> compareByDescending { Stats.get(it.first.uri)?.secs ?: 0L }
        SortBy.Recent -> compareByDescending { Stats.get(it.first.uri)?.last ?: 0L }
        SortBy.Added -> compareByDescending { it.first.modified }
        SortBy.Length -> compareByDescending { it.first.durationMs }
    }
    var songs = scored.sortedWith(cmp).map { it.first }
    if (Search.desc) songs = songs.reversed()

    // Albums, artists and playlists match on their own names.
    val filtering = Search.activeFilters() > 0
    val albums = if (q.isEmpty && !filtering) emptyList() else {
        val pool = if (filtering) Library.albumsOf(songs) else Library.albumsOf(all)
        pool.mapNotNull { al ->
            if (q.isEmpty) return@mapNotNull al to 0f
            val x = Query(q.terms.filter { it.field == null || it.field == Field.Album || it.field == Field.Artist }, q.yearFrom, q.yearTo)
            val name = norm(al.title); val by = norm(al.artist)
            var total = 0f
            for (term in x.terms) {
                val s = maxOf(scoreIn(name, term), scoreIn(by, term) * 0.8f)
                if (term.negate) { if (s > 0f) return@mapNotNull null } else { if (s <= 0f) return@mapNotNull null; total += s }
            }
            al to total
        }.sortedByDescending { it.second }.map { it.first }
    }
    val artists = if (q.isEmpty && !filtering) emptyList() else {
        val pool = (if (filtering) songs else all).groupBy { it.groupArtist }.toList()
        pool.mapNotNull { (name, list) ->
            if (q.isEmpty) return@mapNotNull Triple(name, list, 0f)
            val n = norm(name)
            var total = 0f
            for (term in q.terms.filter { it.field == null || it.field == Field.Artist }) {
                val s = scoreIn(n, term)
                if (term.negate) { if (s > 0f) return@mapNotNull null } else { if (s <= 0f) return@mapNotNull null; total += s }
            }
            Triple(name, list, total)
        }.sortedWith(compareByDescending<Triple<String, List<Track>, Float>> { it.third }.thenBy { it.first.lowercase() })
            .map { it.first to it.second }
    }
    val lists = if (q.isEmpty) emptyList() else playlists.filter { p ->
        val n = norm(p.name)
        q.terms.filter { it.field == null }.all { term -> (scoreIn(n, term) > 0f) != term.negate }
    }
    return Results(q, songs, albums, artists, lists, (System.nanoTime() - start) / 1_000_000)
}

/* ------------------------------------------------------------------------------------------------
 * The search screen.
 * ---------------------------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(c: MediaController?, onOpenNow: () -> Unit, onFixCredits: (String) -> Unit) {
    val ctx = LocalContext.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    BackHandler { Search.open = false }
    LaunchedEffect(Unit) { Search.loadRecent(ctx); runCatching { if (Search.text.isEmpty()) focus.requestFocus() } }

    // Re-run whenever the words, a filter, the sort or the library changes (short pause while typing).
    val key = listOf(
        Search.text, Search.scope, Search.played, Search.length, Search.added, Search.lastPlayed, Search.needsCredits,
        Search.hasLoops, Search.customArt, Search.inPlaylist, Search.sort, Search.desc,
    )
    var results by androidx.compose.runtime.remember { mutableStateOf<Results?>(null) }
    LaunchedEffect(key, Library.tracks, Playlists.list) {
        delay(120)
        val all = Library.tracks
        val pls = Playlists.list
        val app = ctx.applicationContext
        val text = Search.text
        results = withContext(Dispatchers.Default) { runSearch(text, all, pls, app) }
    }

    var songMenu by remember { mutableStateOf<String?>(null) }
    var albumMenu by remember { mutableStateOf<String?>(null) }
    var artistMenu by remember { mutableStateOf<String?>(null) }
    var listMenu by remember { mutableStateOf<String?>(null) }
    var allMenu by remember { mutableStateOf(false) }
    var addAll by remember { mutableStateOf(false) }
    val r = results

    songMenu?.let { u -> Library.tracks.firstOrNull { it.uri == u }?.let { t ->
        SongMenu(t, c, onDismiss = { songMenu = null }, onFixCredits = { onFixCredits(t.uri) })
    } }
    albumMenu?.let { k -> r?.albums?.firstOrNull { it.key == k }?.let { al ->
        AlbumMenu(al, c, onDismiss = { albumMenu = null }, onOpenNow = onOpenNow)
    } }
    artistMenu?.let { n -> r?.artists?.firstOrNull { it.first == n }?.let { (name, list) ->
        ArtistMenu(name, list, c, onDismiss = { artistMenu = null }, onOpenNow = onOpenNow)
    } }
    listMenu?.let { id -> Playlists.list.firstOrNull { it.id == id }?.let { p ->
        PlaylistMenu(p, c, onDismiss = { listMenu = null }, onOpenNow = onOpenNow)
    } }
    if (addAll && r != null) AddToPlaylistDialog(r.songs, onDismiss = { addAll = false })
    if (allMenu && r != null) ActionMenu(
        "All ${r.songs.size} songs found", Search.text, onDismiss = { allMenu = false },
        items = listActions(c, r.songs, { addAll = true }, onOpenNow),
    )

    fun keepQuery() = Search.remember(ctx, Search.text)

    Column(Modifier.fillMaxSize()) {
        // Search bar
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Filled.ArrowBack, "Close search") { Search.open = false }
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(2.dp, Pal.Ink, RoundedCornerShape(12.dp))
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, Modifier.size(22.dp), tint = Pal.Dim)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (Search.text.isEmpty()) Body("Songs, artists, albums, playlists", 18.sp, maxLines = 1)
                    BasicTextField(
                        Search.text, { Search.text = it }, singleLine = true,
                        textStyle = TextStyle(fontFamily = Barlow, fontSize = 19.sp, color = Pal.Ink),
                        cursorBrush = SolidColor(Pal.Ink),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keepQuery(); focusManager.clearFocus() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (Search.text.isNotEmpty()) IconBtn(Icons.Filled.Close, "Clear", 22.dp) { Search.text = ""; runCatching { focus.requestFocus() } }
            }
            Spacer(Modifier.width(4.dp))
            val n = Search.activeFilters()
            Box {
                IconBtn(Icons.Filled.Tune, "Filters and sorting") { Search.showFilters = !Search.showFilters }
                if (n > 0) Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp).clip(RoundedCornerShape(9.dp)).background(Pal.Red),
                    contentAlignment = Alignment.Center,
                ) { Text("$n", color = Pal.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Pal.Red))

        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            // What kinds of results to show, with counts.
            item {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KindChip("Songs", r?.songs?.size, Search.songs) { Search.songs = !Search.songs }
                    KindChip("Albums", r?.albums?.size, Search.albums) { Search.albums = !Search.albums }
                    KindChip("Artists", r?.artists?.size, Search.artists) { Search.artists = !Search.artists }
                    KindChip("Playlists", r?.playlists?.size, Search.lists) { Search.lists = !Search.lists }
                }
            }

            if (Search.showFilters) item { FiltersPanel() }

            val nothingAsked = Search.text.isBlank() && Search.activeFilters() == 0
            if (nothingAsked) {
                if (Search.recent.isNotEmpty()) {
                    item { SectionLabel("Recent searches", Modifier.padding(top = 14.dp)) }
                    items(Search.recent.toList(), key = { "r:$it" }) { q ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .combinedClickable(onClick = { Search.text = q }, onLongClick = { Search.forget(ctx, q) }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.History, null, Modifier.size(22.dp), tint = Pal.Dim)
                            Spacer(Modifier.width(14.dp))
                            Body(q, 18.sp, Modifier.weight(1f), color = Pal.Ink, maxLines = 1)
                            IconBtn(Icons.Filled.Close, "Remove $q", 20.dp) { Search.forget(ctx, q) }
                        }
                    }
                }
                return@LazyColumn
            }
            if (r == null) return@LazyColumn

            val q = r.query
            val total = (if (Search.songs) r.songs.size else 0) + (if (Search.albums) r.albums.size else 0) +
                (if (Search.artists) r.artists.size else 0) + (if (Search.lists) r.playlists.size else 0)
            item {
                Body("$total found · ${r.millis} ms", 13.sp, Modifier.padding(top = 10.dp))
                if (total == 0) Body("Nothing matches. Try fewer words, or loosen the filters.", 16.sp, Modifier.padding(top = 8.dp), color = Pal.Ink)
            }

            if (Search.artists && r.artists.isNotEmpty()) {
                item { SectionLabel("Artists · ${r.artists.size}", Modifier.padding(top = 12.dp)) }
                items(r.artists.take(if (r.songs.isEmpty()) 200 else 8), key = { "a:" + it.first }) { (name, list) ->
                    ResultRow(
                        Pal.Green, highlight(name, q), AnnotatedString("${list.size} songs"),
                        onClick = { keepQuery(); Search.open = false; LibNav.showArtist(name) },
                        onLong = { artistMenu = name },
                        leading = {},
                        afterText = { ArtistCovers(list) },
                    )
                }
            }
            if (Search.albums && r.albums.isNotEmpty()) {
                item { SectionLabel("Albums · ${r.albums.size}", Modifier.padding(top = 12.dp)) }
                items(r.albums.take(if (r.songs.isEmpty()) 300 else 12), key = { "al:" + it.key }) { al ->
                    ResultRow(
                        Pal.Blue, highlight(al.title, q),
                        AnnotatedString(listOfNotNull(al.artist, al.year.ifBlank { null }, "${al.tracks.size} songs").joinToString(" · ")),
                        onClick = { keepQuery(); Search.open = false; LibNav.showAlbum(al.key) },
                        onLong = { albumMenu = al.key },
                        leading = { Thumb(al.tracks.first(), 48.dp) },
                    )
                }
            }
            if (Search.lists && r.playlists.isNotEmpty()) {
                item { SectionLabel("Playlists · ${r.playlists.size}", Modifier.padding(top = 12.dp)) }
                items(r.playlists, key = { "p:" + it.id }) { p ->
                    ResultRow(
                        Pal.Violet, highlight(p.name, q), AnnotatedString("${p.entries.size} songs"),
                        onClick = { keepQuery(); Search.open = false; LibNav.showPlaylist(p.id) },
                        onLong = { listMenu = p.id },
                        leading = { Icon(Icons.Filled.QueueMusic, null, Modifier.size(40.dp), tint = Pal.Violet) },
                    )
                }
            }
            if (Search.songs && r.songs.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Songs · ${r.songs.size}" + if (Search.sort != SortBy.Best) " · by ${Search.sort.label.lowercase()}" else "", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DButton({ keepQuery(); Library.play(c, r.songs, 0); onOpenNow() }, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink, minHeight = 48.dp) {
                            Ic(Icons.Filled.PlayArrow, 24.dp); Cond("Play all", 18.sp)
                        }
                        DButton({ keepQuery(); Library.play(c, r.songs, r.songs.indices.random(), shuffle = true); onOpenNow() }, Modifier.weight(1f), minHeight = 48.dp) {
                            Ic(Icons.Filled.Shuffle, 22.dp); Cond("Shuffle", 18.sp)
                        }
                        DButton({ allMenu = true }, minHeight = 48.dp, desc = "More for all results") { Ic(Icons.Filled.MoreHoriz, 24.dp) }
                    }
                }
                itemsIndexed(r.songs, key = { _, t -> "s:" + t.uri }) { i, t ->
                    val st = Stats.get(t.uri)
                    val extra = when (Search.sort) {
                        SortBy.Plays -> st?.plays?.let { if (it == 1) "1 play" else "$it plays" }
                        SortBy.Listened -> st?.secs?.let { "${it / 60} min listened" }
                        SortBy.Recent -> st?.last?.takeIf { it > 0 }?.let { ago(it) }
                        SortBy.Added -> ago(t.modified, "added ")
                        SortBy.Length, SortBy.Best -> if (t.durationMs > 0) fmt(t.durationMs) else null
                        SortBy.Year -> t.year.take(4).ifBlank { null }
                        else -> null
                    }
                    val sub = buildAnnotatedString {
                        append(highlight(t.shownArtist, q))
                        if (t.album.isNotBlank()) { append(" · "); append(highlight(t.album, q)) }
                        if (extra != null) append(" · $extra")
                    }
                    ResultRow(
                        if (Library.needsCredits(t)) Pal.Amber else Pal.Border, highlight(t.title, q), sub,
                        onClick = { keepQuery(); Library.play(c, r.songs, i); onOpenNow() },
                        onLong = { songMenu = t.uri },
                        leading = { Thumb(t, 48.dp) },
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

private fun ago(t: Long, prefix: String = ""): String {
    val d = (System.currentTimeMillis() - t) / DAY
    return prefix + when {
        d < 1 -> "today"
        d < 2 -> "yesterday"
        d < 31 -> "$d days ago"
        d < 365 -> "${d / 30} months ago"
        else -> "${d / 365} years ago"
    }
}

@Composable
private fun KindChip(label: String, count: Int?, on: Boolean, onClick: () -> Unit) {
    DButton(
        onClick,
        bg = if (on) Pal.Ink else Pal.White, fg = if (on) Pal.White else Pal.Dim,
        border = if (on) Pal.Ink else Pal.Border, minHeight = 42.dp,
    ) { Cond(if (count != null) "$label $count" else label, 17.sp) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ResultRow(
    stripe: androidx.compose.ui.graphics.Color,
    title: AnnotatedString,
    sub: AnnotatedString,
    onClick: () -> Unit,
    onLong: () -> Unit,
    leading: @Composable () -> Unit,
    afterText: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(2.dp, Pal.Line, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).height(64.dp).background(stripe))
        Spacer(Modifier.width(10.dp))
        if (afterText == null) {
            leading()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(title, color = Pal.Ink, fontFamily = BarlowCond, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, color = Pal.Dim, fontFamily = Barlow, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            // Name first, covers right after it; a long name gives way and scrolls so the covers always show.
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f, fill = false).padding(vertical = 8.dp)) {
                Text(title, Modifier.marquee(), color = Pal.Ink, fontFamily = BarlowCond, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1)
                Text(sub, Modifier.marquee(), color = Pal.Dim, fontFamily = Barlow, fontSize = 14.sp, maxLines = 1)
            }
            Spacer(Modifier.width(14.dp))
            afterText()
            Spacer(Modifier.weight(0.0001f))
        }
        Spacer(Modifier.width(10.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FiltersPanel() {
    Panel(Pal.Amber) {
        @Composable
        fun Group(title: String, options: List<Pair<String, String>>, value: String, set: (String) -> Unit) {
            SectionLabel(title, Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { (v, label) -> SmallChip(label, value == v) { set(v) } }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cond("Filters and sorting", 21.sp, Modifier.weight(1f), color = Pal.Ink)
            if (Search.activeFilters() > 0 || Search.sort != SortBy.Best || Search.desc) {
                DButton({ Search.resetFilters() }, minHeight = 40.dp) { Cond("Reset", 16.sp) }
            }
        }

        SectionLabel("Sort songs by", Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SortBy.entries.forEach { s -> SmallChip(s.label, Search.sort == s) { Search.sort = s } }
            DButton({ Search.desc = !Search.desc }, minHeight = 40.dp, desc = if (Search.desc) "Reversed" else "Normal order") {
                Ic(if (Search.desc) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward, 18.dp)
                Cond(if (Search.desc) "Reversed" else "Normal", 15.sp)
            }
        }

        Group(
            "Look for words in",
            listOf("any" to "Everything") + Field.entries.map { it.name to it.label },
            Search.scope?.name ?: "any",
        ) { v -> Search.scope = Field.entries.firstOrNull { it.name == v } }
        Group(
            "Times played",
            listOf("any" to "Any", "never" to "Never", "once" to "At least once", "often" to "5+ plays", "fav" to "20+ plays"),
            Search.played,
        ) { Search.played = it }
        Group(
            "Last played",
            listOf("any" to "Any time", "day" to "Today", "week" to "This week", "month" to "This month", "ages" to "Not in 3 months"),
            Search.lastPlayed,
        ) { Search.lastPlayed = it }
        Group(
            "Length",
            listOf("any" to "Any", "short" to "Under 3 min", "mid" to "3 to 6 min", "long" to "Over 6 min"),
            Search.length,
        ) { Search.length = it }
        Group(
            "Added",
            listOf("any" to "Any time", "day" to "Today", "week" to "This week", "month" to "This month", "year" to "This year"),
            Search.added,
        ) { Search.added = it }
        Group(
            "Playlists",
            listOf("any" to "Any", "in" to "In a playlist", "out" to "Not in any playlist"),
            Search.inPlaylist,
        ) { Search.inPlaylist = it }

        SectionLabel("Only songs that", Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallChip("Need credits", Search.needsCredits) { Search.needsCredits = !Search.needsCredits }
            SmallChip("Have saved loops", Search.hasLoops) { Search.hasLoops = !Search.hasLoops }
            SmallChip("Have your own artwork", Search.customArt) { Search.customArt = !Search.customArt }
        }

        SectionLabel("You can also type", Modifier.padding(top = 10.dp))
        Body("artist:name   album:name   title:word   file:word   year:2019   year:2010-2019   year:>2015   -word (leave out)   \"exact words\"", 14.sp, color = Pal.Ink)
    }
}

@Composable
private fun SmallChip(label: String, on: Boolean, onClick: () -> Unit) {
    DButton(
        onClick,
        bg = if (on) Pal.GreenTint else Pal.White, fg = if (on) Pal.GreenInk else Pal.Ink,
        border = if (on) Pal.Green else Pal.Border, minHeight = 40.dp,
    ) { Cond(label, 15.sp) }
}
