package com.coreywarren.dashbuddy

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import kotlinx.coroutines.launch

/**
 * Home and Library share the first tab. Tapping that tab while on it flips between them; coming from
 * another tab returns to whichever it shows.
 */
object HomeNav {
    /** "home" or "library". */
    var mode by mutableStateOf("home")
    /** The last tab used while the app has been running. */
    var lastTab = Tab.Library
    fun flip() { mode = if (mode == "home") "library" else "home" }
}

/** One tile on Home: a song, an album or a playlist, with how much it's been played. */
sealed class HomeItem(val key: String, val title: String, val kind: String, val score: Double, val tracks: List<Track>) {
    class Song(val t: Track, score: Double) : HomeItem("s:" + t.uri, t.title, "Song", score, listOf(t))
    class Album(val albumKey: String, name: String, ts: List<Track>, score: Double) : HomeItem("a:$albumKey", name, "Album", score, ts)
    class List_(val p: Playlist, ts: List<Track>, score: Double) : HomeItem("p:" + p.id, p.name, "Playlist", score, ts)
}

private fun plays(t: Track) = (Stats.get(t.uri)?.plays ?: 0).toDouble()

/** Your most played songs, albums and playlists (up to [max]), mixed together. */
fun homeItems(max: Int = 12): List<HomeItem> {
    val tracks = Library.tracks
    if (tracks.isEmpty()) return emptyList()
    val songs = tracks.map { HomeItem.Song(it, plays(it)) }
    // Albums and playlists count their songs' plays, evened out so a long album doesn't always win.
    val albums = tracks.groupBy { it.albumKey }.filter { it.value.size > 1 }.map { (k, ts) ->
        HomeItem.Album(k, ts.first().shownAlbum, ts, ts.sumOf { plays(it) } / kotlin.math.sqrt(ts.size.toDouble()))
    }
    val lists = Playlists.list.map { p ->
        val ts = Playlists.tracksOf(p, tracks)
        HomeItem.List_(p, ts, if (ts.isEmpty()) 0.5 else ts.sumOf { plays(it) } / kotlin.math.sqrt(ts.size.toDouble()))
    }
    val ranked = (songs + albums + lists).filter { it.score > 0 }.sortedByDescending { it.score }
    // A song inside an album already shown doesn't need its own tile too.
    val shownAlbums = mutableSetOf<String>()
    val out = mutableListOf<HomeItem>()
    for (it in ranked) {
        if (out.size >= max) break
        if (it is HomeItem.Song && it.t.albumKey in shownAlbums) continue
        if (it is HomeItem.Album) shownAlbums += it.albumKey
        out += it
    }
    // A new library with few plays: fill up with the newest songs.
    if (out.size < max) tracks.sortedByDescending { it.modified }.forEach { t ->
        if (out.size < max && out.none { o -> o.key == "s:" + t.uri }) out += HomeItem.Song(t, 0.0)
    }
    return out
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(c: MediaController?) {
    val items = remember(Library.tracks, Playlists.list) { homeItems(12) }
    var menu by remember { mutableStateOf<HomeItem?>(null) }
    menu?.let { m ->
        ActionMenu(m.title, m.kind, onDismiss = { menu = null }, items = buildList {
            add(MenuItem("Play") { Library.play(c, m.tracks, 0); LibNav.goNow = true })
            add(MenuItem("Shuffle") { Library.play(c, m.tracks.shuffled(), 0); LibNav.goNow = true })
            add(MenuItem("Play next") { QueueOps.playNext(c, m.tracks) })
            when (m) {
                is HomeItem.Album -> add(MenuItem("Open the album") { HomeNav.mode = "library"; LibNav.showAlbum(m.albumKey) })
                is HomeItem.List_ -> add(MenuItem("Open the playlist") { HomeNav.mode = "library"; LibNav.showPlaylist(m.p.id) })
                is HomeItem.Song -> add(MenuItem("Show in your library") { HomeNav.mode = "library"; LibNav.showSong(m.t.uri) })
            }
        })
    }
    Column(Modifier.fillMaxSize().background(Pal.White)) {
        ScreenHeader("Home")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (items.isEmpty()) {
                Body("Your most played songs, albums and playlists show up here once you've listened to a few.", 16.sp, Modifier.padding(16.dp))
                return@Column
            }
            val pages = (items.size + 3) / 4
            val pager = rememberPagerState { pages }
            val scope = rememberCoroutineScope()
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cond("Most played", 22.sp, Modifier.weight(1f), color = Pal.Ink)
                if (pages > 1) DButton({ scope.launch { pager.animateScrollToPage((pager.currentPage + 1) % pages) } }, minHeight = 40.dp,
                    desc = "Next page") { Cond("${pager.currentPage + 1} of $pages  ›", 17.sp) }
            }
            // 2 × 2 per page; the next page peeks in on the right so it's clear there's more.
            HorizontalPager(
                pager, Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 52.dp), pageSpacing = 10.dp,
            ) { page ->
                val slice = items.drop(page * 4).take(4)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (row in 0 until 2) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (col in 0 until 2) {
                            val it = slice.getOrNull(row * 2 + col)
                            Box(Modifier.weight(1f).aspectRatio(1f)) {
                                if (it != null) HomeTile(it, onClick = {
                                    when (it) {
                                        is HomeItem.Song -> {
                                            // Play the song with the rest of its album after it.
                                            val album = Library.tracks.filter { t -> t.albumKey == it.t.albumKey }
                                            Library.play(c, album, album.indexOfFirst { t -> t.uri == it.t.uri }.coerceAtLeast(0))
                                        }
                                        is HomeItem.Album -> { HomeNav.mode = "library"; LibNav.showAlbum(it.albumKey) }
                                        is HomeItem.List_ -> { HomeNav.mode = "library"; LibNav.showPlaylist(it.p.id) }
                                    }
                                }, onLongClick = { menu = it })
                            }
                        }
                    }
                }
            }
            if (pages > 1) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center) {
                repeat(pages) { i ->
                    val on = i == pager.currentPage
                    Box(Modifier.padding(horizontal = 3.dp).height(7.dp).width(if (on) 26.dp else 7.dp).clip(RoundedCornerShape(4.dp))
                        .background(if (on) Pal.Ink else Pal.Border))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeTile(it: HomeItem, onClick: () -> Unit, onLongClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(
        Modifier.fillMaxSize().clip(shape).background(Pal.Card).combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        val w = maxWidth
        // Playlists show a 2 × 2 of their songs' covers; one with no songs asks for some.
        val covers = if (it is HomeItem.List_) it.tracks.distinctBy { t -> t.albumKey }.take(4) else emptyList()
        when {
            it is HomeItem.List_ && covers.isEmpty() -> Box(
                Modifier.fillMaxSize().border(2.dp, Pal.Border, shape), contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.AddPhotoAlternate, null, Modifier.size(30.dp), tint = Pal.Dim)
                    Body("Add songs", 13.sp)
                }
            }
            it is HomeItem.List_ && covers.size >= 4 -> Column {
                for (r in 0 until 2) Row { for (k in 0 until 2) Thumb(covers[r * 2 + k], w / 2) }
            }
            it is HomeItem.List_ -> Thumb(covers.first(), w)
            else -> Thumb(it.tracks.first(), w)
        }
        // Name along the bottom over a dark fade, kind in the corner.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))))
                .padding(start = 8.dp, end = 8.dp, top = 22.dp, bottom = 7.dp)
        ) { Cond(it.title, 17.sp, color = Color.White, maxLines = 2) }
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 6.dp, vertical = 2.dp)
        ) { Body(it.kind, 11.sp, color = Color.White, maxLines = 1) }
    }
}
