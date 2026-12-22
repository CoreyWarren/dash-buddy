package com.coreywarren.dashbuddy

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class LoopMode { Idle, SetB, Loop }

/**
 * Shared state between the screen and the playback service (same process).
 * The service reads the loop points to keep playback inside A–B, even with the screen off.
 */
object Hub {
    const val SKIP_MS = 10_000L

    var mode by mutableStateOf(LoopMode.Idle)
    var a by mutableStateOf<Long?>(null)
    var b by mutableStateOf<Long?>(null)

    // Count-in settings (saved)
    var ciN by mutableIntStateOf(0)
    var bpm by mutableIntStateOf(100)
    var ciEvery by mutableStateOf(false)
    var vibrate by mutableStateOf(true)

    /** Artwork corners: 0 = square, 1 = slight, 2 = round. Slight keeps details in the corners. */
    var artCorners by mutableIntStateOf(1)

    /** Where "Go to album" opens: 0 = Dash Buddy, 1 = YouTube Music app, 2 = browser. */
    var albumTarget by mutableIntStateOf(0)

    /** Mini player progress colour: 0 = blue, 1 = red, 2 = black, 3 = green. */
    var barColor by mutableIntStateOf(0)

    /** Colour Now Playing's buttons from the song's cover art. */
    var coverTheme by mutableStateOf(true)
    /** Which parts take the colours. */
    var themePlay by mutableStateOf(true)
    var themeButtons by mutableStateOf(true)
    var themeSeek by mutableStateOf(true)
    /** Colour strength in percent (25 to 200). */
    var themeStrength by mutableIntStateOf(100)
    /** The Play button's own colour strength, in percent (25 to 300). */
    var playStrength by mutableIntStateOf(150)
    /** The seek bar's own colour strength, in percent (25 to 500). */
    var seekStrength by mutableIntStateOf(100)
    /** Show only icons (no words) on Shuffle, Repeat, Queue and Playlist. */
    var hideButtonLabels by mutableStateOf(false)
    /** Gradient drift: 0 off, 1 slow, 2 normal, 3 fast. */
    var themeSpeed by mutableIntStateOf(2)
    /** Show the cover's opposite colours while a button is held down. */
    var themeInvertPress by mutableStateOf(true)
    /** Soft shadow under the play/pause symbol. */
    var playShadow by mutableStateOf(true)
    /** How much louder parts of the music strengthen the colours, in percent (0 = off). */
    var themeLoudBoost by mutableIntStateOf(0)
    /** What the pulse follows: 0 = the beat (rhythm tracker), 1 = plain loudness. */
    var pulseMode by mutableIntStateOf(0)
    /** Colour pattern detail: 0 calm, 1 medium, 2 busy. */
    var themeDetail by mutableIntStateOf(0)
    /** Now Playing look: 0 flat, 1 glass. */
    var npStyle by mutableIntStateOf(0)
    fun barColorValue() = when (barColor) { 1 -> Pal.Red; 2 -> Pal.Ink; 3 -> Pal.Green; else -> Pal.Blue }
    fun thumbRadius() = when (artCorners) { 0 -> 0; 1 -> 4; else -> 10 }
    fun bigRadius() = when (artCorners) { 0 -> 0; 1 -> 6; else -> 16 }

    // Count-in progress
    var countShown by mutableIntStateOf(0)
    var counting by mutableStateOf(false)

    private val main = Handler(Looper.getMainLooper())
    private var tone: ToneGenerator? = null
    private var step: Runnable? = null

    /** Plays [ciN] clicks at [bpm], accenting the first, then runs [then]. */
    fun countIn(then: () -> Unit) {
        cancelCount()
        if (ciN <= 0) { then(); return }
        val gen = tone ?: runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull()
        tone = gen
        var k = ciN
        val interval = 60_000L / bpm.coerceIn(20, 300)
        counting = true
        val r = object : Runnable {
            override fun run() {
                if (k == 0) {
                    countShown = 0; counting = false; step = null
                    then()
                    return
                }
                countShown = k
                gen?.startTone(if (k == ciN) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 70)
                k--
                main.postDelayed(this, interval)
            }
        }
        step = r
        r.run()
    }

    fun cancelCount() {
        step?.let { main.removeCallbacks(it) }
        step = null
        counting = false
        countShown = 0
    }

    fun exitLoop() {
        mode = LoopMode.Idle; a = null; b = null
        cancelCount()
    }

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
        ciN = p.getInt("ciN", 0)
        bpm = p.getInt("bpm", 100)
        ciEvery = p.getBoolean("ciEvery", false)
        vibrate = p.getBoolean("vibrate", true)
        artCorners = p.getInt("artCorners", 1)
        albumTarget = p.getInt("albumTarget", 0)
        barColor = p.getInt("barColor", 0)
        coverTheme = p.getBoolean("coverTheme", true)
        themePlay = p.getBoolean("themePlay", true)
        themeButtons = p.getBoolean("themeButtons", true)
        themeSeek = p.getBoolean("themeSeek", true)
        themeStrength = p.getInt("themeStrength", 100)
        playStrength = p.getInt("playStrength", 150)
        seekStrength = p.getInt("seekStrength", 100)
        hideButtonLabels = p.getBoolean("hideButtonLabels", false)
        themeSpeed = p.getInt("themeSpeed", 2)
        themeInvertPress = p.getBoolean("themeInvertPress", true)
        playShadow = p.getBoolean("playShadow", true)
        themeLoudBoost = p.getInt("themeLoudBoost", 0)
        pulseMode = p.getInt("pulseMode", 0)
        themeDetail = p.getInt("themeDetail", 0)
        npStyle = p.getInt("npStyle", 0)
        GlassSettings.load(p)
        // Status bar icons now follow the song by default (once, for settings saved before that).
        if (!p.getBoolean("statusAuto", false)) { GlassSettings.set("statusIcons", 0); p.edit().putBoolean("statusAuto", true).apply() }
        Presets.load(ctx)
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("dash", Context.MODE_PRIVATE).edit()
            .putInt("ciN", ciN).putInt("bpm", bpm)
            .putBoolean("ciEvery", ciEvery).putBoolean("vibrate", vibrate)
            .putInt("artCorners", artCorners)
            .putInt("albumTarget", albumTarget)
            .putInt("barColor", barColor)
            .putBoolean("coverTheme", coverTheme)
            .putBoolean("themePlay", themePlay)
            .putBoolean("themeButtons", themeButtons)
            .putBoolean("themeSeek", themeSeek)
            .putInt("themeStrength", themeStrength)
            .putInt("playStrength", playStrength)
            .putInt("seekStrength", seekStrength)
            .putBoolean("hideButtonLabels", hideButtonLabels)
            .putInt("themeSpeed", themeSpeed)
            .putBoolean("themeInvertPress", themeInvertPress)
            .putBoolean("playShadow", playShadow)
            .putInt("themeLoudBoost", themeLoudBoost)
            .putInt("pulseMode", pulseMode)
            .putInt("themeDetail", themeDetail)
            .putInt("npStyle", npStyle)
            .also { GlassSettings.save(it) }
            .apply()
    }
}
