package com.watermelon.playback.service

import androidx.annotation.OptIn
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.watermelon.common.util.FileLogger
import java.io.File
import java.io.FileOutputStream

/**
 * The single source of truth for playback. Owns the ExoPlayer and a MediaSession.
 * Survives Activity death so background audio continues. Media3's MediaSessionService
 * auto-generates the MediaStyle notification (thumbnail, title, play/pause, skip, seekbar)
 * from the session — no manual notification code required for the basics.
 *
 * The Activity connects to this service through a MediaController (see PlaybackConnection),
 * controlling the same player whether on-screen, in PiP, or backgrounded.
 *
 * Issue 15 (service), Issue 14 (notification), Issues 19-21 (tap -> player).
 */
@OptIn(UnstableApi::class)
class WatermelonPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val useRustNative = com.watermelon.playback.nativebackend.PlaybackBackendRuntime.resolve() ==
            com.watermelon.common.playback.PlaybackBackendId.RUST_NATIVE
        FileLogger.i("Service", "onCreate — building player + MediaSession (backend=${if (useRustNative) "rust_native" else "media3"})")

        val player: Player = if (useRustNative) {
            runCatching {
                val backend = com.watermelon.playback.nativebackend.PlaybackBackendRuntime.getOrCreateNativeBackend(this)
                backend.getOrCreatePlayer()
            }.getOrElse {
                FileLogger.e("Service", "Rust native backend unavailable, falling back to Media3", it)
                buildMedia3Player()
            }
        } else {
            buildMedia3Player()
        }

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                FileLogger.diagnostic("Playback", "player_state", playbackState.toLong())
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                FileLogger.diagnostic("Playback", "is_playing", if (isPlaying) 1L else 0L)
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                FileLogger.diagnostic("Playback", "player_error_code", error.errorCode.toLong())
                FileLogger.e("Playback", "player error", error)
            }
        })
        if (player is ExoPlayer) {
            player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                override fun onDroppedVideoFrames(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    droppedFrames: Int, elapsedMs: Long
                ) {
                    FileLogger.diagnostic("Playback", "dropped_video_frames", droppedFrames.toLong())
                }
                override fun onAudioUnderrun(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long
                ) {
                    FileLogger.diagnostic("Playback", "audio_underrun_ms", elapsedSinceLastFeedMs)
                }
            })
        }

        // Tapping the notification opens the app and routes to the player screen.
        // The launch intent carries a flag the Activity reads to navigate to player.
        // Two launcher entries exist; notifications must always open the player shell.
        val sessionActivityPendingIntent = Intent(Intent.ACTION_MAIN)
            .setClassName(packageName, "com.watermelon.app.MainActivity")
            .apply {
                putExtra(EXTRA_OPEN_PLAYER, true)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            .let { launchIntent ->
                PendingIntent.getActivity(
                    this, 0, launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

        mediaSession = MediaSession.Builder(this, player)
            .setCallback(MediaSessionCallback(onScreenshot = { captureCurrentFrame(player) }))
            .apply { sessionActivityPendingIntent?.let { setSessionActivity(it) } }
            .build()

        FileLogger.i("Service", "MediaSession ready")
    }

    private fun buildMedia3Player(): ExoPlayer {
        return ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    /**
     * Grabs the frame at the player's current position and saves it as a PNG, for the
     * [MediaSessionCallback.CMD_SCREENSHOT] custom command (e.g. external session
     * controllers). This mirrors the capture technique used by the in-app screenshot
     * button (frame extraction via [MediaMetadataRetriever]), independently implemented
     * here since this module has no dependency on the UI layer.
     *
     * Returns the saved image's content URI (API 29+) or absolute file path (below API 29)
     * as a string, or null if nothing could be captured.
     */
    private fun captureCurrentFrame(player: Player): String? {
        val uri = player.currentMediaItem?.localConfiguration?.uri ?: return null
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        return runCatching {
            val retriever = MediaMetadataRetriever()
            val bitmap = try {
                retriever.setDataSource(this, uri)
                retriever.getFrameAtTime(positionMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } finally {
                retriever.release()
            } ?: return null

            // Recycle on every exit path. The early `return null`s below (failed insert,
            // null output stream) previously skipped the single recycle() call after this
            // block, leaking the decoded frame's native buffer until the next GC.
            try {
                val filename = "watermelon_${System.currentTimeMillis()}.png"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Watermelon/Screenshots")
                    }
                    val imageUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: return null
                    contentResolver.openOutputStream(imageUri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: return null
                    imageUri.toString()
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "Watermelon/Screenshots"
                    ).apply { mkdirs() }
                    val file = File(dir, filename)
                    FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    file.absolutePath
                }
            } finally {
                bitmap.recycle()
            }
        }.onFailure {
            FileLogger.e("Service", "screenshot capture failed", it)
        }.getOrNull()
    }

    /**
     * When the app task is removed (swiped away), keep the service (and its notification)
     * alive as long as a media item is loaded — whether playing or paused — so the user can
     * resume from the notification or by reopening the app. Only stop the service if nothing
     * is loaded at all, since a session with no media is a dangling notification with nothing
     * to show.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || player.mediaItemCount == 0) {
            FileLogger.i("Service", "onTaskRemoved — nothing loaded, stopping service")
            stopSelf()
        } else {
            FileLogger.i("Service",
                "onTaskRemoved — media loaded (playWhenReady=${player.playWhenReady}), keeping service alive")
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        FileLogger.i("Service", "onDestroy — releasing session + player")
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "com.watermelon.OPEN_PLAYER"
    }
}
