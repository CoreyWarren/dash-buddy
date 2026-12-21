package com.coreywarren.dashbuddy

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DriveFolderUpload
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

    var section by rememberSaveable { mutableStateOf("albums") }
    var openAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    var openArtist by rememberSaveable { mutableStateOf<String?>(null) }

    val tracks = Library.tracks
    val albums = remember(tracks) { Library.albumsOf(tracks) }
    val artists = remember(tracks) { Library.artistsOf(tracks) }
    val songs = remember(tracks) { tracks.sortedBy { it.title.lowercase() } }

    BackHandler(enabled = openAlbum != null || openArtist != null) {
        if (openAlbum != null) openAlbum = null else openArtist = null
    }

    val inDetail = openAlbum != null || openArtist != null
    // Remembers the scroll position of each list and each album or artist page separately.
    val views = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = when {
                openAlbum != null -> "Album"
                openArtist != null -> "Artist"
                else -> "Library"
            },
            left = {
                if (inDetail) IconBtn(Icons.Filled.ArrowBack, "Back") { if (openAlbum != null) openAlbum = null else openArtist = null }
            },
            right = {
                if (Library.treeUri != null && !inDetail) {
                    IconBtn(Icons.Filled.Add, "Add music") { showAdd = !showAdd }
                }
                if (Library.treeUri != null) {
                    IconBtn(Icons.Filled.Refresh, "Rescan music folder") { scope.launch { Library.scan(ctx, force = true) } }
                    IconBtn(Icons.Filled.FolderOpen, "Choose a different music folder") { pick.launch(null) }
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
            album != null -> views.SaveableStateProvider("album:${album.key}") { AlbumDetail(album, c, onOpenNow) }
            artist != null -> views.SaveableStateProvider("artist:${artist.first}") {
                val artistAlbums = remember(artist) { Library.albumsOf(artist.second) }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item {
                        Spacer(Modifier.height(12.dp))
                        Cond(artist.first, 30.sp, color = Pal.Ink, maxLines = 2)
                        Body("${artistAlbums.size} albums · ${artist.second.size} songs", 15.sp)
                        Spacer(Modifier.height(10.dp))
                        PlayShuffleRow(
                            onPlay = { Library.play(c, artistAlbums.flatMap { it.tracks }, 0); onOpenNow() },
                            onShuffle = { val l = artistAlbums.flatMap { it.tracks }; Library.play(c, l, l.indices.random(), shuffle = true); onOpenNow() },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    items(artistAlbums, key = { it.key }) { al ->
                        StripeRow(Pal.Blue, al.title, listOfNotNull(al.year.ifBlank { null }, "${al.tracks.size} tracks").joinToString(" · "), { openAlbum = al.key })
                    }
                }
            }
            else -> {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTab("Albums", section == "albums", Pal.Blue, Pal.BlueTint, Pal.BlueInk, Modifier.weight(1f)) { section = "albums" }
                        SectionTab("Artists", section == "artists", Pal.Green, Pal.GreenTint, Pal.GreenInk, Modifier.weight(1f)) { section = "artists" }
                        SectionTab("Songs", section == "songs", Pal.Ink, Pal.Card, Pal.Ink, Modifier.weight(1f)) { section = "songs" }
                    }
                    Body(
                        Library.folderName().let { if (it.isNotBlank()) "$it · " else "" } + Library.status,
                        14.sp, Modifier.padding(vertical = 8.dp), maxLines = 1,
                    )
                    val emptyLib = tracks.isEmpty() && !Library.scanning
                    views.SaveableStateProvider("list:$section") {
                    LazyColumn(Modifier.fillMaxSize()) {
                        if (showAdd || emptyLib || Library.importing) item {
                            AddMusicPanel(
                                onSongs = { pickSongs.launch(arrayOf("audio/*", "application/ogg", "application/octet-stream")) },
                                onFolder = { pickFolder.launch(null) },
                                onClose = if (emptyLib) null else ({ showAdd = false }),
                            )
                        }
                        when (section) {
                            "albums" -> items(albums, key = { it.key }) { al ->
                                StripeRow(Pal.Blue, al.title, "${al.artist} · ${al.tracks.size} tracks", { openAlbum = al.key })
                            }
                            "artists" -> items(artists, key = { it.first }) { (name, list) ->
                                StripeRow(Pal.Green, name, "${list.size} songs", { openArtist = name })
                            }
                            else -> itemsIndexed(songs, key = { _, t -> t.uri }) { i, t ->
                                StripeRow(Pal.Border, t.title, "${t.shownArtist} · ${t.shownAlbum}", {
                                    Library.play(c, songs, i); onOpenNow()
                                })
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
private fun AlbumDetail(al: Album, c: MediaController?, onOpenNow: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            Cond(al.title, 30.sp, color = Pal.Ink, maxLines = 2)
            Body(al.artist, 18.sp, maxLines = 1)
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
        Body("Songs go into your ${Library.folderName().ifBlank { "music" }} folder.", 15.sp)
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
        if (Library.importStatus.isNotBlank()) {
            Body(Library.importStatus, 15.sp, Modifier.padding(top = 10.dp), color = Pal.Ink)
        }
    }
}
