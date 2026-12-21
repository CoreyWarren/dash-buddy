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

    override fun onCreate() {
        super.onCreate()
        Stats.init(this)
        History.init(this)
        player = ExoPlayer.Builder(this)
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

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // A new song ends the loop; repeating the same song keeps it.
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) Hub.exitLoop()
                // Long lists are handed over in parts; add the next part before it runs out.
                runCatching { QueueOps.topUp(player) }
                listenedThisSong = 0L
                playCounted = false
                recordedId = ""
                scheduleHistory()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) Stats.saveIfDirty()
                scheduleHistory()
            }

            // Keep the last playback error, shown in Settings, so it can be traced.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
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
                // Items arrive from the screen without their file address; rebuild it from the id.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> {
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

        handler.post(loopWatch)
        handler.postDelayed(statTick, 15_000L)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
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
