package com.coreywarren.dashbuddy

import androidx.compose.material.icons.filled.Info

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

/** The song details editor, which can be opened from anywhere (it covers the whole screen). */
object Edit {
    var uri by mutableStateOf<String?>(null)
    fun open(u: String) { uri = u }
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
    val scope = rememberCoroutineScope()
    var addTo by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    if (addTo) { AddToPlaylistDialog(listOf(t), onDismiss = { addTo = false; onDismiss() }); return }
    if (info) { SongInfo(t, onDismiss = { info = false; onDismiss() }); return }
    if (deleting) {
        val linked = Library.isLinkedFile(t)
        ConfirmDialog(
            if (linked) "Remove ${t.title} from your library?" else "Delete ${t.title}?",
            if (linked) "It was linked from another folder. The file stays there; it just leaves your library."
            else "The file is deleted from your phone. This can't be undone.",
            if (linked) "Remove" else "Delete",
            onDismiss = { deleting = false; onDismiss() },
        ) {
            scope.launch {
                // If it's playing or queued, take it out of the player first.
                val p: androidx.media3.common.Player? = PlaybackService.current ?: c
                if (p != null) for (i in p.mediaItemCount - 1 downTo 0) if (p.getMediaItemAt(i).mediaId == t.uri) p.removeMediaItem(i)
                val ok = Library.remove(ctx.applicationContext, t)
                if (!ok) android.widget.Toast.makeText(ctx, "Couldn't delete that file.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        return
    }
    val artist = if (Library.needsCredits(t)) "" else t.shownArtist
    val items = buildList {
        add(MenuItem("Play next", Icons.Filled.PlaylistPlay) { QueueOps.playNext(c, listOf(t)) })
        add(MenuItem("Add to queue", Icons.Filled.QueueMusic) { QueueOps.addToQueue(c, listOf(t)) })
        add(MenuItem("Add to playlist", Icons.Filled.PlaylistAdd) { addTo = true })
        add(MenuItem("Song details", Icons.Filled.Info) { info = true })
        add(MenuItem("Edit song details", Icons.Filled.Edit) { if (onFixCredits != null) onFixCredits() else Edit.open(t.uri) })
        addAll(extra)
        if (t.album.isNotBlank()) add(MenuItem("Go to album · ${t.album}", Icons.Filled.Album) { LibNav.showAlbum(t.albumKey) })
        if (artist.isNotBlank()) t.artistNames.forEach { n -> add(MenuItem("Go to artist · $n", Icons.Filled.Person) { LibNav.showArtist(n) }) }
        if (t.album.isNotBlank()) add(MenuItem("Album on YouTube Music", Icons.Filled.SmartDisplay, Pal.RedInk) { YtImport.goToAlbum(ctx, artist, t.album) })
        else if (artist.isNotBlank()) add(MenuItem("Find its album on YouTube Music", Icons.Filled.SmartDisplay, Pal.RedInk) { YtImport.lookUp(ctx, "$artist ${t.title}") })
        if (artist.isNotBlank()) add(MenuItem("More by $artist on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, artist) })
        add(MenuItem("Search this song on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, listOf(artist, t.title).filter { it.isNotBlank() }.joinToString(" "), "songs") })
        add(MenuItem(if (Library.isLinkedFile(t)) "Remove from library…" else "Delete from library…", Icons.Filled.Delete, Pal.RedInk) { deleting = true })
    }
    // Items that open a dialog of their own keep the menu from closing first.
    ActionMenu(t.title, t.shownArtist + if (t.album.isNotBlank()) " · ${t.album}" else "", onDismiss = {
        if (!addTo && !deleting && !info) onDismiss()
    }, items = items, leading = { Thumb(t, 56.dp) })
}

/** Long-press menu on an album in the library. */
@Composable
fun AlbumMenu(al: Album, c: MediaController?, onDismiss: () -> Unit, onOpenNow: () -> Unit, showOpen: Boolean = true) {
    val ctx = LocalContext.current
    var addTo by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    if (addTo) { AddToPlaylistDialog(al.tracks, onDismiss = { addTo = false; onDismiss() }); return }
    if (editing) { EditAlbumDialog(al, onDismiss = { editing = false; onDismiss() }); return }
    val items = buildList {
        if (showOpen) add(MenuItem("Open album", Icons.Filled.Album) { LibNav.showAlbum(al.key) })
        addAll(listActions(c, al.tracks, { addTo = true }, onOpenNow))
        add(MenuItem("Edit album details", Icons.Filled.Edit) { editing = true })
        if (al.artist != "Unknown artist") add(MenuItem("Go to artist · ${al.artist}", Icons.Filled.Person) { LibNav.showArtist(al.artist) })
        if (al.title != "Unknown album") add(MenuItem("Album on YouTube Music", Icons.Filled.SmartDisplay, Pal.RedInk) {
            YtImport.goToAlbum(ctx, if (al.artist == "Unknown artist") "" else al.artist, al.title)
        })
        if (al.artist != "Unknown artist") add(MenuItem("More by ${al.artist} on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, al.artist) })
    }
    ActionMenu(al.title, "${al.artist} · ${al.tracks.size} songs", { if (!addTo && !editing) onDismiss() }, items, leading = { Thumb(al.tracks.first(), 56.dp) })
}

/** Long-press menu on an artist in the library. */
@Composable
fun ArtistMenu(name: String, tracks: List<Track>, c: MediaController?, onDismiss: () -> Unit, onOpenNow: () -> Unit, showOpen: Boolean = true) {
    val ctx = LocalContext.current
    var addTo by remember { mutableStateOf(false) }
    val ordered = remember(tracks) { Library.albumsOf(tracks).flatMap { it.tracks } }
    var renaming by remember { mutableStateOf(false) }
    if (addTo) { AddToPlaylistDialog(ordered, onDismiss = { addTo = false; onDismiss() }); return }
    if (renaming) {
        NameDialog("Rename artist", if (name == "Unknown artist") "" else name, "Rename", onDismiss = { renaming = false; onDismiss() }) { n ->
            // Every song by this artist gets the new name (kept as an edit; the files aren't changed).
            // Only this name changes in shared credits: "A, B" renaming B gives "A, NewB".
            Credits.setMany(tracks.associate { t ->
                val names = t.artistNames.map { if (it == name) n.trim() else it }
                t.uri to Credit(t.title, if (t.artistNames.size > 1) names.joinToString(", ") else n, t.album)
            })
            Library.refreshCredits()
            if (LibNav.artist == name) LibNav.artist = n
            renaming = false; onDismiss()
        }
        return
    }
    val items = buildList {
        if (showOpen) add(MenuItem("Open artist", Icons.Filled.Person) { LibNav.showArtist(name) })
        addAll(listActions(c, ordered, { addTo = true }, onOpenNow))
        add(MenuItem(if (name == "Unknown artist") "Name this artist" else "Rename artist", Icons.Filled.Edit) { renaming = true })
        if (name != "Unknown artist") add(MenuItem("$name on YouTube Music", Icons.Filled.Search, Pal.RedInk) { YtImport.lookUp(ctx, name) })
    }
    ActionMenu(name, "${tracks.size} songs", { if (!addTo && !renaming) onDismiss() }, items)
}

/** Picks a playlist (or makes a new one) and adds the songs to it. */
@Composable
fun AddToPlaylistDialog(tracks: List<Track>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(Playlists.list.isEmpty()) }
    if (naming) {
        NameDialog("New playlist", "", "Create", onDismiss = onDismiss) { name ->
            AppScope.launch {
                val p = Playlists.create(ctx, name, tracks)
                if (p != null) Popups.ok("New playlist ${p.name}", Icons.Filled.PlaylistAdd) else Popups.bad("Couldn't make the playlist")
            }
            onDismiss()
        }
        return
    }
    val items = buildList {
        add(MenuItem("New playlist", Icons.Filled.PlaylistAdd, Pal.GreenInk) { naming = true })
        Playlists.list.forEach { p ->
            add(MenuItem("${p.name} · ${p.entries.size}") {
                AppScope.launch {
                    val r = Playlists.add(ctx, p.id, tracks)
                    if (r == null) Popups.bad("Couldn't add to ${p.name}") else popPlaylistResult(p.name, r.first, r.second)
                }
            })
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
                    .background(Pal.Card)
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


/** Edit an album's name and artist for all its songs at once. */
@Composable
fun EditAlbumDialog(al: Album, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(if (al.title == "Unknown album") "" else al.title) }
    var artist by remember { mutableStateOf(if (al.artist == "Unknown artist") "" else al.artist) }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pal.White).padding(16.dp)) {
            Cond("Edit album details", 22.sp, color = Pal.Ink)
            Body("${al.tracks.size} songs", 14.sp)
            Spacer(Modifier.height(10.dp))
            SectionLabel("Album")
            Field(title) { title = it }
            Spacer(Modifier.height(8.dp))
            SectionLabel("Artist (for every song on it)")
            Field(artist) { artist = it }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DButton(onDismiss, Modifier.weight(1f)) { Cond("Cancel", 19.sp) }
                DButton({
                    val newArtist = artist.trim()
                    Credits.setMany(al.tracks.associate { t ->
                        t.uri to Credit(t.title, newArtist.ifBlank { t.artist }, title.trim())
                    })
                    Library.refreshCredits()
                    val newKey = "${newArtist.ifBlank { al.artist }}|${title.trim().ifBlank { "Unknown album" }}"
                    if (LibNav.album == al.key) LibNav.album = newKey
                    onDismiss()
                }, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) { Cond("Save", 19.sp) }
            }
        }
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit) {
    BasicTextField(
        value, onChange, singleLine = true,
        textStyle = TextStyle(fontFamily = Barlow, fontSize = 19.sp, color = Pal.Ink),
        cursorBrush = SolidColor(Pal.Ink),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Pal.Card)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    )
}


/** Everything known about one song: its details, file, listening history, loops, playlists and colours. */
@Composable
fun SongInfo(t: Track, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val st = Stats.get(t.uri)
    val raw = Library.rawOf(t.uri)
    val edited = Credits.get(t.uri) != null
    val loops = LoopStore.list(t.uri)
    val inLists = remember(Playlists.list, Library.tracks) { Playlists.list.filter { p -> Playlists.tracksOf(p, Library.tracks).any { it.uri == t.uri } } }
    val colours = ThemeStore.get(t.uri)?.let { v -> val n = v.firstOrNull() ?: 0; if (n in 1..5) v.subList(1, 1 + n) else null }
    val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
    val path = Playlists.pathOf(t).let { if (it.startsWith("content://")) "Linked from outside your music folder" else it }
    val ext = t.name.substringAfterLast('.', "").uppercase()
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pal.White).padding(16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumb(t, 96.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Cond(t.title, 22.sp, color = Pal.Ink, maxLines = 3)
                    Body(t.shownArtist, 16.sp, maxLines = 2)
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).background(Pal.Red))

            @Composable
            fun Line(label: String, value: String?) {
                if (value.isNullOrBlank()) return
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Body(label, 14.sp, Modifier.width(112.dp))
                    Body(value, 15.sp, Modifier.weight(1f), color = Pal.Ink)
                }
            }

            SectionLabel("Song", Modifier.padding(top = 10.dp))
            Line("Title", t.title)
            Line("Artist", t.artist)
            Line("Album artist", t.albumArtist)
            Line("Album", t.album)
            Line("Track", if (t.trackNo > 0) (if (t.disc > 1) "Disc ${t.disc}, track ${t.trackNo}" else "${t.trackNo}") else null)
            Line("Year", t.year)
            Line("Length", if (t.durationMs > 0) fmt(t.durationMs) else null)
            if (edited && raw != null) Line("In the file", listOf(raw.title, raw.artist, raw.album).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "(no details)" } + "  — you've edited these")

            SectionLabel("Listening", Modifier.padding(top = 10.dp))
            Line("Plays", (st?.plays ?: 0).toString())
            Line("Time listened", st?.secs?.let { if (it < 60) "$it seconds" else "${it / 60} minutes" } ?: "None yet")
            Line("Last played", st?.last?.takeIf { it > 0 }?.let { date.format(java.util.Date(it)) } ?: "Never")
            Line("Saved loops", if (loops.isEmpty()) "None" else loops.joinToString(", ") { it.name })
            Line("Playlists", if (inLists.isEmpty()) "None" else inLists.joinToString(", ") { it.name })

            SectionLabel("File", Modifier.padding(top = 10.dp))
            Line("Name", t.name)
            Line("Where", path)
            Line("Format", ext)
            Line("Size", if (t.size > 0) String.format(java.util.Locale.US, "%.1f MB", t.size / 1_048_576.0) else null)
            Line("Added", if (t.modified > 0) date.format(java.util.Date(t.modified)) else null)

            if (colours != null) {
                SectionLabel("Cover colours", Modifier.padding(top = 10.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    colours.forEach { c ->
                        Box(Modifier.weight(1f).height(28.dp).clip(RoundedCornerShape(6.dp)).background(androidx.compose.ui.graphics.Color(c)))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DButton({ onDismiss(); Edit.open(t.uri) }, Modifier.weight(1f)) { Ic(Icons.Filled.Edit, 22.dp); Cond("Edit", 19.sp) }
                DButton(onDismiss, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) { Cond("Close", 19.sp) }
            }
        }
    }
    @Suppress("UNUSED_EXPRESSION") ctx
}
