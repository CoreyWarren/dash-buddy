package com.coreywarren.dashbuddy

import androidx.compose.foundation.background

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size

import androidx.compose.material.icons.filled.Search

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DriveFolderUpload
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import kotlinx.coroutines.launch

@Suppress("DEPRECATION")
@Composable
fun LibraryScreen(c: MediaController?, onOpenNow: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            Library.setTree(ctx, uri)
            scope.launch { Library.scan(ctx, force = true) }
        }
    }
    LaunchedEffect(Library.treeUri) { Library.scan(ctx) }

    // Adding music: pick songs or a whole folder, then copy, move or link them.
    var showAdd by rememberSaveable { mutableStateOf(false) }
    val pickSongs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { Library.importFiles(ctx, uris, Library.addMode) }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch { Library.importFolder(ctx, uri, Library.addMode) }
    }

    var section by LibNav::section
    var sort by rememberSaveable { mutableStateOf("az") }
    var sortAlbums by rememberSaveable { mutableStateOf("az") }
    var sortArtists by rememberSaveable { mutableStateOf("az") }
    var tidyOpen by rememberSaveable { mutableStateOf(false) }
    var lastFix by remember { mutableStateOf<LastFix?>(null) }
    var needsOnly by rememberSaveable { mutableStateOf(false) }
    // The details editor opens over the whole app (see App), so it works from any screen.
    var editUri by Edit::uri
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var menuUri by rememberSaveable { mutableStateOf<String?>(null) }
    var openAlbum by LibNav::album
    var openArtist by LibNav::artist
    var openPlaylist by LibNav::playlist
    var albumMenu by rememberSaveable { mutableStateOf<String?>(null) }
    var artistMenu by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistMenu by rememberSaveable { mutableStateOf<String?>(null) }
    var newPlaylist by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Library.treeUri, Library.rawTracks) { Playlists.load(ctx) }

    val tracks = Library.tracks
    val albums = remember(tracks) { Library.albumsOf(tracks) }
    val artists = remember(tracks) { Library.artistsOf(tracks) }
    val songs = remember(tracks, sort, needsOnly) {
        val base = if (needsOnly) tracks.filter { Library.needsCredits(it) } else tracks
        when (sort) {
            "played" -> base.sortedWith(compareByDescending<Track> { Stats.get(it.uri)?.secs ?: 0L }.thenBy { it.title.lowercase() })
            "added" -> base.sortedByDescending { it.modified }
            "artist" -> base.sortedWith(compareBy<Track>({ it.shownArtist.lowercase() }, { it.title.lowercase() }))
            "recent" -> base.sortedWith(compareByDescending<Track> { Stats.get(it.uri)?.last ?: 0L }.thenBy { it.title.lowercase() })
            else -> base.sortedBy { it.title.lowercase() }
        }
    }
    fun plays(l: List<Track>) = l.sumOf { Stats.get(it.uri)?.plays ?: 0 }
    fun listened(l: List<Track>) = l.sumOf { Stats.get(it.uri)?.secs ?: 0L }
    fun lastPlayed(l: List<Track>) = l.maxOfOrNull { Stats.get(it.uri)?.last ?: 0L } ?: 0L
    val sortedAlbums = remember(albums, sortAlbums) {
        when (sortAlbums) {
            "artist" -> albums
            "added" -> albums.sortedByDescending { a -> a.tracks.maxOf { it.modified } }
            "played" -> albums.sortedWith(compareByDescending<Album> { plays(it.tracks) }.thenBy { it.title.lowercase() })
            "recent" -> albums.sortedByDescending { lastPlayed(it.tracks) }
            else -> albums.sortedBy { it.title.lowercase() }
        }
    }
    val sortedArtists = remember(artists, sortArtists) {
        when (sortArtists) {
            "count" -> artists.sortedByDescending { it.second.size }
            "played" -> artists.sortedWith(compareByDescending<Pair<String, List<Track>>> { plays(it.second) }.thenBy { it.first.lowercase() })
            "time" -> artists.sortedByDescending { listened(it.second) }
            "recent" -> artists.sortedByDescending { lastPlayed(it.second) }
            else -> artists
        }
    }
    val needCount = remember(tracks) { tracks.count { Library.needsCredits(it) } }
    val rawTitles = remember(Library.rawTracks) { Library.rawTracks.associate { it.uri to it.title } }
    val suggestions = remember(tracks, Library.ignoredNames) { Smart.suggestions(tracks, rawTitles, Library.ignoredNames) }

    BackHandler(enabled = openAlbum != null || openArtist != null || openPlaylist != null || openName != null) {
        when {
            openName != null -> openName = null
            openAlbum != null -> openAlbum = null
            openPlaylist != null -> openPlaylist = null
            else -> openArtist = null
        }
    }

    // Tapping the Library tab while on Library: back to how it looks when the app starts.
    LaunchedEffect(LibNav.topTick) {
        if (LibNav.topTick == 0) return@LaunchedEffect
        showSettings = false; editUri = null; menuUri = null; Search.open = false
        openAlbum = null; openArtist = null; openPlaylist = null; openName = null
        section = "songs"
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(onClose = { showSettings = false }, onChangeFolder = { pick.launch(null) })
        return
    }


    // Search takes over the Library while it's open, and keeps its words and filters when closed.
    if (Search.open) {
        SearchScreen(c, onOpenNow, onFixCredits = { editUri = it })
        return
    }

    // Long-press menus.
    menuUri?.let { u ->
        tracks.firstOrNull { it.uri == u }?.let { t ->
            SongMenu(t, c, onDismiss = { menuUri = null }, onFixCredits = { editUri = t.uri })
        }
    }
    albumMenu?.let { k -> albums.firstOrNull { it.key == k }?.let { al ->
        AlbumMenu(al, c, onDismiss = { albumMenu = null }, onOpenNow = onOpenNow, showOpen = openAlbum != k)
    } }
    artistMenu?.let { n -> artists.firstOrNull { it.first == n }?.let { (name, list) ->
        ArtistMenu(name, list, c, onDismiss = { artistMenu = null }, onOpenNow = onOpenNow, showOpen = openArtist != n || openAlbum != null)
    } }
    playlistMenu?.let { id -> Playlists.list.firstOrNull { it.id == id }?.let { p ->
        PlaylistMenu(p, c, onDismiss = { playlistMenu = null }, onOpenNow = onOpenNow)
    } }
    if (newPlaylist) NameDialog("New playlist", "", "Create", onDismiss = { newPlaylist = false }) { n ->
        newPlaylist = false
        scope.launch { Playlists.create(ctx, n, emptyList())?.let { openPlaylist = it.id } }
    }

    val playlistOpen = openPlaylist?.let { id -> Playlists.list.firstOrNull { it.id == id } }
    val inDetail = openAlbum != null || openArtist != null || playlistOpen != null
    // Remembers the scroll position of each list and each album or artist page separately.
    val views = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = when {
                openAlbum != null -> "Album"
                playlistOpen != null -> "Playlist"
                openArtist != null -> "Artist"
                else -> "Library"
            },
            left = {
                if (inDetail) IconBtn(Icons.Filled.ArrowBack, "Back") {
                    when {
                        openAlbum != null -> openAlbum = null
                        openPlaylist != null -> openPlaylist = null
                        else -> openArtist = null
                    }
                }
            },
            right = {
                if (Library.treeUri != null) IconBtn(Icons.Filled.Search, "Search") { Search.open = true }
                if (Library.treeUri != null && !inDetail) {
                    IconBtn(Icons.Filled.Add, "Add music") { showAdd = !showAdd }
                }
                if (Library.treeUri != null) {
                    IconBtn(Icons.Filled.Refresh, "Rescan music folder") { scope.launch { Library.scan(ctx, force = true) } }
                    IconBtn(Icons.Filled.Settings, "Settings") { showSettings = true }
                }
            },
        )

        if (Library.treeUri == null) {
            Column(Modifier.padding(16.dp)) {
                Panel(Pal.Blue) {
                    Cond("Choose your music folder", 24.sp, color = Pal.Ink)
                    Spacer(Modifier.height(6.dp))
                    Body("Pick the folder that holds your music, such as Music. Dash Buddy reads the songs and their tags from it. Nothing leaves your phone.", 16.sp)
                    Spacer(Modifier.height(12.dp))
                    DButton({ pick.launch(null) }, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                        Ic(Icons.Filled.CreateNewFolder, 24.dp)
                        Cond("Choose folder", 20.sp)
                    }
                }
            }
            return@Column
        }

        val album = openAlbum?.let { k -> albums.firstOrNull { it.key == k } }
        val artist = openArtist?.let { n -> artists.firstOrNull { it.first == n } }

        when {
            album != null -> views.SaveableStateProvider("album:${album.key}") {
                AlbumDetail(album, c, onOpenNow, onMenu = { menuUri = it }, onAlbumMenu = { albumMenu = album.key }, onArtist = { openAlbum = null; openArtist = album.artist })
            }
            playlistOpen != null -> views.SaveableStateProvider("playlist:${playlistOpen.id}") {
                PlaylistDetail(playlistOpen, c, onOpenNow, onFixCredits = { editUri = it })
            }
            artist != null -> views.SaveableStateProvider("artist:${artist.first}") {
                val artistAlbums = remember(artist) { Library.albumsOf(artist.second) }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item {
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.pointerInput(artist.first) { detectTapGestures(onLongPress = { artistMenu = artist.first }) }) {
                            Cond(artist.first, 30.sp, color = Pal.Ink, maxLines = 2)
                        }
                        Body("${artistAlbums.size} albums · ${artist.second.size} songs", 15.sp)
                        Spacer(Modifier.height(10.dp))
                        PlayShuffleRow(
                            onPlay = { Library.play(c, artistAlbums.flatMap { it.tracks }, 0); onOpenNow() },
                            onShuffle = { val l = artistAlbums.flatMap { it.tracks }; Library.play(c, l, l.indices.random(), shuffle = true); onOpenNow() },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    items(artistAlbums, key = { it.key }) { al ->
                        StripeRow(Pal.Blue, al.title, listOfNotNull(al.year.ifBlank { null }, "${al.tracks.size} tracks").joinToString(" · "), { openAlbum = al.key }, onLongClick = { albumMenu = al.key }, leading = { Thumb(al.tracks.first()) })
                    }
                }
            }
            else -> {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTab("Songs", section == "songs", Pal.Ink, Pal.Card, Pal.Ink, Modifier.weight(1f)) { section = "songs" }
                        SectionTab("Albums", section == "albums", Pal.Blue, Pal.BlueTint, Pal.BlueInk, Modifier.weight(1f)) { section = "albums" }
                        SectionTab("Artists", section == "artists", Pal.Green, Pal.GreenTint, Pal.GreenInk, Modifier.weight(1f)) { section = "artists" }
                        SectionTab("Lists", section == "playlists", Pal.Violet, Pal.VioletTint, Pal.VioletInk, Modifier.weight(1f)) { section = "playlists" }
                    }
                    val emptyLib = tracks.isEmpty() && !Library.scanning
                    views.SaveableStateProvider("list:$section") {
                    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                    // Tapping Library again scrolls back to the top.
                    LaunchedEffect(LibNav.topTick) { if (LibNav.topTick > 0) listState.animateScrollToItem(0) }
                    // Jump to a song (from a finished download, for example) and highlight it briefly.
                    val focus = LibNav.focusSong
                    LaunchedEffect(focus, songs, section) {
                        if (focus == null || section != "songs") return@LaunchedEffect
                        val idx = songs.indexOfFirst { it.uri == focus }
                        if (idx < 0) {
                            if (needsOnly) needsOnly = false
                            return@LaunchedEffect
                        }
                        val before = 1 + (if (showAdd || emptyLib) 1 else 0) + (if (needCount > 0 || suggestions.isNotEmpty()) 1 else 0)
                        listState.animateScrollToItem((before + idx - 1).coerceAtLeast(0))
                        kotlinx.coroutines.delay(3000)
                        if (LibNav.focusSong == focus) LibNav.focusSong = null
                    }
                    LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        item {
                            Spacer(Modifier.height(10.dp))
                            // Sorting for whichever list is showing.
                            val options = if (section == "playlists") emptyList() else when (section) {
                                "albums" -> listOf("az" to "A–Z", "artist" to "By artist", "played" to "Most played", "recent" to "Last played", "added" to "Newest")
                                "artists" -> listOf("az" to "A–Z", "played" to "Most played", "time" to "Most listened", "recent" to "Last played", "count" to "Most songs")
                                else -> listOf("az" to "A–Z", "artist" to "By artist", "played" to "Most played", "recent" to "Last played", "added" to "Newest")
                            }
                            val current = when (section) { "albums" -> sortAlbums; "artists" -> sortArtists; else -> sort }
                            if (options.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                options.forEach { (k, label) ->
                                    Chip(label, current == k) {
                                        when (section) { "albums" -> sortAlbums = k; "artists" -> sortArtists = k; else -> sort = k }
                                    }
                                }
                            }
                            Body(
                                Library.folderName().let { if (it.isNotBlank()) "$it · " else "" } + Library.status +
                                    if (Library.importing) " · ${Library.importStatus}" else "",
                                13.sp, Modifier.padding(top = 6.dp, bottom = 6.dp), maxLines = 1,
                            )
                            lastFix?.let { f ->
                                Panel(Pal.Violet) {
                                    Body(f.text, 15.sp, color = Pal.Ink, maxLines = 2)
                                    Spacer(Modifier.height(8.dp))
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        DButton({
                                            if (f.asAlbum) {
                                                albums.firstOrNull { it.title == f.name }?.let { openAlbum = it.key }
                                            } else openArtist = f.name
                                            lastFix = null
                                        }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Show", 17.sp) }
                                        DButton({
                                            Credits.undoLast(); Library.refreshCredits(); Library.unignoreName(ctx, f.name); lastFix = null
                                        }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Undo", 17.sp) }
                                        DButton({ lastFix = null }, Modifier.weight(1f), minHeight = 44.dp) { Cond("OK", 17.sp) }
                                    }
                                }
                            }
                        }
                        if (showAdd || emptyLib) item {
                            AddMusicPanel(
                                onSongs = { pickSongs.launch(arrayOf("audio/*", "application/ogg", "application/octet-stream")) },
                                onFolder = { pickFolder.launch(null) },
                                onClose = if (emptyLib) null else ({ showAdd = false }),
                            )
                        }
                        when (section) {
                            "albums" -> items(sortedAlbums, key = { it.key }) { al ->
                                StripeRow(Pal.Blue, al.title, "${al.artist} · ${al.tracks.size} tracks", { openAlbum = al.key }, onLongClick = { albumMenu = al.key }, leading = { Thumb(al.tracks.first()) })
                            }
                            "artists" -> items(sortedArtists, key = { it.first }) { (name, list) ->
                                val extra = when (sortArtists) {
                                    "played" -> plays(list).let { if (it == 1) " · 1 play" else " · $it plays" }
                                    "time" -> " · " + minutesText(listened(list))
                                    else -> ""
                                }
                                StripeRow(Pal.Green, name, "${list.size} songs$extra", { openArtist = name }, onLongClick = { artistMenu = name }, afterText = { ArtistCovers(list) })
                            }
                            "playlists" -> {
                                item {
                                    DButton({ newPlaylist = true }, Modifier.fillMaxWidth().padding(bottom = 10.dp), bg = Pal.White, fg = Pal.VioletInk, border = Pal.Violet) {
                                        Ic(Icons.Filled.PlaylistAdd, 24.dp); Cond("New playlist", 19.sp)
                                    }
                                }
                                items(Playlists.list, key = { it.id }) { p ->
                                    StripeRow(Pal.Violet, p.name, "${p.entries.size} songs", { openPlaylist = p.id }, onLongClick = { playlistMenu = p.id })
                                }
                            }
                            else -> {
                                if (needCount > 0 || suggestions.isNotEmpty()) item {
                                    TidyUp(
                                        open = tidyOpen, onToggle = { tidyOpen = !tidyOpen },
                                        needsOnly = needsOnly, needCount = needCount, onNeeds = { needsOnly = !needsOnly },
                                        onFixNext = { songs.firstOrNull { Library.needsCredits(it) }?.uri?.let { editUri = it } },
                                        suggestions = suggestions, openName = openName, onOpenName = { openName = if (openName == it) null else it },
                                        onIgnore = { Library.ignoreName(ctx, it); openName = null },
                                        onPlayGroup = { uris -> val l = tracks.filter { it.uri in uris }; Library.play(c, l, 0); onOpenNow() },
                                        onApplied = { name, asAlbum, text ->
                                            Library.ignoreName(ctx, name); openName = null
                                            lastFix = LastFix(name, asAlbum, text)
                                        },
                                    )
                                }
                                itemsIndexed(songs, key = { _, t -> t.uri }) { i, t ->
                                    val st = Stats.get(t.uri)
                                    val sub = buildString {
                                        if (sort == "played" && st != null && st.secs > 0) {
                                            append(if (st.plays == 1) "1 play" else "${st.plays} plays")
                                            append(" · ${minutesText(st.secs)} · ")
                                        }
                                        append(if (Library.needsCredits(t)) "No artist yet" else t.shownArtist)
                                        if (t.album.isNotBlank()) append(" · ${t.album}")
                                    }
                                    StripeRow(
                                        if (focus == t.uri) Pal.Blue else if (Library.needsCredits(t)) Pal.Amber else Pal.Border, t.title, sub,
                                        tint = if (focus == t.uri) Pal.BlueTint else Pal.White,
                                        onClick = { Library.play(c, songs, i); onOpenNow() },
                                        onLongClick = { menuUri = t.uri },
                                        leading = { Thumb(t) },
                                    )
                                }
                            }
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                    }
                }
            }
        }
    }
}

/** A bulk credit change from a noticed name, so it can be shown or undone. */
private data class LastFix(val name: String, val asAlbum: Boolean, val text: String)

@Composable
private fun SectionTab(label: String, selected: Boolean, edge: Color, tint: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    DButton(
        onClick, modifier,
        bg = if (selected) tint else Pal.White,
        fg = if (selected) ink else Pal.Dim,
        border = if (selected) edge else Pal.Line,
        minHeight = 52.dp,
    ) { Cond(label, 19.sp) }
}

@Composable
private fun PlayShuffleRow(onPlay: () -> Unit, onShuffle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DButton(onPlay, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
            Ic(Icons.Filled.PlayArrow, 26.dp); Cond("Play", 20.sp)
        }
        DButton(onShuffle, Modifier.weight(1f)) {
            Ic(Icons.Filled.Shuffle, 24.dp); Cond("Shuffle", 20.sp)
        }
    }
}

@Composable
private fun AlbumDetail(al: Album, c: MediaController?, onOpenNow: () -> Unit, onMenu: (String) -> Unit, onAlbumMenu: () -> Unit, onArtist: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            // Hold the cover or the name for the album menu; tap the artist to go to them.
            Column(Modifier.pointerInput(al.key) { detectTapGestures(onLongPress = { onAlbumMenu() }) }) {
                Thumb(al.tracks.first(), 160.dp)
                Spacer(Modifier.height(10.dp))
                Cond(al.title, 30.sp, color = Pal.Ink, maxLines = 2)
            }
            Box(Modifier.pointerInput(al.key) { detectTapGestures(onTap = { if (al.artist != "Unknown artist") onArtist() }, onLongPress = { onAlbumMenu() }) }) {
                Body(al.artist, 18.sp, maxLines = 1, color = Pal.Blue)
            }
            Body(listOfNotNull(al.year.ifBlank { null }, "${al.tracks.size} tracks").joinToString(" · "), 15.sp, color = Pal.Blue)
            Spacer(Modifier.height(10.dp))
            PlayShuffleRow(
                onPlay = { Library.play(c, al.tracks, 0); onOpenNow() },
                onShuffle = { Library.play(c, al.tracks, al.tracks.indices.random(), shuffle = true); onOpenNow() },
            )
            Spacer(Modifier.height(12.dp))
        }
        itemsIndexed(al.tracks, key = { _, t -> t.uri }) { i, t ->
            StripeRow(
                Pal.Blue,
                (if (t.trackNo > 0) "${t.trackNo}. " else "") + t.title,
                listOfNotNull(if (t.shownArtist != al.artist) t.shownArtist else null, if (t.durationMs > 0) fmt(t.durationMs) else null).joinToString(" · "),
                { Library.play(c, al.tracks, i); onOpenNow() },
                onLongClick = { onMenu(t.uri) },
                leading = { Thumb(t, 48.dp) },
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}


@Composable
private fun AddMusicPanel(onSongs: () -> Unit, onFolder: () -> Unit, onClose: (() -> Unit)?) {
    val ctx = LocalContext.current
    Panel(Pal.Green) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Cond("Add music", 24.sp, Modifier.weight(1f), color = Pal.GreenInk)
            if (onClose != null) IconBtn(Icons.Filled.Close, "Close", onClick = onClose)
        }
        SectionLabel("How to add them")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AddMode.entries.forEach { m ->
                Chip(m.label, Library.addMode == m, Modifier.weight(1f)) { Library.setAddMode(ctx, m) }
            }
        }
        Body(Library.addMode.help, 14.sp, Modifier.padding(top = 6.dp, bottom = 10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DButton(
                { if (!Library.importing) onSongs() }, Modifier.weight(1f),
                bg = Pal.Ink, fg = Pal.White, border = Pal.Ink,
            ) { Ic(Icons.Filled.AudioFile, 22.dp); Cond("Pick songs", 19.sp) }
            DButton({ if (!Library.importing) onFolder() }, Modifier.weight(1f)) {
                Ic(Icons.Filled.DriveFolderUpload, 22.dp); Cond("Pick a folder", 19.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        DButton({ YtImport.view = null; YtImport.open = true }, Modifier.fillMaxWidth(), bg = Pal.White, fg = Pal.RedInk, border = Pal.Red) {
            Ic(Icons.Filled.SmartDisplay, 22.dp); Cond("From YouTube or YouTube Music", 19.sp)
        }
        if (Library.importStatus.isNotBlank()) {
            Body(Library.importStatus, 15.sp, Modifier.padding(top = 10.dp), color = Pal.Ink)
        }
    }
}

private fun minutesText(secs: Long): String = when {
    secs < 60 -> "under a minute"
    secs < 3600 -> "${secs / 60} min"
    else -> "${secs / 3600} h ${(secs % 3600) / 60} min"
}

/** Tidy up (collapsed by default): songs without an artist, and names noticed in titles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TidyUp(
    open: Boolean,
    onToggle: () -> Unit,
    needsOnly: Boolean,
    needCount: Int,
    onNeeds: () -> Unit,
    onFixNext: () -> Unit,
    suggestions: List<Suggestion>,
    openName: String?,
    onOpenName: (String) -> Unit,
    onIgnore: (String) -> Unit,
    onPlayGroup: (List<String>) -> Unit,
    onApplied: (name: String, asAlbum: Boolean, text: String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        val parts = listOfNotNull(
            if (needCount > 0) "$needCount without artist" else null,
            if (suggestions.isNotEmpty()) "${suggestions.size} names" else null,
        )
        DButton(
            onToggle, Modifier.fillMaxWidth(),
            bg = if (open) Pal.Card else Pal.White, border = if (open) Pal.Border else Pal.Line, minHeight = 44.dp,
        ) {
            Ic(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, 22.dp)
            Cond("Tidy up · " + parts.joinToString(" · "), 17.sp)
        }
        if (!open) return@Column
        if (needCount > 0) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DButton(
                    onNeeds, Modifier.weight(1f),
                    bg = if (needsOnly) Pal.Amber else Pal.White, fg = if (needsOnly) Pal.White else Pal.Ink,
                    border = Pal.Amber, minHeight = 48.dp,
                ) { Cond(if (needsOnly) "Showing $needCount" else "Show only these", 17.sp) }
                DButton(onFixNext, Modifier.weight(1f), minHeight = 48.dp) {
                    Ic(Icons.Filled.Edit, 20.dp); Cond("Fix the next one", 17.sp)
                }
            }
        }
        if (suggestions.isNotEmpty()) {
            SectionLabel("Names in your titles")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                suggestions.forEach { sg ->
                    val on = openName == sg.name
                    DButton(
                        { onOpenName(sg.name) },
                        bg = if (on) Pal.Violet else Pal.White, fg = if (on) Pal.White else Pal.VioletInk,
                        border = Pal.Violet, minHeight = 44.dp,
                    ) { Cond("${sg.name} · ${sg.uris.size}", 17.sp) }
                }
            }
            val sg = suggestions.firstOrNull { it.name == openName }
            if (sg != null) {
                Spacer(Modifier.height(10.dp))
                SuggestionPanel(sg, onIgnore = { onIgnore(sg.name) }, onPlay = { onPlayGroup(sg.uris) }, onApplied = onApplied)
            }
        }
    }
}

@Composable
private fun SuggestionPanel(
    sg: Suggestion,
    onIgnore: () -> Unit,
    onPlay: () -> Unit,
    onApplied: (name: String, asAlbum: Boolean, text: String) -> Unit,
) {
    val byUri = Library.tracks.associateBy { it.uri }
    val songs = sg.uris.mapNotNull { byUri[it] }
    Panel(Pal.Violet) {
        Cond("${sg.name} · ${songs.size} songs", 21.sp, color = Pal.VioletInk, maxLines = 2)
        Spacer(Modifier.height(6.dp))
        songs.take(5).forEach { Body("• ${it.title}", 14.sp, maxLines = 1, color = Pal.Ink) }
        if (songs.size > 5) Body("and ${songs.size - 5} more", 14.sp)
        Spacer(Modifier.height(10.dp))
        val without = songs.filter { Library.needsCredits(it) }
        if (without.isNotEmpty()) {
            DButton({
                Credits.setMany(without.associate { t ->
                    val raw = Library.rawOf(t.uri) ?: t
                    val newTitle = Smart.removePhrase(t.title, sg.name).ifBlank { t.title }
                    t.uri to Credit(newTitle, sg.name, raw.album)
                })
                Library.refreshCredits()
                onApplied(sg.name, false, "${sg.name} is now the artist of ${without.size} songs.")
            }, Modifier.fillMaxWidth(), bg = Pal.Violet, fg = Pal.White, border = Pal.Violet) {
                Cond("Set as artist (${without.size} songs)", 18.sp)
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton({
                Credits.setMany(songs.associate { t ->
                    val artist = if (Library.needsCredits(t)) "" else t.shownArtist
                    t.uri to Credit(t.title, artist, sg.name)
                })
                Library.refreshCredits()
                onApplied(sg.name, true, "Grouped ${songs.size} songs into the album ${sg.name}.")
            }, Modifier.weight(1f)) { Cond("Group as an album", 17.sp) }
            DButton(onPlay, Modifier.weight(1f)) { Ic(Icons.Filled.PlayArrow, 22.dp); Cond("Play these", 17.sp) }
        }
        Spacer(Modifier.height(8.dp))
        DButton(onIgnore, Modifier.fillMaxWidth(), minHeight = 48.dp) { Cond("Not a name, hide it", 17.sp) }
    }
}

@Composable
private fun SettingsScreen(onClose: () -> Unit, onChangeFolder: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Settings", left = { IconBtn(Icons.Filled.ArrowBack, "Back", onClick = onClose) })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Spacer(Modifier.height(12.dp))
                Panel(Pal.Blue) {
                    Cond("Music folder", 21.sp, color = Pal.Ink)
                    Body(Library.folderName().ifBlank { "Not chosen yet" }, 16.sp, Modifier.padding(vertical = 6.dp), color = Pal.Ink)
                    DButton(onChangeFolder, Modifier.fillMaxWidth(), minHeight = 48.dp) {
                        Ic(Icons.Filled.FolderOpen, 22.dp); Cond("Choose a different folder", 18.sp)
                    }
                }
                Panel(Pal.Ink) {
                    Cond("Artwork corners", 21.sp, color = Pal.Ink)
                    Body("Slight rounding keeps details in the corners of your covers.", 14.sp, Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Square", 1 to "Slight", 2 to "Round").forEach { (v, label) ->
                            Chip(label, Hub.artCorners == v, Modifier.weight(1f)) { Hub.artCorners = v; Hub.save(ctx) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Library.tracks.take(4).forEach { Thumb(it, 64.dp) }
                    }
                }
                Panel(Pal.Red) {
                    Cond("YouTube Music lookups open in", 21.sp, color = Pal.Ink)
                    Body("Go to album, More by this artist and Search this song.", 14.sp, Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Dash Buddy", 1 to "YT Music", 2 to "Browser").forEach { (v, label) ->
                            Chip(label, Hub.albumTarget == v, Modifier.weight(1f)) { Hub.albumTarget = v; Hub.save(ctx) }
                        }
                    }
                }
                Panel(Hub.barColorValue()) {
                    Cond("Mini player progress colour", 21.sp, color = Pal.Ink)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Blue", 1 to "Red", 2 to "Black", 3 to "Green").forEach { (v, label) ->
                            Chip(label, Hub.barColor == v, Modifier.weight(1f)) { Hub.barColor = v; Hub.save(ctx) }
                        }
                    }
                }
                Panel(Pal.Green) {
                    Cond("Seek bar", 21.sp, color = Pal.Ink)
                    Spacer(Modifier.height(6.dp))
                    Chip("Vibrate on speed change", Hub.vibrate, Modifier.fillMaxWidth()) { Hub.vibrate = !Hub.vibrate; Hub.save(ctx) }
                }
                ThemeSettings()
                // Debug log: record 10 seconds of everything, then copy or share it.
                run {
                    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                    var copied by remember { mutableStateOf("") }
                    Panel(Pal.Amber) {
                        Cond("Debug log", 21.sp, color = Pal.Ink)
                        Spacer(Modifier.height(6.dp))
                        if (DebugLog.recording) {
                            DButton({}, Modifier.fillMaxWidth(), bg = Pal.Red, fg = Pal.White, border = Pal.Red) {
                                Cond("Recording… ${DebugLog.secondsLeft} s · go try to play", 18.sp)
                            }
                        } else {
                            DButton({ copied = ""; DebugLog.record(ctx) }, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                                Cond("Record 10 seconds", 19.sp)
                            }
                        }
                        val report = DebugLog.report
                        if (report.isNotBlank() && !DebugLog.recording) {
                            Body("Done · ${report.lines().size} lines saved", 15.sp, Modifier.padding(top = 8.dp), color = Pal.GreenInk)
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(report)); copied = "Copied" }, Modifier.weight(1f), minHeight = 44.dp) {
                                    Cond(copied.ifBlank { "Copy log" }, 17.sp)
                                }
                                DButton({ DebugLog.share(ctx, report) }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Share", 17.sp) }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        DButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(DebugLog.recent(ctx))); copied = "Copied recent" }, Modifier.fillMaxWidth(), minHeight = 44.dp) {
                            Cond("Copy recent log without recording", 17.sp)
                        }
                    }
                }
                // Last crash, if any, so it can be sent for fixing.
                val crashFile = java.io.File(ctx.filesDir, "crash.txt")
                var crash by remember { mutableStateOf(if (crashFile.exists()) crashFile.readText() else "") }
                if (crash.isNotBlank()) {
                    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                    Panel(Pal.Red) {
                        Cond("Last crash report", 21.sp, color = Pal.RedInk)
                        Body(crash.lines().take(6).joinToString("\n"), 12.sp, Modifier.padding(vertical = 6.dp), color = Pal.Ink)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(crash)) }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Copy report", 17.sp) }
                            DButton({ crashFile.delete(); crash = "" }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Clear", 17.sp) }
                        }
                    }
                }
                Body("Dash Buddy $version", 13.sp, Modifier.padding(top = 8.dp, bottom = 24.dp))
            }
        }
    }
}


/** Settings for Now Playing's cover-art colours. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ThemeSettings() {
    val ctx = LocalContext.current
    fun save() = Hub.save(ctx)
    Panel(Pal.Violet) {
        Cond("Now Playing look", 21.sp, color = Pal.Ink)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Flat", Hub.npStyle == 0, Modifier.weight(1f)) { Hub.npStyle = 0; save() }
            Chip("Glass", Hub.npStyle == 1, Modifier.weight(1f)) { Hub.npStyle = 1; save() }
        }
        if (Hub.npStyle == 1) GlassControls { save() }
        Spacer(Modifier.height(12.dp))
        Cond("Now Playing colours", 21.sp, color = Pal.Ink)
        Spacer(Modifier.height(6.dp))
        Chip("Colour Now Playing from the cover art", Hub.coverTheme, Modifier.fillMaxWidth()) { Hub.coverTheme = !Hub.coverTheme; save() }
        if (Hub.coverTheme) {
            SectionLabel("Colour these", Modifier.padding(top = 10.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Play button", Hub.themePlay) { Hub.themePlay = !Hub.themePlay; save() }
                Chip("Other buttons", Hub.themeButtons) { Hub.themeButtons = !Hub.themeButtons; save() }
                Chip("Seek bar", Hub.themeSeek) { Hub.themeSeek = !Hub.themeSeek; save() }
            }

            Body("Strength: 200% shows the cover's own colours; above that gets brighter, towards white.", 14.sp, Modifier.padding(top = 10.dp))
            SectionLabel("Play button", Modifier.padding(top = 8.dp))
            NumberControl("Strength", Hub.playStrength, 0, 800, 5, "%") { Hub.playStrength = it; save() }
            SectionLabel("Other buttons", Modifier.padding(top = 8.dp))
            NumberControl("Strength", Hub.themeStrength, 0, 800, 5, "%") { Hub.themeStrength = it; save() }
            SectionLabel("Seek bar", Modifier.padding(top = 8.dp))
            NumberControl("Strength", Hub.seekStrength, 0, 800, 5, "%") { Hub.seekStrength = it; save() }

            SectionLabel("Pattern", Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "Calm", 1 to "Medium", 2 to "Busy").forEach { (v, label) ->
                    Chip(label, Hub.themeDetail == v, Modifier.weight(1f)) { Hub.themeDetail = v; save() }
                }
            }

            SectionLabel("Movement", Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "Still", 1 to "Slow", 2 to "Normal", 3 to "Fast").forEach { (v, label) ->
                    Chip(label, Hub.themeSpeed == v, Modifier.weight(1f)) { Hub.themeSpeed = v; save() }
                }
            }

            SectionLabel("Pulse with the music", Modifier.padding(top = 10.dp))
            NumberControl("Extra strength on beats (0 = off)", Hub.themeLoudBoost, 0, 500, 5, "%") { Hub.themeLoudBoost = it; save() }
            if (Hub.themeLoudBoost > 0) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Follow the beat", Hub.pulseMode == 0, Modifier.weight(1f)) { Hub.pulseMode = 0; save() }
                    Chip("Follow loudness", Hub.pulseMode == 1, Modifier.weight(1f)) { Hub.pulseMode = 1; save() }
                }
                if (Hub.pulseMode == 0) {
                    // What the beat tracker hears right now.
                    var readout by remember { mutableStateOf("") }
                    LaunchedEffect(Unit) {
                        while (true) {
                            val b = Rhythm.bpm; val c = Rhythm.confidence
                            readout = when {
                                b > 0f && c > 0.35f -> "Hearing: about ${b.toInt()} BPM, steady beat"
                                b > 0f -> "Hearing: maybe ${b.toInt()} BPM, loose rhythm, following the music's activity"
                                else -> "Play a song to see what it hears"
                            }
                            kotlinx.coroutines.delay(500)
                        }
                    }
                    Body(readout, 14.sp, Modifier.padding(top = 6.dp), color = Pal.Ink)
                }
            }

            SectionLabel("Extras", Modifier.padding(top = 10.dp))
            Chip("Icons only on Shuffle, Repeat, Queue, Playlist", Hub.hideButtonLabels, Modifier.fillMaxWidth()) { Hub.hideButtonLabels = !Hub.hideButtonLabels; save() }
            Spacer(Modifier.height(8.dp))
            Chip("Opposite colours while a button is held", Hub.themeInvertPress, Modifier.fillMaxWidth()) { Hub.themeInvertPress = !Hub.themeInvertPress; save() }
            Spacer(Modifier.height(8.dp))
            Chip("Shadow under the play and pause symbol", Hub.playShadow, Modifier.fillMaxWidth()) { Hub.playShadow = !Hub.playShadow; save() }
            Spacer(Modifier.height(8.dp))
            var cleared by remember { mutableStateOf(false) }
            DButton({ ThemeStore.clearAll(); cleared = true }, Modifier.fillMaxWidth(), minHeight = 48.dp) {
                Cond(if (cleared) "Done · colours re-picked as songs play" else "Re-pick colours for all songs (${ThemeStore.count} saved)", 17.sp)
            }
        }
    }
}

@Composable
private fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        DButton(onMinus, Modifier.weight(1f), minHeight = 48.dp) { Cond("−", 24.sp) }
        Cond(value, 22.sp, Modifier.weight(1.2f), color = Pal.Ink, align = androidx.compose.ui.text.style.TextAlign.Center)
        DButton(onPlus, Modifier.weight(1f), minHeight = 48.dp) { Cond("+", 24.sp) }
    }
}


/** Every adjustable part of the Glass look. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun GlassControls(save: () -> Unit) {
    @Composable
    fun Line(label: String, key: String, unit: String) {
        val spec = GlassSettings.spec[key]!!
        NumberControl(label, GlassSettings[key], spec[1], spec[2], spec[3], unit.trim()) { GlassSettings.set(key, it); save() }
    }
    /** A colour setting: chips for the [options] (indexes into COLOUR_NAMES); Custom adds a hue slider. */
    @Composable
    fun Colours(label: String, key: String, hueKey: String, options: List<Int>, defaultName: String = "Default") {
        Body(label, 15.sp, Modifier.padding(top = 4.dp), color = Pal.Ink)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { i ->
                Chip(if (i == 0) defaultName else COLOUR_NAMES[i], GlassSettings[key] == i) { GlassSettings.set(key, i); save() }
            }
        }
        if (GlassSettings[key] == COLOUR_CUSTOM) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(pickColour(COLOUR_CUSTOM, GlassSettings[hueKey], null)!!))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) { Line("Custom colour (hue)", hueKey, "°") }
        }
    }
    val solid = listOf(2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
    Spacer(Modifier.height(8.dp))
    SectionLabel("Background")
    Line("Blur", "bgBlur", " dp")
    Line("Cover showing", "bgCover", "%")
    Line("Haze", "bgHaze", "%")
    Line("Colour pattern", "bgPattern", "%")
    Body("Pattern blend: how the pattern mixes with the cover", 15.sp, Modifier.padding(top = 4.dp), color = Pal.Ink)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FIELD_BLEND_NAMES.forEachIndexed { i, name ->
            Chip(name, GlassSettings["fieldBlend"] == i) { GlassSettings.set("fieldBlend", i); save() }
        }
    }
    Line("Pattern size", "fieldScale", "%")
    Line("Colour balance (100 = true to the cover, 0 = equal)", "fieldBalance", "%")
    Line("Cover brightness", "bgBright", "%")
    Line("Cover colour strength", "bgSat", "%")

    SectionLabel("Whole page", Modifier.padding(top = 8.dp))
    Line("Frost (extra blur over the page)", "pageFrost", " dp")
    Line("Tint", "pageTint", "%")
    Colours("Tint colour", "pageTintColor", "pageTintHue", listOf(0) + solid, "Glass")
    Body("Status bar icons (time, battery)", 15.sp, Modifier.padding(top = 4.dp), color = Pal.Ink)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to "Auto", 1 to "White", 2 to "Black").forEach { (v, label) ->
            Chip(label, GlassSettings["statusIcons"] == v, Modifier.weight(1f)) { GlassSettings.set("statusIcons", v); save() }
        }
    }

    SectionLabel("Buttons", Modifier.padding(top = 8.dp))
    Line("Frost (extra blur)", "paneFrost", " dp")
    Line("Tint", "paneTint", "%")
    Line("Refraction (bending)", "paneRefract", " dp")
    Line("Colour split at edges", "paneDisperse", "%")
    Line("Reflection", "paneShine", "%")
    Line("Edge light", "paneEdge", "%")
    Body("How much colour pattern shows in the buttons follows \"Other buttons\" strength below.", 13.sp)

    SectionLabel("Play button", Modifier.padding(top = 8.dp))
    Line("Frost", "playFrost", " dp")
    Line("Refraction", "playRefract", " dp")

    SectionLabel("Up next bar and tabs", Modifier.padding(top = 8.dp))
    Line("Frost", "barFrost", " dp")
    Line("Tint", "barTint", "%")
    Line("Refraction", "barRefract", " dp")

    SectionLabel("Playhead", Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to "Black", 1 to "White", 2 to "Cover", 3 to "Clear").forEach { (v, label) ->
            Chip(label, GlassSettings["thumbStyle"] == v, Modifier.weight(1f)) { GlassSettings.set("thumbStyle", v); save() }
        }
    }
    Line("Size", "thumbSize", "%")
    Line("Shine", "thumbShine", "%")
    Colours("Outline colour", "thumbRing", "thumbRingHue", listOf(0) + solid)
    Line("Outline thickness (2 = normal)", "thumbRingW", "")
    Line("Liquid inside (how full)", "fillLevel", "%")
    if (GlassSettings["fillLevel"] > 0) {
        Colours("Liquid colour", "fillColor", "fillHue", listOf(COLOUR_PATTERN) + solid)
        Line("Liquid opacity", "fillAlpha", "%")
        Line("Ripples", "fillWave", "%")
        Line("Slosh when it moves", "fillSlosh", "%")
        Line("Bob with the beat", "fillBeat", "%")
    }

    SectionLabel("Now Playing text", Modifier.padding(top = 8.dp))
    var tg by remember { mutableStateOf("title") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextLook.groups.forEach { (k, label) -> Chip(label, tg == k, Modifier.weight(1f)) { tg = k } }
    }
    Colours("Text colour", "t_${tg}_col", "t_${tg}_hue", listOf(0) + solid)
    Line("Outline thickness", "t_${tg}_line", "")
    if (GlassSettings["t_${tg}_line"] > 0) {
        Colours("Outline colour", "t_${tg}_lineCol", "t_${tg}_lineHue", listOf(0) + solid, "Opposite of text")
        Line("Outline opacity", "t_${tg}_lineA", "%")
    }
    Line("Drop shadow", "t_${tg}_shadow", " dp")
    if (GlassSettings["t_${tg}_shadow"] > 0) Line("Shadow darkness", "t_${tg}_shadowA", "%")
    Line("Glow", "t_${tg}_glow", " dp")
    if (GlassSettings["t_${tg}_glow"] > 0) {
        Colours("Glow colour", "t_${tg}_glowCol", "t_${tg}_glowHue", listOf(0) + solid, "Text colour")
        Line("Glow strength", "t_${tg}_glowA", "%")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "Glow behind", 1 to "Glow in front").forEach { (v, label) ->
                Chip(label, GlassSettings["t_${tg}_glowFront"] == v, Modifier.weight(1f)) { GlassSettings.set("t_${tg}_glowFront", v); save() }
            }
        }
    }
    Line("Glass shine on the letters", "t_${tg}_glass", "%")

    SectionLabel("Timeline", Modifier.padding(top = 8.dp))
    Line("Thickness", "seekThick", " dp")
    Colours("Played part", "seekPlayed", "seekPlayedHue", listOf(0) + solid, "Pattern")
    Colours("Still to play", "seekRest", "seekRestHue", listOf(0, COLOUR_PATTERN) + solid)
    if (GlassSettings["seekRest"] != 0) Line("Still to play: opacity", "seekRestAlpha", "%")
    Line("Glow", "seekGlow", "%")
    Line("Shine", "seekShine", "%")
    Line("Swell with the beat", "seekBeat", "%")

    SectionLabel("Cover outline", Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to "Auto", 1 to "White", 2 to "Black", 3 to "Cover").forEach { (v, label) ->
            Chip(label, GlassSettings["artEdgeColor"] == v, Modifier.weight(1f)) { GlassSettings.set("artEdgeColor", v); save() }
        }
    }
    Line("Width", "artEdge", "dp")
    Line("Opacity", "artEdgeAlpha", "%")
    Line("Shadow", "artShadow", "dp")

    Spacer(Modifier.height(6.dp))
    DButton({ GlassSettings.reset(); save() }, Modifier.fillMaxWidth(), minHeight = 44.dp) { Cond("Reset glass settings", 17.sp) }
    Spacer(Modifier.height(4.dp))
}


/**
 * A number setting: a label, a box to type an exact value, and a slider. Typed values are kept
 * within [min]..[max]; the slider moves in steps of [step].
 */
@Composable
fun NumberControl(label: String, value: Int, min: Int, max: Int, step: Int, unit: String, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Body(label, 15.sp, Modifier.weight(1f), color = Pal.Ink, maxLines = 2)
            androidx.compose.foundation.text.BasicTextField(
                text,
                { t ->
                    text = t.filter { it.isDigit() }.take(4)
                    text.toIntOrNull()?.let { v -> if (v in min..max) onChange(v) }
                },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = BarlowCond, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 18.sp, color = Pal.Ink, textAlign = androidx.compose.ui.text.style.TextAlign.End),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                    val v = (text.toIntOrNull() ?: value).coerceIn(min, max); onChange(v); text = v.toString()
                }),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Pal.Ink),
                modifier = Modifier.width(64.dp).clip(RoundedCornerShape(8.dp)).background(Pal.Card).padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Body(unit, 14.sp, Modifier.width(34.dp).padding(start = 4.dp), maxLines = 1)
        }
        androidx.compose.material3.Slider(
            value = value.toFloat().coerceIn(min.toFloat(), max.toFloat()),
            onValueChange = { f -> val v = ((Math.round((f - min) / step) * step) + min).coerceIn(min, max); if (v != value) onChange(v) },
            valueRange = min.toFloat()..max.toFloat(),
            colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Pal.Ink, activeTrackColor = Pal.Ink, inactiveTrackColor = Pal.Line),
            modifier = Modifier.fillMaxWidth().height(36.dp),
        )
    }
}
