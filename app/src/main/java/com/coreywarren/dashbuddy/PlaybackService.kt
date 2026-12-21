package com.coreywarren.dashbuddy

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Plays music in the background with lock-screen and Bluetooth controls.
 * Also keeps playback inside the A–B loop and runs the count-in before repeats.
 */
class PlaybackService : MediaSessionService() {
    companion object {
        /** The running player, for the debug log. */
        var current: ExoPlayer? = null
    }

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val handler = Handler(Looper.getMainLooper())

    private val loopWatch = object : Runnable {
        override fun run() {
            val a = Hub.a
            val b = Hub.b
            if (Hub.mode == LoopMode.Loop && a != null && b != null && player.isPlaying && player.currentPosition >= b) {
                if (Hub.ciEvery && Hub.ciN > 0) {
                    player.pause()
                    player.seekTo(a)
                    Hub.countIn { player.play() }
                } else {
                    player.seekTo(a)
                }
            }
            handler.postDelayed(this, if (Hub.mode == LoopMode.Loop) 8L else 200L)
        }
    }

    // Listening time: counted in 15-second steps. A play counts once you've listened 30 seconds
    // (or half of a very short song).
    private var listenedThisSong = 0L
    private var playCounted = false
    private var ticks = 0
    private val statTick = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                val id = player.currentMediaItem?.mediaId.orEmpty()
                listenedThisSong += 15
                val dur = player.duration
                val needed = if (dur > 0) minOf(30L, dur / 2000) else 30L
                val count = !playCounted && listenedThisSong >= needed
                if (count) playCounted = true
                Stats.add(id, 15, count)
                if (++ticks % 4 == 0) Stats.saveIfDirty()
            }
            handler.postDelayed(this, 15_000L)
        }
    }

    // A song goes into Recently played once it has played for 10 seconds.
    private var recordedId = ""
    private val recordHistory = Runnable {
        val id = player.currentMediaItem?.mediaId.orEmpty()
        if (player.isPlaying && id.isNotEmpty() && id != recordedId) { recordedId = id; History.add(id) }
    }
    private fun scheduleHistory() {
        handler.removeCallbacks(recordHistory)
        if (player.isPlaying && player.currentMediaItem?.mediaId != recordedId) handler.postDelayed(recordHistory, 10_000L)
    }

    // Where you were, saved every few seconds and on every change, so after an update or a crash
    // the app comes back with the same song at about the same time, paused and ready.
    private val saveTick = object : Runnable {
        override fun run() {
            if (player.isPlaying) Resume.save(this@PlaybackService, player)
            handler.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Stats.init(this)
        History.init(this)
        // The audio also passes through LoudnessSink, which measures how loud the music is
        // (for the colours that pulse with the music). It doesn't change the sound.
        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(androidx.media3.exoplayer.audio.TeeAudioProcessor(LoudnessSink)))
                    .build()
        }
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        current = player
        DebugLog.log("svc", "player service created")
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { DebugLog.log("svc", "state -> " + DebugLog.stateName(state) + " · " + DebugLog.describe(player)) }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val why = when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "user"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio focus lost"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "headphones/Bluetooth disconnected"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "remote"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "end of song"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "suppressed too long"
                    else -> "reason $reason"
                }
                DebugLog.log("svc", "playWhenReady -> $playWhenReady ($why)")
            }
            override fun onPlaybackSuppressionReasonChanged(reason: Int) { DebugLog.log("svc", "suppression -> $reason") }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                DebugLog.log("svc", "queue changed: ${timeline.windowCount} songs (reason $reason)")
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                DebugLog.log("svc", "jump ${oldPosition.positionMs} -> ${newPosition.positionMs} (reason $reason)")
            }
        })
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // A new song ends the loop; repeating the same song keeps it.
                DebugLog.log("svc", "song -> ${mediaItem?.mediaMetadata?.title} (reason $reason) id=${mediaItem?.mediaId?.takeLast(70)}")
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) Hub.exitLoop()
                // Long lists are handed over in parts; add the next part before it runs out.
                runCatching { QueueOps.topUp(player) }
                listenedThisSong = 0L
                playCounted = false
                Resume.save(this@PlaybackService, player)
                recordedId = ""
                scheduleHistory()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) { Stats.saveIfDirty(); Resume.save(this@PlaybackService, player); Loudness.level = 0f; Rhythm.pulse = 0f }
                scheduleHistory()
            }

            // Keep the last playback error, shown in Settings, so it can be traced.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                DebugLog.log("svc", "PLAYER ERROR " + error.errorCodeName + ": " + generateSequence(error as Throwable) { it.cause }.joinToString(" <- ") { it.toString() })
                runCatching {
                    java.io.File(filesDir, "crash.txt").writeText(
                        java.util.Date().toString() + " · playback error · Dash Buddy " +
                            runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() +
                            "\nSong: " + player.currentMediaItem?.mediaId.orEmpty() + "\n" +
                            android.util.Log.getStackTraceString(error)
                    )
                }
            }
        })

        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java)
        val open = PendingIntent.getActivity(
            this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    DebugLog.log("svc", "connection from ${controller.packageName}")
                    return super.onConnect(session, controller)
                }
                override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
                    DebugLog.log("svc", "disconnected: ${controller.packageName}")
                }
                // Items arrive from the screen without their file address; rebuild it from the id.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> {
                    DebugLog.log("svc", "add items from ${controller.packageName}: ${mediaItems.size} (no title: ${mediaItems.count { it.mediaMetadata.title == null }}, no address: ${mediaItems.count { it.localConfiguration == null }})")
                    val byUri = if (mediaItems.any { it.mediaMetadata.title == null }) Library.tracks.associateBy { it.uri } else emptyMap()
                    val resolved = mediaItems.map { item ->
                        // Songs that arrive without their details get them back from the library.
                        val known = if (item.mediaMetadata.title == null) byUri[item.mediaId] else null
                        when {
                            known != null -> known.toItem()
                            item.localConfiguration != null -> item
                            else -> item.buildUpon().setUri(Uri.parse(item.mediaId)).build()
                        }
                    }.toMutableList()
                    return Futures.immediateFuture(resolved)
                }
            })
            .build()

        // Pick up where you left off if the app was closed, updated or crashed.
        runCatching { Resume.restore(this, player) }.onFailure { DebugLog.log("svc", "resume failed: $it") }
        handler.postDelayed(saveTick, 5_000L)
        handler.post(loopWatch)
        handler.postDelayed(statTick, 15_000L)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        DebugLog.log("svc", "app swiped away; playing=${session?.player?.playWhenReady}")
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        DebugLog.log("svc", "player service destroyed")
        current = null
        runCatching { Resume.save(this, player) }
        handler.removeCallbacks(saveTick)
        handler.removeCallbacks(loopWatch)
        handler.removeCallbacks(statTick)
        Stats.saveIfDirty()
        Hub.cancelCount()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
