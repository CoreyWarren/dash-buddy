package com.coreywarren.dashbuddy

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Every setting, described once: its plain name, a one-line explanation, where it lives, and how to
 * read and change it. Settings home, search, the look editor and presets are all built from this list.
 */

/** The parts of the Now Playing look, as shown in the look editor. */
enum class Part(val title: String) {
    Style("Style"), Background("Background"), Buttons("Buttons"), Play("Play button"),
    Timeline("Timeline"), Knob("Knob"), Text("Text"), Bars("Bars"), Cover("Cover"),
}

sealed class Def(
    val id: String,
    val label: String,
    val explain: String,
    /** In the look editor (null = on a Settings page). */
    val part: Part?,
    /** Settings page when not in the look editor. */
    val page: String,
    /** Listed under "More" in its part. */
    val more: Boolean,
    val visible: () -> Boolean,
    /** Text group (title, artist, album, time) for Text settings. */
    val group: String? = null,
) {
    /** The name shown in search results. */
    val searchLabel: String get() = if (group != null) "${TextLook.groups.first { it.first == group }.second}: $label" else label
    /** Where it lives, for search results. */
    val where: String get() = if (part != null) "Now Playing look › ${part.title}" else PAGES.first { it.id == page }.title
}

class NumDef(
    id: String, label: String, explain: String, part: Part?, page: String, more: Boolean, visible: () -> Boolean, group: String?,
    val unit: String, val min: Int, val max: Int, val step: Int, val default: Int,
    val get: () -> Int, val set: (Int) -> Unit,
    /** The GlassSettings key, if any (lets the look editor show it off briefly). */
    val glassKey: String?,
) : Def(id, label, explain, part, page, more, visible, group)

class ChoiceDef(
    id: String, label: String, explain: String, part: Part?, page: String, more: Boolean, visible: () -> Boolean, group: String?,
    val options: List<String>, val get: () -> Int, val set: (Int) -> Unit,
) : Def(id, label, explain, part, page, more, visible, group)

class ColourDef(
    id: String, label: String, explain: String, part: Part?, page: String, more: Boolean, visible: () -> Boolean, group: String?,
    val key: String, val hueKey: String, val options: List<Int>, val defaultName: String,
) : Def(id, label, explain, part, page, more, visible, group)

class ToggleDef(
    id: String, label: String, explain: String, part: Part?, page: String, more: Boolean, visible: () -> Boolean, group: String?,
    val get: () -> Boolean, val set: (Boolean) -> Unit,
) : Def(id, label, explain, part, page, more, visible, group)

/** A Settings page. */
class PageInfo(val id: String, val title: String, val sub: String)

val PAGES = listOf(
    PageInfo("library", "Library", "Music folder, artwork corners, mini player"),
    PageInfo("playback", "Playback", "Timeline vibration"),
    PageInfo("getmusic", "Get music", "Where YouTube Music lookups open"),
    PageInfo("app", "Settings look", "Glass for these Settings pages"),
    PageInfo("advanced", "Advanced", "Debug log, re-pick colours, reset"),
)

/** Things on Settings pages that aren't simple settings, so search can find them too. */
class CustomEntry(val label: String, val explain: String, val page: String)

val CUSTOM_ENTRIES = listOf(
    CustomEntry("Music folder", "Choose the folder your music is in", "library"),
    CustomEntry("Debug log", "Record 10 seconds of what the app does, to send for fixing", "advanced"),
    CustomEntry("Crash report", "The last crash, if any", "advanced"),
    CustomEntry("Re-pick colours", "Pick every song's cover colours again", "advanced"),
    CustomEntry("Reset the Now Playing look", "Put every look setting back to how it started", "advanced"),
)

object SettingsRegistry {
    private val glassOnly = { Hub.npStyle == 1 }
    private val always = { true }

    val all: List<Def> by lazy { build() }

    fun byId(id: String): Def? = all.firstOrNull { it.id == id }

    fun search(q: String): List<Def> {
        val words = q.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return all.filter { d ->
            val hay = (d.searchLabel + " " + d.explain + " " + d.where).lowercase()
            words.all { it in hay }
        }
    }

    private fun build(): List<Def> {
        val out = mutableListOf<Def>()
        fun g(key: String, label: String, explain: String, unit: String, part: Part?, more: Boolean = false,
              visible: () -> Boolean = always, page: String = "look", group: String? = null) {
            val s = GlassSettings.spec[key]!!
            out += NumDef(key, label, explain, part, page, more, visible, group, unit, s[1], s[2], s[3], s[0],
                { GlassSettings.base(key) }, { GlassSettings.set(key, it) }, key)
        }
        fun gChoice(key: String, label: String, explain: String, options: List<String>, part: Part?, more: Boolean = false,
                    visible: () -> Boolean = always, page: String = "look", group: String? = null) {
            out += ChoiceDef(key, label, explain, part, page, more, visible, group, options,
                { GlassSettings.base(key) }, { GlassSettings.set(key, it) })
        }
        fun colour(key: String, hueKey: String, label: String, explain: String, options: List<Int>, part: Part?,
                   defaultName: String = "Default", more: Boolean = false, visible: () -> Boolean = always, group: String? = null) {
            out += ColourDef(key, label, explain, part, "look", more, visible, group, key, hueKey, options, defaultName)
        }
        fun hubNum(id: String, label: String, explain: String, unit: String, min: Int, max: Int, step: Int, default: Int,
                   part: Part?, get: () -> Int, set: (Int) -> Unit, more: Boolean = false, visible: () -> Boolean = always) {
            out += NumDef(id, label, explain, part, "look", more, visible, null, unit, min, max, step, default, get, set, null)
        }
        fun hubChoice(id: String, label: String, explain: String, options: List<String>, part: Part?, get: () -> Int, set: (Int) -> Unit,
                      more: Boolean = false, visible: () -> Boolean = always, page: String = "look") {
            out += ChoiceDef(id, label, explain, part, page, more, visible, null, options, get, set)
        }
        fun hubToggle(id: String, label: String, explain: String, part: Part?, get: () -> Boolean, set: (Boolean) -> Unit,
                      more: Boolean = false, visible: () -> Boolean = always, page: String = "look") {
            out += ToggleDef(id, label, explain, part, page, more, visible, null, get, set)
        }
        val solid = listOf(2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        val cover = { Hub.coverTheme }

        // Style
        hubChoice("npStyle", "Style", "Flat is plain white. Glass puts the blurred cover behind see-through panes.",
            listOf("Flat", "Glass"), Part.Style, { Hub.npStyle }, { Hub.npStyle = it })
        hubToggle("coverTheme", "Colours from the cover", "Colour the buttons and timeline with the song's cover colours.",
            Part.Style, { Hub.coverTheme }, { Hub.coverTheme = it })
        hubToggle("themePlay", "Colour the Play button", "Use the cover colours on Play.", Part.Style, { Hub.themePlay }, { Hub.themePlay = it }, visible = cover)
        hubToggle("themeButtons", "Colour the other buttons", "Use the cover colours on the other buttons.", Part.Style, { Hub.themeButtons }, { Hub.themeButtons = it }, visible = cover)
        hubToggle("themeSeek", "Colour the timeline", "Use the cover colours on the played part of the timeline.", Part.Style, { Hub.themeSeek }, { Hub.themeSeek = it }, visible = cover)
        hubChoice("themeDetail", "Swirl detail", "How many patches of colour the swirl has.", listOf("Calm", "Medium", "Busy"),
            Part.Style, { Hub.themeDetail }, { Hub.themeDetail = it }, visible = cover)
        hubChoice("themeSpeed", "Swirl movement", "How fast the colours drift.", listOf("Still", "Slow", "Normal", "Fast"),
            Part.Style, { Hub.themeSpeed }, { Hub.themeSpeed = it }, visible = cover)
        hubNum("themeLoudBoost", "Beat pulse", "How much the colours richen on each beat. 0 = off.", "%", 0, 500, 5, 0,
            Part.Style, { Hub.themeLoudBoost }, { Hub.themeLoudBoost = it }, visible = cover)
        hubChoice("pulseMode", "Pulse follows", "The beat (steady hits) or loudness (follows the volume).", listOf("The beat", "Loudness"),
            Part.Style, { Hub.pulseMode }, { Hub.pulseMode = it }, visible = { Hub.coverTheme && Hub.themeLoudBoost > 0 })

        // Background
        g("bgBlur", "Background blur", "How soft the cover behind everything is.", "dp", Part.Background, visible = glassOnly)
        g("bgCover", "Cover strength", "How much of the cover art shows in the background.", "%", Part.Background, visible = glassOnly)
        g("bgHaze", "Milky layer", "A white (or black, on dark covers) film over the background. Higher is calmer.", "%", Part.Background, visible = glassOnly)
        g("bgPattern", "Colour swirl", "The moving cover colours over the background.", "%", Part.Background, visible = glassOnly)
        gChoice("fieldBlend", "Swirl mixing", "How the swirl mixes with the cover: paint over it, tint it, lighten, darken or recolour it.",
            FIELD_BLEND_NAMES, Part.Background, visible = glassOnly)
        g("fieldScale", "Swirl size", "Bigger or smaller patches of colour.", "%", Part.Background, visible = glassOnly)
        g("fieldBalance", "Colour fairness", "100 = each colour shows as much as the cover has it. 0 = all colours equal.", "%", Part.Background, more = true, visible = glassOnly)
        g("bgBright", "Cover brightness", "Darken or brighten the cover in the background.", "%", Part.Background, more = true, visible = glassOnly)
        g("bgSat", "Cover colour strength", "Greyer or more colourful cover in the background.", "%", Part.Background, more = true, visible = glassOnly)
        g("pageFrost", "Page blur", "Extra blur over the whole page, cover and swirl together.", "dp", Part.Background, more = true, visible = glassOnly)
        g("pageTint", "Page shade", "Tints the whole page with one colour.", "%", Part.Background, more = true, visible = glassOnly)
        colour("pageTintColor", "pageTintHue", "Page shade colour", "The colour the page is shaded with.", listOf(0) + solid, Part.Background,
            defaultName = "Glass", more = true, visible = { Hub.npStyle == 1 && GlassSettings.base("pageTint") > 0 })

        // Buttons
        hubNum("themeStrength", "Button colour strength", "How strongly the cover colours show on the buttons. 200% = the cover's own colours.", "%", 0, 800, 5, 100,
            Part.Buttons, { Hub.themeStrength }, { Hub.themeStrength = it }, visible = { Hub.coverTheme && Hub.themeButtons })
        g("paneFrost", "Button blur", "How blurry the background looks through the buttons.", "dp", Part.Buttons, visible = glassOnly)
        g("paneTint", "Glass shade", "How white (or smoky, on dark covers) the glass is.", "%", Part.Buttons, visible = glassOnly)
        g("paneRefract", "Glass bending", "How much the glass warps what's behind it.", "dp", Part.Buttons, visible = glassOnly)
        g("paneDisperse", "Rainbow edges", "Coloured fringes where the glass bends light.", "%", Part.Buttons, more = true, visible = glassOnly)
        g("paneShine", "Glass shine", "The diagonal gleam across the buttons.", "%", Part.Buttons, more = true, visible = glassOnly)
        g("paneEdge", "Edge glow", "The thin light along the glass edges.", "%", Part.Buttons, more = true, visible = glassOnly)
        gChoice("onStyle", "Shuffle and Repeat when on", "How an active Shuffle or Repeat stands out: filled with colour, a glowing rim, or just a light.",
            listOf("Filled", "Glow", "Light only"), Part.Buttons)
        colour("onColor", "onHue", "Colour when on", "The colour of an active Shuffle or Repeat.", listOf(0) + solid, Part.Buttons, defaultName = "Green")
        g("offDim", "Fade when off", "How faded Shuffle and Repeat look while off.", "%", Part.Buttons)
        hubToggle("hideButtonLabels", "Icons only", "Shuffle, Repeat, Queue and Playlist show icons without words.",
            Part.Buttons, { Hub.hideButtonLabels }, { Hub.hideButtonLabels = it }, more = true)
        hubToggle("themeInvertPress", "Opposite colours while held", "A button flips to the opposite colours while your finger is on it.",
            Part.Buttons, { Hub.themeInvertPress }, { Hub.themeInvertPress = it }, more = true, visible = cover)

        // Play button
        hubNum("playStrength", "Play colour strength", "How strongly the cover colours show on Play. 200% = the cover's own colours.", "%", 0, 800, 5, 150,
            Part.Play, { Hub.playStrength }, { Hub.playStrength = it }, visible = { Hub.coverTheme && Hub.themePlay })
        g("playFrost", "Play button blur", "How blurry the background looks through Play.", "dp", Part.Play, visible = glassOnly)
        g("playRefract", "Play button bending", "How much Play warps what's behind it.", "dp", Part.Play, visible = glassOnly)
        hubToggle("playShadow", "Shadow under the symbol", "A soft shadow under the play and pause symbol, so it stands out.",
            Part.Play, { Hub.playShadow }, { Hub.playShadow = it })

        // Timeline
        hubNum("seekStrength", "Timeline colour strength", "How strongly the cover colours show on the played part.", "%", 0, 800, 5, 100,
            Part.Timeline, { Hub.seekStrength }, { Hub.seekStrength = it }, visible = { Hub.coverTheme && Hub.themeSeek })
        g("seekThick", "Thickness", "How thick the timeline is.", "dp", Part.Timeline)
        colour("seekPlayed", "seekPlayedHue", "Played part", "The colour of the part already played.", listOf(0) + solid, Part.Timeline, defaultName = "Swirl")
        colour("seekRest", "seekRestHue", "Still to play", "The colour of the part not played yet.", listOf(0, COLOUR_PATTERN) + solid, Part.Timeline)
        g("seekRestAlpha", "Still to play: strength", "How strongly that colour shows.", "%", Part.Timeline, visible = { GlassSettings.base("seekRest") != 0 })
        g("seekGlow", "Glow", "A soft glow around the played part.", "%", Part.Timeline)
        g("seekShine", "Shine", "The gleam along the top of the played part.", "%", Part.Timeline, more = true, visible = glassOnly)
        g("seekBeat", "Swell with the beat", "The timeline thickens a little on each beat.", "%", Part.Timeline, more = true)

        // Knob
        gChoice("thumbStyle", "Knob colour", "Black, white, a cover colour, or clear glass.", listOf("Black", "White", "Cover", "Clear"), Part.Knob)
        g("thumbSize", "Knob size", "How big the round knob you drag is.", "%", Part.Knob)
        g("thumbShine", "Knob shine", "The gleam on top of the knob.", "%", Part.Knob)
        g("fillLevel", "Liquid inside", "How full of liquid the knob is. 0 = none.", "%", Part.Knob)
        val liquid = { GlassSettings.base("fillLevel") > 0 }
        colour("fillColor", "fillHue", "Liquid colour", "The colour of the liquid.", listOf(COLOUR_PATTERN) + solid, Part.Knob, visible = liquid)
        g("fillWave", "Ripples", "How much the liquid's surface ripples.", "%", Part.Knob, visible = liquid)
        g("fillSlosh", "Slosh", "How much the liquid tips when the knob moves.", "%", Part.Knob, visible = liquid)
        g("fillBeat", "Bob with the beat", "The ripples grow on each beat.", "%", Part.Knob, visible = liquid)
        g("fillAlpha", "Liquid strength", "How solid the liquid looks.", "%", Part.Knob, more = true, visible = liquid)
        colour("thumbRing", "thumbRingHue", "Knob outline colour", "The colour of the ring around the knob.", listOf(0) + solid, Part.Knob, more = true)
        g("thumbRingW", "Knob outline thickness", "How thick the ring is. 2 = normal, 0 = none.", "", Part.Knob, more = true)

        // Text, one set per line of text
        for ((grp, _) in TextLook.groups) {
            val p = "t_${grp}_"
            colour(p + "col", p + "hue", "Colour", "The colour of the letters.", listOf(0) + solid, Part.Text, group = grp)
            g(p + "line", "Outline", "A line around each letter, so it reads on any background. 0 = none.", "", Part.Text, group = grp)
            val hasLine = { GlassSettings.base(p + "line") > 0 }
            colour(p + "lineCol", p + "lineHue", "Outline colour", "The outline's colour. Default is the opposite of the letters.", listOf(0) + solid, Part.Text,
                defaultName = "Opposite", visible = hasLine, group = grp)
            g(p + "lineA", "Outline strength", "How solid the outline is.", "%", Part.Text, more = true, visible = hasLine, group = grp)
            g(p + "shadow", "Drop shadow", "A soft shadow under the letters.", "dp", Part.Text, group = grp)
            g(p + "shadowA", "Shadow darkness", "How dark the shadow is.", "%", Part.Text, more = true, visible = { GlassSettings.base(p + "shadow") > 0 }, group = grp)
            g(p + "glow", "Glow", "A soft light around the letters.", "dp", Part.Text, group = grp)
            val hasGlow = { GlassSettings.base(p + "glow") > 0 }
            colour(p + "glowCol", p + "glowHue", "Glow colour", "The glow's colour. Default is the letters' colour.", listOf(0) + solid, Part.Text,
                defaultName = "Letters", visible = hasGlow, group = grp)
            g(p + "glowA", "Glow strength", "How bright the glow is.", "%", Part.Text, visible = hasGlow, group = grp)
            gChoice(p + "glowFront", "Glow position", "Behind the letters, or over them for a hazy look.", listOf("Behind", "In front"), Part.Text, visible = hasGlow, group = grp)
            g(p + "glass", "Glass letters", "A bright upper half with a sharp line across the middle, like the buttons.", "%", Part.Text, group = grp)
        }

        // Bars
        g("barFrost", "Bar blur", "How blurry the background looks through the Up next bar and the tabs.", "dp", Part.Bars, visible = glassOnly)
        g("barTint", "Bar shade", "How white (or smoky) the Up next bar and tabs are.", "%", Part.Bars, visible = glassOnly)
        g("barRefract", "Bar bending", "How much the bars warp what's behind them.", "dp", Part.Bars, more = true, visible = glassOnly)
        gChoice("statusIcons", "Phone icons", "The clock, battery and the phone's buttons at the bottom while Now Playing is open. Auto picks black or white to suit the song.", listOf("Auto", "White", "Black"), Part.Bars, visible = glassOnly)

        // Cover
        gChoice("artEdgeColor", "Outline colour", "The line around the cover art.", listOf("Auto", "White", "Black", "Cover"), Part.Cover)
        g("artEdge", "Outline width", "How thick the line around the cover is. 0 = none.", "dp", Part.Cover)
        g("artEdgeAlpha", "Outline strength", "How solid that line is.", "%", Part.Cover)
        g("artShadow", "Shadow", "A shadow under the cover art.", "dp", Part.Cover)

        // Settings pages
        hubChoice("artCorners", "Artwork corners", "Slight rounding keeps details in the corners of your covers.", listOf("Square", "Slight", "Round"),
            null, { Hub.artCorners }, { Hub.artCorners = it }, page = "library")
        hubChoice("barColor", "Mini player progress colour", "The thin progress line on the mini player.", listOf("Blue", "Red", "Black", "Green"),
            null, { Hub.barColor }, { Hub.barColor = it }, page = "library")
        hubToggle("vibrate", "Vibrate on speed change", "A tick when dragging the timeline knob switches to a finer speed.",
            null, { Hub.vibrate }, { Hub.vibrate = it }, page = "playback")
        hubChoice("albumTarget", "YouTube Music lookups open in", "Go to album, More by this artist and Search this song.",
            listOf("Dash Buddy", "YT Music", "Browser"), null, { Hub.albumTarget }, { Hub.albumTarget = it }, page = "getmusic")
        val sOn = { GlassSettings.base("s_on") == 1 }
        out += ToggleDef("s_on", "Glass Settings pages", "The cover and glass cards behind these Settings pages.", null, "app", false, always, null,
            { GlassSettings.base("s_on") == 1 }, { GlassSettings.set("s_on", if (it) 1 else 0) })
        gChoice("s_bg", "Background", "The current song's cover, or plain white.", listOf("Current cover", "Plain"), null, visible = sOn, page = "app")
        g("s_blur", "Background blur", "How soft the cover behind the cards is.", "dp", null, visible = sOn, page = "app")
        g("s_haze", "Milky layer", "A white film over the background. Higher is calmer and easier to read.", "%", null, visible = sOn, page = "app")
        g("s_swirl", "Colour swirl", "The moving cover colours over the background.", "%", null, visible = sOn, page = "app")
        g("s_frost", "Card blur", "How blurry the background looks through the cards.", "dp", null, visible = sOn, page = "app")
        g("s_shade", "Card shade", "How white the cards are. Higher is easier to read.", "%", null, visible = sOn, page = "app")
        g("s_shine", "Card shine", "The gleam across the cards.", "%", null, visible = sOn, page = "app")
        return out
    }
}

/* ------------------------------------------------------------------------------------------------
 * Presets: named snapshots of the whole Now Playing look.
 * ---------------------------------------------------------------------------------------------- */

class Preset(val name: String, val values: Map<String, Int>, val builtIn: Boolean = false)

object LookState {
    private val hubKeys = listOf(
        "npStyle", "coverTheme", "themePlay", "themeButtons", "themeSeek", "themeStrength", "playStrength", "seekStrength",
        "hideButtonLabels", "themeSpeed", "themeInvertPress", "playShadow", "themeLoudBoost", "pulseMode", "themeDetail",
    )
    private fun b(v: Boolean) = if (v) 1 else 0
    private fun hubGet(k: String): Int = when (k) {
        "npStyle" -> Hub.npStyle; "coverTheme" -> b(Hub.coverTheme); "themePlay" -> b(Hub.themePlay)
        "themeButtons" -> b(Hub.themeButtons); "themeSeek" -> b(Hub.themeSeek); "themeStrength" -> Hub.themeStrength
        "playStrength" -> Hub.playStrength; "seekStrength" -> Hub.seekStrength; "hideButtonLabels" -> b(Hub.hideButtonLabels)
        "themeSpeed" -> Hub.themeSpeed; "themeInvertPress" -> b(Hub.themeInvertPress); "playShadow" -> b(Hub.playShadow)
        "themeLoudBoost" -> Hub.themeLoudBoost; "pulseMode" -> Hub.pulseMode; "themeDetail" -> Hub.themeDetail
        else -> 0
    }
    private fun hubSet(k: String, v: Int) {
        when (k) {
            "npStyle" -> Hub.npStyle = v; "coverTheme" -> Hub.coverTheme = v != 0; "themePlay" -> Hub.themePlay = v != 0
            "themeButtons" -> Hub.themeButtons = v != 0; "themeSeek" -> Hub.themeSeek = v != 0; "themeStrength" -> Hub.themeStrength = v
            "playStrength" -> Hub.playStrength = v; "seekStrength" -> Hub.seekStrength = v; "hideButtonLabels" -> Hub.hideButtonLabels = v != 0
            "themeSpeed" -> Hub.themeSpeed = v; "themeInvertPress" -> Hub.themeInvertPress = v != 0; "playShadow" -> Hub.playShadow = v != 0
            "themeLoudBoost" -> Hub.themeLoudBoost = v; "pulseMode" -> Hub.pulseMode = v; "themeDetail" -> Hub.themeDetail = v
        }
    }
    private val hubDefaults = mapOf(
        "npStyle" to 0, "coverTheme" to 1, "themePlay" to 1, "themeButtons" to 1, "themeSeek" to 1, "themeStrength" to 100,
        "playStrength" to 150, "seekStrength" to 100, "hideButtonLabels" to 0, "themeSpeed" to 2, "themeInvertPress" to 1,
        "playShadow" to 1, "themeLoudBoost" to 0, "pulseMode" to 0, "themeDetail" to 0,
    )
    private val glassKeys get() = GlassSettings.spec.keys.filterNot { it.startsWith("s_") }

    fun snapshot(): Map<String, Int> = glassKeys.associateWith { GlassSettings.base(it) } + hubKeys.associateWith { hubGet(it) }

    fun defaults(): Map<String, Int> = glassKeys.associateWith { GlassSettings.spec[it]!![0] } + hubDefaults

    fun apply(values: Map<String, Int>) {
        val full = defaults() + values
        glassKeys.forEach { GlassSettings.set(it, full[it]!!) }
        hubKeys.forEach { hubSet(it, full[it]!!) }
    }

    fun resetLook() = apply(defaults())
}

object Presets {
    val list = mutableStateListOf<Preset>()
    var active by mutableStateOf("")

    private fun builtIns(): List<Preset> {
        val d = LookState.defaults()
        fun p(name: String, vararg kv: Pair<String, Int>) = Preset(name, d + kv.toMap(), builtIn = true)
        val white = 10; val black = 11
        val textWhite = TextLook.groups.flatMap { (g, _) -> listOf("t_${g}_col" to white) }.toTypedArray()
        return listOf(
            p("Flat"),
            p("Clear glass", "npStyle" to 1),
            p("Smoked glass", "npStyle" to 1, "bgHaze" to 40, "paneTint" to 30, "pageTint" to 30, "pageTintColor" to black,
                "barTint" to 45, "statusIcons" to 1, *textWhite),
            p("Neon", "npStyle" to 1, "bgHaze" to 12, "bgSat" to 220, "fieldBlend" to 3, "bgPattern" to 70, "seekGlow" to 70,
                "t_title_glow" to 12, "themeLoudBoost" to 150, "fillLevel" to 60, "fillWave" to 70, "thumbStyle" to 3),
        )
    }

    private fun file(ctx: Context) = java.io.File(ctx.filesDir, "presets.json")

    fun load(ctx: Context) {
        list.clear()
        list.addAll(builtIns())
        runCatching {
            val f = file(ctx)
            if (f.exists()) {
                val a = JSONArray(f.readText())
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val v = o.getJSONObject("v")
                    list += Preset(o.getString("name"), v.keys().asSequence().associateWith { v.getInt(it) })
                }
            }
        }.onFailure { DebugLog.log("ui", "presets failed to load: $it") }
        active = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).getString("look_preset", "") ?: ""
    }

    private fun persist(ctx: Context) {
        val a = JSONArray()
        list.filter { !it.builtIn }.forEach { p ->
            a.put(JSONObject().put("name", p.name).put("v", JSONObject(p.values)))
        }
        file(ctx).writeText(a.toString())
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putString("look_preset", active).apply()
    }

    fun byName(n: String) = list.firstOrNull { it.name == n }

    /** True when the look has been changed since the active preset was applied. */
    fun changed(): Boolean {
        val p = byName(active) ?: return false
        val now = LookState.snapshot()
        val want = LookState.defaults() + p.values
        return now.any { (k, v) -> want[k] != v }
    }

    /** The look (and preset name) from before the last Apply, for Undo. */
    var undo by mutableStateOf<Pair<Map<String, Int>, String>?>(null)

    fun apply(ctx: Context, p: Preset, remember: Boolean = false) {
        if (remember) undo = LookState.snapshot() to active
        LookState.apply(p.values); active = p.name; Hub.save(ctx); persist(ctx)
    }

    fun undoApply(ctx: Context) {
        val (v, name) = undo ?: return
        LookState.apply(v); active = name; undo = null; Hub.save(ctx); persist(ctx)
    }

    fun freeName(base: String): String {
        if (byName(base) == null) return base
        var i = 2
        while (byName("$base $i") != null) i++
        return "$base $i"
    }

    fun saveCurrent(ctx: Context, name: String) {
        val n = freeName(name.trim().ifBlank { "My look" })
        list += Preset(n, LookState.snapshot()); active = n; persist(ctx)
    }

    fun update(ctx: Context, p: Preset) {
        val i = list.indexOf(p); if (i < 0 || p.builtIn) return
        list[i] = Preset(p.name, LookState.snapshot()); active = p.name; persist(ctx)
    }

    fun rename(ctx: Context, p: Preset, name: String) {
        val i = list.indexOf(p); if (i < 0 || p.builtIn) return
        val n = if (name.trim() == p.name) p.name else freeName(name.trim().ifBlank { p.name })
        list[i] = Preset(n, p.values); if (active == p.name) active = n; persist(ctx)
    }

    fun duplicate(ctx: Context, p: Preset) { list += Preset(freeName(p.name + " copy"), p.values); persist(ctx) }

    fun delete(ctx: Context, p: Preset) {
        if (p.builtIn) return
        list.remove(p); if (active == p.name) active = ""; persist(ctx)
    }
}
