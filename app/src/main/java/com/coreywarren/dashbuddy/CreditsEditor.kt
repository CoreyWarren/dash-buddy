package com.coreywarren.dashbuddy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Quick credits fixing. The title's words become chips: tap to select, or hold and drag them
 * onto Title, Artist or Album. Words moved to Artist or Album are taken out of the title.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreditsEditor(raw: Track, hasNext: Boolean, onClose: () -> Unit, onSaved: (goNext: Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val current = Credits.get(raw.uri)
    val fileBase = raw.name.substringBeforeLast('.')
    val source = remember(raw.uri) {
        Smart.clean(if (raw.title.isBlank() || raw.title == fileBase) fileBase else raw.title)
    }
    val words = remember(source) { source.split(' ').filter { it.isNotBlank() } }

    var title by remember(raw.uri) { mutableStateOf(current?.title ?: raw.title) }
    var artist by remember(raw.uri) { mutableStateOf(current?.artist ?: raw.artist.ifBlank { raw.albumArtist }) }
    var album by remember(raw.uri) { mutableStateOf(current?.album ?: raw.album) }
    var selA by remember(raw.uri) { mutableIntStateOf(-1) }
    var selB by remember(raw.uri) { mutableIntStateOf(-1) }
    var note by remember(raw.uri) { mutableStateOf("") }

    var dragText by remember { mutableStateOf<String?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    val targets = remember { mutableStateMapOf<String, Rect>() }
    val chipCoords = remember(raw.uri) { HashMap<Int, LayoutCoordinates>() }

    val lo = min(selA, selB)
    val hi = max(selA, selB)
    val selection = if (selA >= 0 && hi < words.size) words.subList(lo, hi + 1).joinToString(" ") else ""
    val hover = if (dragText != null) targets.entries.firstOrNull { it.value.contains(dragPos) }?.key else null

    fun clearSel() { selA = -1; selB = -1 }

    fun put(field: String, text: String) {
        when (field) {
            "title" -> title = text
            "artist" -> {
                artist = text
                if (title.contains(text, ignoreCase = true)) Smart.removePhrase(title, text).let { if (it.isNotBlank()) title = it }
            }
            "album" -> {
                album = text
                if (title.contains(text, ignoreCase = true)) Smart.removePhrase(title, text).let { if (it.isNotBlank()) title = it }
            }
        }
        clearSel()
        note = "Put “$text” in ${field.replaceFirstChar { it.uppercase() }}."
    }

    fun save(next: Boolean) {
        val c = Credit(title.trim(), artist.trim(), album.trim())
        val sameAsFile = c.title == raw.title && c.artist == raw.artist.ifBlank { raw.albumArtist } && c.album == raw.album
        Credits.set(raw.uri, if (sameAsFile) null else c)
        Library.refreshCredits()
        onSaved(next)
    }

    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootPos = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Fix credits", left = { IconBtn(Icons.Filled.ArrowBack, "Close without saving", onClick = onClose) })
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(10.dp))
                Body("File: ${raw.name}", 14.sp, maxLines = 2)
                SectionLabel("Words from the title")
                Body("Tap words to select them, then tap Put here. Or hold a word and drag it onto a field.", 14.sp)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    words.forEachIndexed { i, w ->
                        val selected = selA >= 0 && i in lo..hi
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Pal.GreenTint else Pal.Card)
                                .border(2.dp, if (selected) Pal.Green else Pal.Border, RoundedCornerShape(10.dp))
                                .onGloballyPositioned { chipCoords[i] = it }
                                .pointerInput(raw.uri, i) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { off ->
                                            val inSel = selA >= 0 && i in min(selA, selB)..max(selA, selB)
                                            dragText = if (inSel) words.subList(min(selA, selB), max(selA, selB) + 1).joinToString(" ") else words[i]
                                            dragPos = chipCoords[i]?.localToRoot(off) ?: off
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDrag = { change, amount -> change.consume(); dragPos += amount },
                                        onDragEnd = {
                                            val t = dragText
                                            val target = targets.entries.firstOrNull { it.value.contains(dragPos) }?.key
                                            if (t != null && target != null) put(target, t)
                                            dragText = null
                                        },
                                        onDragCancel = { dragText = null },
                                    )
                                }
                                .clickable {
                                    when {
                                        selA < 0 -> { selA = i; selB = i }
                                        i in lo..hi -> clearSel()
                                        else -> { selA = min(lo, i); selB = max(hi, i) }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) { Cond(w, 20.sp, color = if (selected) Pal.GreenInk else Pal.Ink) }
                    }
                }
                if (selection.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Body("Selected: $selection", 15.sp, Modifier.weight(1f), color = Pal.GreenInk, maxLines = 2)
                        DButton(::clearSel, minHeight = 44.dp) { Cond("Clear", 17.sp) }
                    }
                }
                if (note.isNotEmpty()) Body(note, 14.sp, Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(12.dp))

                Field("title", "Title", title, { title = it }, Pal.Ink, hover == "title", selection, targets) { put("title", it) }
                Field("artist", "Artist", artist, { artist = it }, Pal.Green, hover == "artist", selection, targets) { put("artist", it) }
                Field("album", "Album", album, { album = it }, Pal.Blue, hover == "album", selection, targets) { put("album", it) }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({
                        val g = Smart.guess(source, Library.knownArtists())
                        if (g.artist.isNotBlank()) {
                            title = g.title; artist = g.artist
                            note = "Guessed from the title. Check it, then save."
                        } else {
                            title = g.title
                            note = "Couldn't spot an artist. Drag one in, or leave it for later."
                        }
                    }, Modifier.weight(1f)) { Ic(Icons.Filled.AutoFixHigh, 22.dp); Cond("Smart guess", 19.sp) }
                    DButton({ val t = title; title = artist; artist = t }, Modifier.weight(1f)) {
                        Ic(Icons.Filled.SwapVert, 22.dp); Cond("Swap title/artist", 18.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DButton({ save(false) }, Modifier.weight(1f), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink) { Cond("Save", 20.sp) }
                    if (hasNext) DButton({ save(true) }, Modifier.weight(1f), bg = Pal.GreenTint, fg = Pal.GreenInk, border = Pal.Green) {
                        Cond("Save & next", 20.sp)
                    }
                }
                if (current != null) {
                    Spacer(Modifier.height(10.dp))
                    DButton({
                        Credits.set(raw.uri, null); Library.refreshCredits()
                        title = raw.title; artist = raw.artist.ifBlank { raw.albumArtist }; album = raw.album
                        note = "Back to what the file says."
                    }, Modifier.fillMaxWidth(), minHeight = 48.dp) { Cond("Use the file's own tags", 17.sp) }
                }
                Body(
                    "Your credits are saved in Dash Buddy. The music file itself isn't changed yet; writing tags into files comes with the tag editor.",
                    13.sp, Modifier.padding(top = 12.dp, bottom = 24.dp),
                )
            }
        }

        // The words being dragged, following your finger.
        val dt = dragText
        if (dt != null) {
            Box(
                Modifier
                    .offset { IntOffset((dragPos.x - rootPos.x - 30).roundToInt(), (dragPos.y - rootPos.y - 90).roundToInt()) }
                    .clip(RoundedCornerShape(10.dp))
                    .background(Pal.Ink)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) { Cond(dt, 20.sp, color = Pal.White) }
        }
    }
}

@Composable
private fun Field(
    key: String,
    label: String,
    value: String,
    onChange: (String) -> Unit,
    stripe: Color,
    hovered: Boolean,
    selection: String,
    targets: MutableMap<String, Rect>,
    onPut: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .onGloballyPositioned { targets[key] = it.boundsInRoot() }
            .background(if (hovered) Pal.GreenTint else Pal.White)
            .border(if (hovered) 2.dp else 1.dp, if (hovered) Pal.Green else Pal.Line)
            .drawBehind { drawRect(stripe, size = Size(5.dp.toPx(), size.height)) }
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
    ) {
        Cond(label, 18.sp, color = Pal.Ink)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value, onChange,
            singleLine = true,
            textStyle = TextStyle(fontFamily = Barlow, fontSize = 20.sp, color = Pal.Ink),
            cursorBrush = SolidColor(Pal.Ink),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Pal.White)
                .border(1.dp, Pal.Border, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp),
        )
        if (selection.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            DButton({ onPut(selection) }, Modifier.fillMaxWidth(), bg = Pal.GreenTint, fg = Pal.GreenInk, border = Pal.Green, minHeight = 48.dp) {
                Cond("Put “$selection” here", 18.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton({ onChange(Smart.lower(value)) }, Modifier.weight(1f), minHeight = 44.dp, desc = "All lowercase") { Cond("abc", 18.sp) }
            DButton({ onChange(Smart.upper(value)) }, Modifier.weight(1f), minHeight = 44.dp, desc = "All capitals") { Cond("ABC", 18.sp) }
            DButton({ onChange(Smart.titleCase(value)) }, Modifier.weight(1f), minHeight = 44.dp, desc = "Capitalise each word") { Cond("Abc", 18.sp) }
            DButton({ onChange("") }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Clear", 18.sp) }
        }
    }
}

