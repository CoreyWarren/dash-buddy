package com.coreywarren.dashbuddy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SmartDisplay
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.media3.session.MediaController
import kotlinx.coroutines.launch

/** Where the Library is: which list, and which album, artist or playlist is open. Menus anywhere can jump here. */
object LibNav {
    var section by mutableStateOf("songs")
    var album by mutableStateOf<String?>(null)
    var artist by mutableStateOf<String?>(null)
    var playlist by mutableStateOf<String?>(null)
    /** Set to switch to the Library tab. */
    var go by mutableStateOf(false)
    /** Goes up each time the Library tab is tapped while already on it. */
    var topTick by androidx.compose.runtime.mutableIntStateOf(0)
    /** Goes up each time the Now playing tab is tapped while already on it. */
    var nowTopTick by androidx.compose.runtime.mutableIntStateOf(0)

    fun showAlbum(key: String) { playlist = null; album = key; go = true }
    fun showArtist(name: String) { playlist = null; album = null; artist = name; go = true }
    /** A song to scroll to and highlight in the Songs list. */
    var focusSong by mutableStateOf<String?>(null)
    /** Set to switch to Now Playing. */
    var goNow by mutableStateOf(false)

    fun showSong(uri: String) { album = null; artist = null; playlist = null; section = "songs"; focusSong = uri; go = true }
    fun showPlaylist(id: String) { album = null; artist = null; section = "playlists"; playlist = id; go = true }
}

class MenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val color: Color = Pal.Ink,
    val onClick: () -> Unit,
)

/** The long-press menu: a header, then a plain list of actions. Tapping one closes the menu. */
@Composable
fun ActionMenu(
    title: String,
    sub: String,
    onDismiss: () -> Unit,
    items: List<MenuItem>,
    leading: (@Composable () -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Pal.White)
                .padding(vertical = 14.dp)
        ) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
                Column {
                    Cond(title, 20.sp, color = Pal.Ink, maxLines = 2)
                    if (sub.isNotBlank()) Body(sub, 15.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).background(Pal.Red))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { m ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .clickable { m.onClick(); onDismiss() }
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (m.icon != null) {
                            Icon(m.icon, null, Modifier.size(24.dp), tint = if (m.color == Pal.Ink) Pal.Dim else m.color)
                            Spacer(Modifier.width(16.dp))
                        }
                        Cond(m.label, 19.sp, color = m.color, maxLines = 2)
                    }
                }
            }
        }
    }
}

/** The actions every list of songs shares: play, shuffle, play next, add to queue, add to playlist. */
fun listActions(c: MediaController?, tracks: List<Track>, onAddToPlaylist: () -> Unit, onOpenNow: () -> Unit): List<MenuItem> = listOf(
    MenuItem("Play", Icons.Filled.PlayArrow) { Library.play(c, tracks, 0); onOpenNow() },
    MenuItem("Shuffle", Icons.Filled.Shuffle) { Library.play(c, tracks, tracks.indices.random(), shuffle = true); onOpenNow() },
    MenuItem("Play next", Icons.Filled.PlaylistPlay) { QueueOps.playNext(c, tracks) },
    MenuItem("Add to queue", Icons.Filled.QueueMusic) { QueueOps.addToQueue(c, tracks) },
    MenuItem("Add to playlist", Icons.Filled.PlaylistAdd, onClick = onAddToPlaylist),
)

/**
 * Long-press menu on a song.
 * [extra] adds items for where it was opened from (for example, removing it from a playlist).
 */
@Composable
fun SongMenu(
    t: Track,
    c: MediaController?,
    onDismiss: () -> Unit,
    onFixCredits: (() -> Unit)?,
    extra: List<MenuItem> = emptyList(),
) {
    val ctx = LocalContext.current
    var addTo by remember { mutableStateOf(false) }
    if (addTo) { AddToPlaylistDialog(listOf(t), onDismiss = { addTo = false; onDismiss() }); return }
    val artist = if (Library.needsCredits(t)) "" else t.shownArtist
    val items = buildList {
        add(MenuItem("Play next", Icons.Filled.PlaylistPlay) { QueueOps.playNext(c, listOf(t)) })
        add(MenuItem("Add to queue", Icons.Filled.QueueMusic) { QueueOps.addToQueue(c, listOf(t)) })
        add(MenuItem("Add to playlist", Icons.Filled.PlaylistAdd) { addTo = true })
        addAll(extra)
        if (t.album.isNotBlank()) add(MenuItem("Go to album · ${t.album}", Icons.Filled.Album) { LibNav.showAlbum(t.albumKey) })
        if (artist.isNotBlank()) add(MenuItem("Go to artist · $artist", Icons.Filled.Person) { LibNav.showArtist(t.groupArtist) })
        if (onFixCredits != null) add(MenuItem("Fix credits", Icons.Filled.Edit, onClick = onFixCredits))
        if (t.album.isNotBlank()) add(MenuItem("Album on YouTube Music", Icons.Filled.SmartDisplay, Pal.RedInk) { YtImport.goToAlbum(ctx, artist, t.album) })
        else if (artist.isNotBlank()) add(MenuItem("Find its album on YouTube Music", Icons.Filled.SmartDisplay, Pal.RedInk) { YtImport.lookUp(ctx, "$artist ${t.title}") })
        if (artist.isNotBlank()) add(MenuItem("More by $artist on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, artist) })
        add(MenuItem("Search this song on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, listOf(artist, t.title).filter { it.isNotBlank() }.joinToString(" "), "songs") })
    }
    // Items that open a dialog of their own keep the menu from closing first.
    ActionMenu(t.title, t.shownArtist + if (t.album.isNotBlank()) " · ${t.album}" else "", onDismiss = {
        if (!addTo) onDismiss()
    }, items = items, leading = { Thumb(t, 56.dp) })
}

/** Long-press menu on an album in the library. */
@Composable
fun AlbumMenu(al: Album, c: MediaController?, onDismiss: () -> Unit, onOpenNow: () -> Unit, showOpen: Boolean = true) {
    val ctx = LocalContext.current
    var addTo by remember { mutableStateOf(false) }
    if (addTo) { AddToPlaylistDialog(al.tracks, onDismiss = { addTo = false; onDismiss() }); return }
    val items = buildList {
        if (showOpen) add(MenuItem("Open album", Icons.Filled.Album) { LibNav.showAlbum(al.key) })
        addAll(listActions(c, al.tracks, { addTo = true }, onOpenNow))
        if (al.artist != "Unknown artist") add(MenuItem("Go to artist · ${al.artist}", Icons.Filled.Person) { LibNav.showArtist(al.artist) })
        if (al.title != "Unknown album") add(MenuItem("Album on YouTube Music", Icons.Filled.SmartDisplay, Pal.RedInk) {
            YtImport.goToAlbum(ctx, if (al.artist == "Unknown artist") "" else al.artist, al.title)
        })
        if (al.artist != "Unknown artist") add(MenuItem("More by ${al.artist} on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, al.artist) })
    }
    ActionMenu(al.title, "${al.artist} · ${al.tracks.size} songs", { if (!addTo) onDismiss() }, items, leading = { Thumb(al.tracks.first(), 56.dp) })
}

/** Long-press menu on an artist in the library. */
@Composable
fun ArtistMenu(name: String, tracks: List<Track>, c: MediaController?, onDismiss: () -> Unit, onOpenNow: () -> Unit, showOpen: Boolean = true) {
    val ctx = LocalContext.current
    var addTo by remember { mutableStateOf(false) }
    val ordered = remember(tracks) { Library.albumsOf(tracks).flatMap { it.tracks } }
    if (addTo) { AddToPlaylistDialog(ordered, onDismiss = { addTo = false; onDismiss() }); return }
    val items = buildList {
        if (showOpen) add(MenuItem("Open artist", Icons.Filled.Person) { LibNav.showArtist(name) })
        addAll(listActions(c, ordered, { addTo = true }, onOpenNow))
        if (name != "Unknown artist") add(MenuItem("$name on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, name) })
    }
    ActionMenu(name, "${tracks.size} songs", { if (!addTo) onDismiss() }, items)
}

/** Picks a playlist (or makes a new one) and adds the songs to it. */
@Composable
fun AddToPlaylistDialog(tracks: List<Track>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(Playlists.list.isEmpty()) }
    if (naming) {
        NameDialog("New playlist", "", "Create", onDismiss = onDismiss) { name ->
            scope.launch { Playlists.create(ctx, name, tracks) }
            onDismiss()
        }
        return
    }
    val items = buildList {
        add(MenuItem("New playlist", Icons.Filled.PlaylistAdd, Pal.GreenInk) { naming = true })
        Playlists.list.forEach { p ->
            add(MenuItem("${p.name} · ${p.entries.size}") { scope.launch { Playlists.add(ctx, p.id, tracks) } })
        }
    }
    ActionMenu(
        "Add to playlist",
        if (tracks.size == 1) tracks.first().title else "${tracks.size} songs",
        onDismiss = { if (!naming) onDismiss() }, items = items,
    )
}

/** Asks for a name (new playlist, rename). */
@Composable
fun NameDialog(title: String, initial: String, okLabel: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pal.White).padding(16.dp)) {
            Cond(title, 22.sp, color = Pal.Ink)
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                text, { text = it }, singleLine = true,
                textStyle = TextStyle(fontFamily = Barlow, fontSize = 19.sp, color = Pal.Ink),
                cursorBrush = SolidColor(Pal.Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onOk(text.trim()) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .clip(RoundedCornerShape(10.dp))
                    .border(2.dp, Pal.Border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 14.dp),
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DButton(onDismiss, Modifier.weight(1f)) { Cond("Cancel", 19.sp) }
                DButton({ if (text.isNotBlank()) onOk(text.trim()) }, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) {
                    Cond(okLabel, 19.sp)
                }
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** A yes/no question for things that can't be undone. */
@Composable
fun ConfirmDialog(title: String, text: String, okLabel: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pal.White).padding(16.dp)) {
            Cond(title, 22.sp, color = Pal.Ink, maxLines = 3)
            if (text.isNotBlank()) Body(text, 16.sp, Modifier.padding(top = 6.dp), maxLines = 4)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DButton(onDismiss, Modifier.weight(1f)) { Cond("Cancel", 19.sp) }
                DButton({ onDismiss(); onOk() }, Modifier.weight(1f), bg = Pal.Red, fg = Pal.White, border = Pal.Red) {
                    Ic(Icons.Filled.Delete, 22.dp); Cond(okLabel, 19.sp)
                }
            }
        }
    }
}
