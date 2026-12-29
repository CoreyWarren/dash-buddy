package com.coreywarren.dashbuddy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Where the Settings screen is: a page (null = home), the setting being adjusted, the search text. */
object SettingsNav {
    var page by mutableStateOf<String?>(null)
    var adjust by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
}

/** The look editor over Now Playing. */
object LookEditor {
    var open by mutableStateOf(false)
    var part by mutableStateOf(Part.Overall)
    var group by mutableStateOf("title")
    var adjust by mutableStateOf<String?>(null)
    var more by mutableStateOf(false)
    /** Showing the presets page instead of the settings. */
    var presets by mutableStateOf(false)
    /** How much of the screen the settings take; the rest is the preview window. */
    var height by mutableFloatStateOf(0.55f)
    /** How far the app is slid up inside the preview window (pixels). */
    var pan by mutableFloatStateOf(0f)
    var panMax = 0f

    /**
     * Moves the preview: positive moves the page up (shows lower parts). The Now Playing list scrolls
     * first; once it's at its end, the whole screen slides up to bring the bottom bars into view.
     * Coming back, the slide is undone first, then the list scrolls back. Returns what was used.
     */
    fun shiftBy(d: Float): Float {
        var left = d
        if (left > 0f) {
            NowParts.scroll?.let { left -= it.dispatchRawDelta(left) }
            val take = left.coerceAtMost(panMax - pan).coerceAtLeast(0f); pan += take; left -= take
        } else if (left < 0f) {
            val take = left.coerceAtLeast(-pan); pan += take; left -= take
            NowParts.scroll?.let { left -= it.dispatchRawDelta(left) }
        }
        return d - left
    }

    fun openAt(d: Def?) {
        open = true
        presets = false
        if (d?.part != null) { part = d.part; d.group?.let { group = it }; adjust = d.id } else adjust = null
    }
}

/** Where parts of Now Playing are on screen, so the look editor's preview can pan to them. */
object NowParts {
    val y = HashMap<String, Float>()
    var playlistBtn: Offset? = null
    var scroll: androidx.compose.foundation.ScrollState? = null
}

fun Modifier.nowPart(name: String): Modifier = this.then(
    Modifier.onGloballyPositioned { NowParts.y[name] = it.positionInRoot().y }
)

/** Colours for subsection headings, in turn. */
private val SUB_COLOURS = listOf(Pal.Blue to Pal.BlueInk, Pal.Green to Pal.GreenInk, Pal.Violet to Pal.VioletInk, Pal.Amber to Pal.Ink, Pal.Red to Pal.RedInk)

/** A subsection heading: a coloured bar and name, so groups stand apart without hiding anything. */
@Composable
fun SubHeading(name: String, index: Int) {
    val (bar, ink) = SUB_COLOURS[index % SUB_COLOURS.size]
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(5.dp).height(20.dp).clip(RoundedCornerShape(3.dp)).background(bar))
        Spacer(Modifier.width(8.dp))
        Cond(name.uppercase(), 15.sp, color = ink)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(2.dp).background(bar.copy(alpha = 0.35f)))
    }
}

/** Settings in subsections, each with its own coloured heading. */
@Composable
fun DefsBySub(defs: List<Def>, onOpen: (Def) -> Unit) {
    val subs = defs.map { it.sub }.distinct()
    subs.forEachIndexed { i, sub ->
        if (sub.isNotBlank()) SubHeading(sub, i)
        defs.filter { it.sub == sub }.forEach { d -> SettingRow(d) { onOpen(d) } }
    }
}

private val settingsGlass get() = GlassSettings.base("s_on") == 1

/* ------------------------------------------------------------------------------------------------
 * Cards: plain white, or glass over the cover when "Glass Settings pages" is on.
 * ---------------------------------------------------------------------------------------------- */

@Composable
fun SetCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    if (!settingsGlass) {
        Column(
            modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape).background(Pal.White).border(1.dp, Pal.Line, shape)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            content = content,
        )
        return
    }
    Box(modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape)) {
        GlassScene(
            Modifier.matchParentSize(),
            extraBlur = GlassSettings["s_frost"].dp,
            coverBlur = GlassSettings["s_blur"].dp,
            coverAlpha = if (GlassSettings["s_bg"] == 0) 1f else 0f,
            haze = GlassSettings["s_haze"] / 100f,
            fieldAlpha = if (GlassSettings["s_bg"] == 0) GlassSettings["s_swirl"] / 100f else 0f,
        )
        val shine = GlassSettings["s_shine"] / 100f
        Box(
            Modifier.matchParentSize().background(Color.White.copy(alpha = GlassSettings["s_shade"] / 100f))
                .drawBehind {
                    if (shine > 0f) drawRect(Brush.linearGradient(
                        listOf(Color.White.copy(alpha = (0.35f * shine).coerceAtMost(1f)), Color.White.copy(alpha = 0f)),
                        start = Offset.Zero, end = Offset(size.width * 0.6f, size.height),
                    ))
                }
                .border(1.dp, Color.White.copy(alpha = 0.6f), shape)
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), content = content)
    }
}

/** The page behind glass cards. */
@Composable
private fun SettingsBackdrop() {
    Box(Modifier.fillMaxSize().background(Pal.White))
    if (GlassSettings["s_bg"] == 0) GlassScene(
        Modifier.fillMaxSize(),
        coverBlur = GlassSettings["s_blur"].dp,
        coverAlpha = 1f,
        haze = GlassSettings["s_haze"] / 100f,
        fieldAlpha = GlassSettings["s_swirl"] / 100f,
    )
}

/* ------------------------------------------------------------------------------------------------
 * Rows and the adjust panel.
 * ---------------------------------------------------------------------------------------------- */

fun valueText(d: Def): String = when (d) {
    is NumDef -> "${d.get()}${if (d.unit.isBlank()) "" else if (d.unit == "%") "%" else " " + d.unit}"
    is ChoiceDef -> d.options.getOrElse(d.get()) { "" }
    is ColourDef -> GlassSettings.base(d.key).let { if (it == 0) d.defaultName else COLOUR_NAMES[it] }
    is ToggleDef -> if (d.get()) "On" else "Off"
}

/** One setting in a list: its name and value. Tapping opens the adjust panel; on/off settings just flip. */
@Composable
fun SettingRow(d: Def, sub: String? = null, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable {
            if (d is ToggleDef) { d.set(!d.get()); Hub.save(ctx) } else onOpen()
        }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Body(d.label, 16.sp, color = Pal.Ink, maxLines = 2)
            if (sub != null) Body(sub, 13.sp, maxLines = 1)
        }
        if (d is ColourDef) {
            val c = pickColour(GlassSettings.base(d.key), GlassSettings.base(d.hueKey), NowGlass.theme)
            if (c != null) Box(Modifier.padding(end = 8.dp).size(18.dp).clip(RoundedCornerShape(5.dp)).background(c).border(1.dp, Pal.Line, RoundedCornerShape(5.dp)))
        }
        if (d is ToggleDef) Toggle(d.get())
        else Cond(valueText(d), 18.sp, color = Pal.Dim)
    }
}

@Composable
private fun Toggle(on: Boolean) {
    Box(
        Modifier.width(46.dp).height(26.dp).clip(RoundedCornerShape(13.dp)).background(if (on) Pal.Green else Pal.Border).padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(20.dp).clip(RoundedCornerShape(10.dp)).background(Pal.White)) }
}

/** Adjusting one setting: name, value, what it does, and the control. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdjustPanel(d: Def, onDone: () -> Unit, showOff: Boolean = false) {
    val ctx = LocalContext.current
    fun save() = Hub.save(ctx)
    // Show it off: swing the setting to an obvious value and back, so you can see what it touches.
    if (showOff && d is NumDef && d.glassKey != null) LaunchedEffect(d.id) {
        val k = d.glassKey
        val from = d.get().toFloat()
        val to = if (from < (d.min + d.max) / 2f) d.min + (d.max - d.min) * 0.6f else d.min.toFloat()
        try {
            androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(1100)) { t, _ ->
                val k2 = if (t < 0.5f) t * 2f else (1f - t) * 2f
                GlassSettings.preview[k] = (from + (to - from) * k2).toInt()
            }
        } finally { GlassSettings.preview.remove(k) }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cond(d.label, 21.sp, Modifier.weight(1f), color = Pal.Ink, maxLines = 2)
            if (d is NumDef) Cond(valueText(d), 24.sp, color = Pal.Ink)
        }
        Body(d.explain, 14.sp, Modifier.padding(top = 2.dp, bottom = 8.dp))
        when (d) {
            is NumDef -> {
                androidx.compose.material3.Slider(
                    value = d.get().toFloat().coerceIn(d.min.toFloat(), d.max.toFloat()),
                    onValueChange = { f -> val v = ((Math.round((f - d.min) / d.step) * d.step) + d.min).coerceIn(d.min, d.max); if (v != d.get()) { d.set(v); save() } },
                    valueRange = d.min.toFloat()..d.max.toFloat(),
                    colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Pal.Ink, activeTrackColor = Pal.Ink, inactiveTrackColor = Pal.Line),
                    modifier = Modifier.fillMaxWidth(),
                )
                var typing by remember(d.id) { mutableStateOf(false) }
                var text by remember(d.id) { mutableStateOf("") }
                if (typing) Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        text, { t -> text = t.filter { it.isDigit() }.take(4) }, singleLine = true,
                        textStyle = TextStyle(fontFamily = BarlowCond, fontSize = 20.sp, color = Pal.Ink),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                            text.toIntOrNull()?.let { d.set(it.coerceIn(d.min, d.max)); save() }; typing = false
                        }),
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Pal.Card).padding(10.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Body("${d.min} to ${d.max}", 13.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallChip("−", Modifier.weight(1f)) { d.set((d.get() - d.step).coerceIn(d.min, d.max)); save() }
                    SmallChip("+", Modifier.weight(1f)) { d.set((d.get() + d.step).coerceIn(d.min, d.max)); save() }
                    SmallChip("Type", Modifier.weight(1.3f)) { text = d.get().toString(); typing = !typing }
                    SmallChip("Default", Modifier.weight(1.6f)) { d.set(d.default); save() }
                }
            }
            is ChoiceDef -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                d.options.forEachIndexed { i, o -> Chip(o, d.get() == i) { d.set(i); save() } }
            }
            is ColourDef -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    d.options.forEach { i ->
                        Chip(if (i == 0) d.defaultName else COLOUR_NAMES[i], GlassSettings.base(d.key) == i) { GlassSettings.set(d.key, i); save() }
                    }
                }
                if (GlassSettings.base(d.key) == COLOUR_CUSTOM) {
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(pickColour(COLOUR_CUSTOM, GlassSettings.base(d.hueKey), null)!!))
                        Spacer(Modifier.width(10.dp))
                        androidx.compose.material3.Slider(
                            value = GlassSettings.base(d.hueKey).toFloat(),
                            onValueChange = { GlassSettings.set(d.hueKey, it.toInt()); save() },
                            valueRange = 0f..360f,
                            colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Pal.Ink, activeTrackColor = Pal.Ink, inactiveTrackColor = Pal.Line),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            is ToggleDef -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("On", d.get(), Modifier.weight(1f)) { d.set(true); save() }
                Chip("Off", !d.get(), Modifier.weight(1f)) { d.set(false); save() }
            }
        }
        Spacer(Modifier.height(10.dp))
        DButton(onDone, Modifier.fillMaxWidth(), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink, minHeight = 48.dp) { Cond("Done", 18.sp) }
    }
}

@Composable
private fun SmallChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    DButton(onClick, modifier, minHeight = 44.dp) { Cond(label, 18.sp) }
}

/* ------------------------------------------------------------------------------------------------
 * The Settings screen.
 * ---------------------------------------------------------------------------------------------- */

@Composable
fun SettingsScreen(onClose: () -> Unit, onChangeFolder: () -> Unit, onOpenNow: () -> Unit) {
    val ctx = LocalContext.current
    val adjusting = SettingsNav.adjust?.let { SettingsRegistry.byId(it) }
    BackHandler {
        when {
            SettingsNav.adjust != null -> SettingsNav.adjust = null
            SettingsNav.page != null -> SettingsNav.page = null
            SettingsNav.query.isNotEmpty() -> SettingsNav.query = ""
            else -> onClose()
        }
    }
    fun openLook(d: Def?) { LookEditor.openAt(d); onOpenNow() }

    Box(Modifier.fillMaxSize()) {
        if (settingsGlass) SettingsBackdrop()
        Column(Modifier.fillMaxSize()) {
            val page = PAGES.firstOrNull { it.id == SettingsNav.page }
            ScreenHeader(page?.title ?: "Settings", left = {
                IconBtn(Icons.Filled.ArrowBack, "Back") { if (SettingsNav.page != null) SettingsNav.page = null else onClose() }
            })
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                item { Spacer(Modifier.height(8.dp)) }
                if (page == null) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(12.dp)).background(Pal.Card)
                                .border(1.dp, Pal.Line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Search, null, Modifier.size(22.dp), tint = Pal.Dim)
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1f)) {
                                if (SettingsNav.query.isEmpty()) Body("Search settings", 17.sp)
                                BasicTextField(
                                    SettingsNav.query, { SettingsNav.query = it }, singleLine = true,
                                    textStyle = TextStyle(fontFamily = Barlow, fontSize = 17.sp, color = Pal.Ink),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (SettingsNav.query.isNotEmpty()) Icon(Icons.Filled.Close, "Clear", Modifier.size(22.dp).clickable { SettingsNav.query = "" }, tint = Pal.Dim)
                        }
                    }
                    if (SettingsNav.query.isNotBlank()) {
                        val defs = SettingsRegistry.search(SettingsNav.query)
                        val words = SettingsNav.query.lowercase().split(' ').filter { it.isNotBlank() }
                        val customs = CUSTOM_ENTRIES.filter { e -> words.all { it in (e.label + " " + e.explain).lowercase() } }
                        item {
                            SetCard {
                                if (defs.isEmpty() && customs.isEmpty()) Body("Nothing found", 16.sp, Modifier.padding(vertical = 12.dp))
                                defs.forEach { d ->
                                    SettingRow(d, sub = d.where) {
                                        if (d.part != null) openLook(d) else { SettingsNav.page = d.page; SettingsNav.adjust = d.id }
                                    }
                                }
                                customs.forEach { e ->
                                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { SettingsNav.page = e.page }.padding(vertical = 6.dp)) {
                                        Column {
                                            Body(e.label, 16.sp, color = Pal.Ink)
                                            Body(PAGES.first { it.id == e.page }.title, 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            SetCard {
                                HomeRow(Icons.Filled.Palette, "Now Playing look",
                                    if (Presets.active.isNotBlank()) "Preset: ${Presets.active}" + (if (Presets.changed()) " (changed)" else "") else "Opens over Now Playing") { openLook(null) }
                            }
                            SetCard { PAGES.forEach { p -> HomeRow(null, p.title, p.sub) { SettingsNav.page = p.id } } }
                        }
                    }
                } else {
                    item { PageContent(page.id, onChangeFolder) }
                }
                item { Spacer(Modifier.height(if (adjusting != null) 320.dp else 24.dp)) }
            }
        }
        // The adjust panel slides over the bottom of the page.
        if (adjusting != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)).background(Pal.White)
                    .border(1.dp, Pal.Line, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .pointerInput(Unit) { detectVerticalDragGestures { _, _ -> } }
                    .padding(16.dp)
            ) { AdjustPanel(adjusting, onDone = { SettingsNav.adjust = null }) }
        }
    }
}

@Composable
private fun HomeRow(icon: androidx.compose.ui.graphics.vector.ImageVector?, title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(26.dp), tint = Pal.Ink); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Cond(title, 20.sp, color = Pal.Ink)
            Body(sub, 14.sp, maxLines = 1)
        }
        Body("›", 24.sp)
    }
}

@Composable
private fun PageContent(page: String, onChangeFolder: () -> Unit) {
    val ctx = LocalContext.current
    val defs = SettingsRegistry.all.filter { it.part == null && it.page == page && it.visible() }
    when (page) {
        "library" -> SetCard {
            Cond("Music folder", 20.sp, Modifier.padding(top = 6.dp), color = Pal.Ink)
            Body(Library.folderName().ifBlank { "Not chosen yet" }, 16.sp, Modifier.padding(vertical = 6.dp), color = Pal.Ink)
            DButton(onChangeFolder, Modifier.fillMaxWidth().padding(bottom = 8.dp), minHeight = 48.dp) {
                Ic(Icons.Filled.FolderOpen, 22.dp); Cond("Choose a different folder", 18.sp)
            }
        }
        "advanced" -> AdvancedContent()
    }
    if (defs.isNotEmpty()) SetCard { DefsBySub(defs) { d -> SettingsNav.adjust = d.id } }
    if (page == "library") Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 10.dp)) {
        Library.tracks.take(4).forEach { Thumb(it, 64.dp) }
    }
}

@Composable
private fun AdvancedContent() {
    val ctx = LocalContext.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf("") }
    SetCard {
        Cond("Debug log", 20.sp, Modifier.padding(top = 6.dp, bottom = 6.dp), color = Pal.Ink)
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
        DButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(DebugLog.recent(ctx))); copied = "Copied recent" }, Modifier.fillMaxWidth().padding(bottom = 8.dp), minHeight = 44.dp) {
            Cond("Copy recent log without recording", 17.sp)
        }
    }
    val crashFile = java.io.File(ctx.filesDir, "crash.txt")
    var crash by remember { mutableStateOf(if (crashFile.exists()) crashFile.readText() else "") }
    if (crash.isNotBlank()) SetCard {
        Cond("Last crash report", 20.sp, Modifier.padding(top = 6.dp), color = Pal.RedInk)
        Body(crash.lines().take(6).joinToString("\n"), 12.sp, Modifier.padding(vertical = 6.dp), color = Pal.Ink)
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(crash)) }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Copy report", 17.sp) }
            DButton({ crashFile.delete(); crash = "" }, Modifier.weight(1f), minHeight = 44.dp) { Cond("Clear", 17.sp) }
        }
    }
    SetCard {
        var cleared by remember { mutableStateOf(false) }
        DButton({ ThemeStore.clearAll(); cleared = true }, Modifier.fillMaxWidth().padding(top = 8.dp), minHeight = 48.dp) {
            Cond(if (cleared) "Done · colours re-picked as songs play" else "Re-pick colours for all songs (${ThemeStore.count} saved)", 17.sp)
        }
        var confirm by remember { mutableStateOf(false) }
        DButton({ confirm = true }, Modifier.fillMaxWidth().padding(vertical = 8.dp), minHeight = 48.dp) { Cond("Reset the Now Playing look", 17.sp) }
        if (confirm) ConfirmDialog("Reset the Now Playing look?", "Every look setting goes back to how it started. Saved presets stay.", "Reset",
            onDismiss = { confirm = false }) { LookState.resetLook(); Presets.active = ""; Hub.save(ctx); confirm = false }
    }
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    Body("Dash Buddy $version", 13.sp, Modifier.padding(top = 4.dp))
}

/* ------------------------------------------------------------------------------------------------
 * The look editor: a panel over the bottom of Now Playing. The real screen above is the preview.
 * ---------------------------------------------------------------------------------------------- */

@Composable
fun LookEditorPanel() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullH = constraints.maxHeight.toFloat()
        val windowH = fullH * (1f - LookEditor.height)
        LookEditor.panMax = fullH - windowH
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LookEditor.pan = 0f } }
        // Pan to the part being edited.
        val adj = LookEditor.adjust?.let { SettingsRegistry.byId(it) }
        val target = adj?.anchor ?: adj?.part?.anchor ?: LookEditor.part.anchor
        LaunchedEffect(target, LookEditor.height) {
            kotlinx.coroutines.delay(60)
            val d = when (target) {
                "top" -> -(LookEditor.pan + (NowParts.scroll?.value ?: 0))
                "bottom" -> fullH * 3f
                else -> (NowParts.y[target] ?: return@LaunchedEffect) - windowH * 0.22f
            }.toFloat()
            var last = 0f
            androidx.compose.animation.core.animate(0f, d, animationSpec = androidx.compose.animation.core.tween(380)) { v, _ ->
                LookEditor.shiftBy(v - last); last = v
            }
        }
        // The preview window: the real Now Playing, slid into view. Dragging here pans it;
        // nothing in it can be pressed while editing.
        Box(
            Modifier.fillMaxWidth().height(with(androidx.compose.ui.platform.LocalDensity.current) { windowH.toDp() })
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            e.changes.forEach { ch ->
                                if (ch.pressed && ch.previousPressed) LookEditor.shiftBy(ch.previousPosition.y - ch.position.y)
                                ch.consume()
                            }
                        }
                    }
                }
        ) {
            // Where you are on the page.
            val total = fullH + (NowParts.scroll?.maxValue ?: 0)
            val at = (LookEditor.pan + (NowParts.scroll?.value ?: 0)) / total.coerceAtLeast(1f)
            val shown = (windowH / total).coerceIn(0.05f, 1f)
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 3.dp).width(5.dp).fillMaxHeight(0.9f)
                    .clip(RoundedCornerShape(3.dp)).background(Color.Black.copy(alpha = 0.18f))
                    .drawBehind {
                        drawRoundRect(Color.White.copy(alpha = 0.9f), Offset(0f, size.height * at), androidx.compose.ui.geometry.Size(size.width, size.height * shown),
                            androidx.compose.ui.geometry.CornerRadius(size.width / 2))
                    }
            )
        }
        val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(LookEditor.height).clip(shape).background(Pal.White).border(1.dp, Pal.Line, shape)
                // Touches on the panel never reach the page underneath.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        ) {
            // Handle: drag to give the preview or the settings more room.
            Box(
                Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
                    detectVerticalDragGestures { ch, dy -> ch.consume(); LookEditor.height = (LookEditor.height - dy / fullH).coerceIn(0.3f, 0.85f) }
                },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.width(44.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Pal.Border)) }
            if (adj != null) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Body(listOfNotNull(adj.part?.title, adj.group?.let { g -> TextLook.groups.first { it.first == g }.second }, adj.sub.ifBlank { null }).joinToString(" › "), 13.sp)
                    AdjustPanel(adj, onDone = { LookEditor.adjust = null }, showOff = true)
                    Spacer(Modifier.height(12.dp))
                }
                BackHandler { LookEditor.adjust = null }
                return@Column
            }
            if (LookEditor.presets) {
                BackHandler { LookEditor.presets = false }
                Row(Modifier.padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Filled.ArrowBack, "Back to the settings") { LookEditor.presets = false }
                    Cond("Saved looks", 22.sp, Modifier.weight(1f), color = Pal.Ink)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    PresetList()
                    Spacer(Modifier.height(20.dp))
                }
                return@Column
            }
            BackHandler { LookEditor.open = false }
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Cond("Look", 22.sp, Modifier.weight(1f), color = Pal.Ink)
                val name = Presets.active.ifBlank { "Saved looks" } + if (Presets.changed()) " •" else ""
                DButton({ LookEditor.presets = true }, minHeight = 40.dp) { Cond(name, 16.sp, maxLines = 1) }
                IconBtn(Icons.Filled.Close, "Close the look editor") { LookEditor.open = false }
            }
            val parts = Part.entries.filter { p -> SettingsRegistry.all.any { it.part == p && it.visible() } }
            LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(parts) { p -> Chip(p.title, LookEditor.part == p) { LookEditor.part = p } }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                if (LookEditor.part == Part.Text) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextLook.groups.forEach { (k, label) -> Chip(label, LookEditor.group == k, Modifier.weight(1f)) { LookEditor.group = k } }
                }
                val defs = SettingsRegistry.all.filter {
                    it.part == LookEditor.part && it.visible() && (LookEditor.part != Part.Text || it.group == LookEditor.group)
                }
                DefsBySub(defs) { d -> LookEditor.adjust = d.id }
                if (defs.isEmpty()) Body("Nothing to adjust here with the current style.", 15.sp, Modifier.padding(vertical = 12.dp))
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

/**
 * Saved looks, on their own page so they can't be hit by accident. Tapping a look only opens its
 * menu; applying it is a second, deliberate tap, and Undo puts back the look you had.
 */
@Composable
private fun PresetList() {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf<Preset?>(null) }
    var naming by remember { mutableStateOf<String?>(null) }
    val changed = Presets.changed()
    if (Presets.undo != null) DButton({ Presets.undoApply(ctx) }, Modifier.fillMaxWidth().padding(bottom = 8.dp), bg = Pal.Ink, fg = Pal.White, border = Pal.Ink, minHeight = 48.dp) {
        Cond("Undo: go back to the look before ${Presets.active.ifBlank { "that" }}", 17.sp, maxLines = 1)
    }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DButton({ naming = "new" }, Modifier.weight(1f), minHeight = 48.dp) { Cond("Save the current look", 17.sp) }
        DButton({
            val name = clip.getText()?.text?.let { Presets.import(ctx, it) }
            if (name != null) Popups.ok("Added $name") else Popups.bad("No look found in what you copied")
        }, Modifier.weight(1f), minHeight = 48.dp) { Cond("Paste a look", 17.sp) }
    }
    if (changed) DButton({ Presets.byName(Presets.active)?.let { Presets.apply(ctx, it) } }, Modifier.fillMaxWidth().padding(bottom = 8.dp), minHeight = 48.dp) {
        Cond("Revert to ${Presets.active} as saved", 18.sp, maxLines = 1)
    }
    Presets.list.forEach { p ->
        val on = Presets.active == p.name
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { menu = p }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Cond(p.name, 19.sp, color = Pal.Ink)
                Body(when { on && changed -> "In use, changed since"; on -> "In use"; p.builtIn -> "Built-in"; else -> "Yours" }, 13.sp)
            }
            if (on) Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Pal.Green))
        }
    }
    menu?.let { p ->
        ActionMenu(p.name, if (p.builtIn) "Built-in look" else "Your look", onDismiss = { menu = null }, items = buildList {
            add(MenuItem("Apply this look") { Presets.apply(ctx, p, remember = true) })
            if (!p.builtIn) {
                add(MenuItem("Update with the current look") { Presets.update(ctx, p) })
                add(MenuItem("Rename") { naming = p.name })
            }
            add(MenuItem("Duplicate") { Presets.duplicate(ctx, p) })
            add(MenuItem("Copy as text (to send or keep)") {
                clip.setText(androidx.compose.ui.text.AnnotatedString(Presets.export(p))); Popups.ok("Copied ${p.name}")
            })
            if (!p.builtIn) add(MenuItem("Delete", color = Pal.Red) { Presets.delete(ctx, p) })
        })
    }
    naming?.let { n ->
        val isNew = n == "new"
        NameDialog(if (isNew) "Save this look" else "Rename look", if (isNew) "" else n, if (isNew) "Save" else "Rename", onDismiss = { naming = null }) { name ->
            if (isNew) Presets.saveCurrent(ctx, name) else Presets.byName(n)?.let { Presets.rename(ctx, it, name) }
            naming = null
        }
    }
}
