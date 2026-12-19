package com.watermelon.playback.nativebackend

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.watermelon.common.playback.PlaybackBackendAvailability
import com.watermelon.common.playback.PlaybackBackendId
import com.watermelon.common.playback.PlaybackBackendStatus
import com.watermelon.common.playback.PlaybackFailure
import com.watermelon.common.playback.PlaybackTrackInfo
import com.watermelon.common.playback.PlaybackTracks
import com.watermelon.common.util.FileLogger
import com.watermelon.rustnativebridge.JnaPlaybackNativeBridge
import com.watermelon.rustnativebridge.NativePlaybackJni
import com.watermelon.rustnativebridge.NativePlaybackSnapshot
import com.watermelon.rustnativebridge.PlaybackNativeBridgePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Phase 7 experimental Rust-native playback backend.
 *
 * Real native decode path: AMediaExtractor/AMediaCodec in Rust/C shim.
 * Audio is decoded natively to PCM and rendered via AudioTrack.
 * Video is decoded natively to an ANativeWindow surface when attached.
 *
 * This backend is experimental and local-only. It is never selected unless the
 * playback experimental gate is enabled and the native library is available.
 */
@OptIn(UnstableApi::class)
class RustNativePlaybackBackend(
    private val context: Context,
    private val bridge: PlaybackNativeBridgePort = JnaPlaybackNativeBridge(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "wm-rust-playback") }

    private val _state = MutableStateFlow(com.watermelon.common.model.PlaybackState.Idle)
    val playbackState: StateFlow<com.watermelon.common.model.PlaybackState> = _state.asStateFlow()
    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()
    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()
    private val _bufferedMs = MutableStateFlow(0L)
    val bufferedPositionMs: StateFlow<Long> = _bufferedMs.asStateFlow()
    private val _tracks = MutableStateFlow(PlaybackTracks())
    val tracks: StateFlow<PlaybackTracks> = _tracks.asStateFlow()
    private val _status = MutableStateFlow(
        PlaybackBackendStatus(
            selectedBackend = PlaybackBackendId.RUST_NATIVE,
            effectiveBackend = PlaybackBackendId.RUST_NATIVE,
            availability = PlaybackBackendAvailability.AVAILABLE,
            reason = "rust_native_experimental",
        )
    )
    val status: StateFlow<PlaybackBackendStatus> = _status.asStateFlow()

    @Volatile private var sessionHandle: Long = 0L
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var audioJob: Job? = null
    @Volatile private var pollJob: Job? = null
    @Volatile private var windowPtr: Long = 0L
    @Volatile private var currentUri: String? = null
    @Volatile private var prepared = false
    @Volatile private var released = false
    @Volatile private var playRequested = false

    private var player: RustNativeSimplePlayer? = null

    fun getOrCreatePlayer(): Player {
        val existing = player
        if (existing != null) return existing
        val created = RustNativeSimplePlayer()
        player = created
        return created
    }

    fun prepare(uri: String, startPositionMs: Long = 0L) {
        if (released) return
        runCatching { releaseSessionOnly() }
        currentUri = uri
        _state.value = com.watermelon.common.model.PlaybackState.Buffering
        _positionMs.value = startPositionMs.coerceAtLeast(0L)
        _durationMs.value = 0L
        executor.execute {
            try {
                val handle = bridge.createPlayback()
                if (handle == 0L) {
                    fail("NATIVE_CREATE_FAILED", "Failed to create native playback session")
                    return@execute
                }
                sessionHandle = handle
                val rc = openSource(handle, uri)
                if (rc != 0) {
                    fail("NATIVE_PREPARE_FAILED", "Native prepare failed ($rc) for $uri")
                    return@execute
                }
                prepared = true
                val snap = bridge.getPlaybackSnapshot(handle)
                if (snap != null) applySnapshot(snap)
                if (startPositionMs > 0) {
                    bridge.seekPlayback(handle, startPositionMs)
                }
                startPolling()
                _state.value = com.watermelon.common.model.PlaybackState.Ready
                invalidatePlayer()
                FileLogger.i("RustPlayback", "prepared uri=$uri duration=${_durationMs.value}ms")
            } catch (t: Throwable) {
                FileLogger.e("RustPlayback", "prepare failed", t)
                fail("NATIVE_PREPARE_EXCEPTION", t.message ?: "Native playback prepare failed")
            }
        }
    }

    private fun openSource(handle: Long, uri: String): Int {
        val parsed = runCatching { Uri.parse(uri) }.getOrNull()
        val scheme = parsed?.scheme?.lowercase()
        return if (scheme == null || scheme == "file") {
            val path = parsed?.path ?: uri
            bridge.preparePlaybackPath(handle, path)
        } else if (scheme == "content") {
            val resolver = context.contentResolver
            val afd = resolver.openAssetFileDescriptor(parsed, "r")
                ?: resolver.openFileDescriptor(parsed, "r")?.let { pfd ->
                    android.content.res.AssetFileDescriptor(pfd, 0, android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH)
                }
            if (afd == null) {
                val path = parsed.path
                if (!path.isNullOrBlank() && File(path).exists()) {
                    bridge.preparePlaybackPath(handle, path)
                } else {
                    -1
                }
            } else {
                afd.use {
                    val fd = it.parcelFileDescriptor.detachFd()
                    val offset = it.startOffset
                    val len = if (it.length >= 0) it.length else android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH
                    bridge.preparePlaybackFd(handle, fd, offset, len)
                }
            }
        } else {
            val path = parsed?.path
            if (!path.isNullOrBlank() && File(path).exists()) bridge.preparePlaybackPath(handle, path) else -1
        }
    }

    fun play() {
        if (released || !prepared) return
        playRequested = true
        val h = sessionHandle
        if (h != 0L) bridge.playPlayback(h)
        ensureAudioPump()
        _state.value = com.watermelon.common.model.PlaybackState.Playing
        invalidatePlayer()
    }

    fun pause() {
        playRequested = false
        val h = sessionHandle
        if (h != 0L) bridge.pausePlayback(h)
        _state.value = com.watermelon.common.model.PlaybackState.Paused
        runCatching { audioTrack?.pause() }
        invalidatePlayer()
    }

    fun seekTo(positionMs: Long) {
        val h = sessionHandle
        if (h == 0L) return
        val clamped = positionMs.coerceAtLeast(0L)
        bridge.seekPlayback(h, clamped)
        _positionMs.value = clamped
        invalidatePlayer()
    }

    fun setSpeed(speed: Float) {
        val h = sessionHandle
        if (h == 0L) return
        val clamped = speed.coerceIn(0.25f, 4.0f)
        bridge.setPlaybackSpeed(h, (clamped * 1000f).toInt())
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val t = audioTrack ?: return
                t.playbackParams = t.playbackParams.setSpeed(clamped)
            }
        }
        invalidatePlayer()
    }

    fun attachSurface(surface: Surface?) {
        val h = sessionHandle
        if (h == 0L) return
        detachSurfaceInternal()
        if (surface == null) return
        runCatching {
            val ptr = NativePlaybackJni.acquireWindow(surface)
            if (ptr != 0L) {
                windowPtr = ptr
                bridge.attachPlaybackWindow(h, ptr)
            }
        }.onFailure {
            FileLogger.w("RustPlayback", "attachSurface failed: ${it.message}")
        }
    }

    fun detachSurface() {
        detachSurfaceInternal()
        val h = sessionHandle
        if (h != 0L) runCatching { bridge.detachPlaybackWindow(h) }
    }

    private fun detachSurfaceInternal() {
        val ptr = windowPtr
        windowPtr = 0L
        if (ptr != 0L) runCatching { NativePlaybackJni.releaseWindow(ptr) }
    }

    fun release() {
        if (released) return
        released = true
        playRequested = false
        runCatching { releaseSessionOnly() }
        scope.cancel()
        executor.shutdown()
        _state.value = com.watermelon.common.model.PlaybackState.Idle
        invalidatePlayer()
    }

    private fun releaseSessionOnly() {
        pollJob?.cancel(); pollJob = null
        audioJob?.cancel(); audioJob = null
        runCatching { audioTrack?.pause() }
        runCatching { audioTrack?.flush() }
        runCatching { audioTrack?.release() }
        audioTrack = null
        detachSurfaceInternal()
        val h = sessionHandle
        sessionHandle = 0L
        prepared = false
        if (h != 0L) runCatching { bridge.releasePlayback(h) }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && !released) {
                val h = sessionHandle
                if (h != 0L) {
                    val snap = runCatching { bridge.getPlaybackSnapshot(h) }.getOrNull()
                    if (snap != null) applySnapshot(snap)
                }
                delay(250)
            }
        }
    }

    private fun ensureAudioPump() {
        if (audioJob?.isActive == true) return
        audioJob = scope.launch(Dispatchers.Default) {
            val buffer = ByteArray(8192)
            while (isActive && !released) {
                val h = sessionHandle
                if (h == 0L || !playRequested) {
                    delay(20)
                    continue
                }
                val chunk = runCatching { bridge.readPlaybackAudio(h, buffer, buffer.size) }.getOrNull()
                if (chunk == null || chunk.bytesRead <= 0) {
                    delay(10)
                    continue
                }
                val track = ensureAudioTrack() ?: continue
                runCatching {
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                    var written = 0
                    while (written < chunk.bytesRead) {
                        val n = track.write(buffer, written, chunk.bytesRead - written)
                        if (n <= 0) break
                        written += n
                    }
                }
            }
        }
    }

    private fun ensureAudioTrack(): AudioTrack? {
        val existing = audioTrack
        val snap = sessionHandle.takeIf { it != 0L }?.let { runCatching { bridge.getPlaybackSnapshot(it) }.getOrNull() }
        val sr = (snap?.sampleRate ?: 44100).takeIf { it > 0 } ?: 44100
        val ch = (snap?.channelCount ?: 2).takeIf { it > 0 } ?: 2
        val channelMask = if (ch <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(sr, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (existing != null) return existing
        val bufSize = max(minBuf, sr / 2)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return null
        audioTrack = track
        return track
    }

    private fun applySnapshot(snap: NativePlaybackSnapshot) {
        if (snap.durationMs > 0) _durationMs.value = snap.durationMs
        if (snap.positionMs >= 0) _positionMs.value = snap.positionMs
        _bufferedMs.value = max(snap.bufferedMs, snap.positionMs)
        _tracks.value = PlaybackTracks(
            audio = if (snap.audioTracks > 0) (0 until snap.audioTracks).map {
                PlaybackTrackInfo(id = it.toString(), group = "audio", label = "Audio track ${it + 1}", isSelected = it == snap.selectedAudioTrack)
            } else if (snap.hasAudio) listOf(PlaybackTrackInfo("0", "audio", "Default audio", isSelected = true)) else emptyList(),
            subtitles = emptyList(),
        )
        if (snap.ended && playRequested) {
            playRequested = false
            _state.value = com.watermelon.common.model.PlaybackState.Ended
            invalidatePlayer()
        }
        if (snap.errorCode != 0 && snap.state == 7) {
            fail("NATIVE_ERROR_${snap.errorCode}", snap.message ?: "Native playback error")
        }
    }

    private fun fail(category: String, message: String) {
        FileLogger.e("RustPlayback", "$category: $message")
        _status.value = _status.value.copy(
            availability = PlaybackBackendAvailability.UNSUPPORTED,
            reason = category,
            lastFailure = PlaybackFailure(category, message, recoverable = false),
        )
        _state.value = com.watermelon.common.model.PlaybackState.Error(message)
        playRequested = false
        invalidatePlayer()
    }

    private fun invalidatePlayer() {
        val p = player ?: return
        mainHandler.post { p.invalidateState() }
    }

    @OptIn(UnstableApi::class)
    private inner class RustNativeSimplePlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        init { invalidateState() }

        fun invalidateState() { invalidateState { buildState() } }

        private fun buildState(): State {
            val s = _state.value
            val ended = s is com.watermelon.common.model.PlaybackState.Ended
            val ready = prepared || s is com.watermelon.common.model.PlaybackState.Ready || s is com.watermelon.common.model.PlaybackState.Playing || s is com.watermelon.common.model.PlaybackState.Paused
            val playbackState = when (s) {
                is com.watermelon.common.model.PlaybackState.Idle -> Player.STATE_IDLE
                is com.watermelon.common.model.PlaybackState.Buffering -> Player.STATE_BUFFERING
                is com.watermelon.common.model.PlaybackState.Ended -> Player.STATE_ENDED
                is com.watermelon.common.model.PlaybackState.Error -> Player.STATE_IDLE
                else -> if (ready) Player.STATE_READY else Player.STATE_IDLE
            }
            val constraints = Commands.Builder()
                .addAll(
                    COMMAND_PLAY_PAUSE,
                    COMMAND_PREPARE,
                    COMMAND_STOP,
                    COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    COMMAND_SEEK_TO_DEFAULT_POSITION,
                    COMMAND_SET_SPEED_AND_PITCH,
                    COMMAND_GET_CURRENT_MEDIA_ITEM,
                    COMMAND_GET_TIMELINE,
                    COMMAND_GET_MEDIA_ITEMS_METADATA,
                    COMMAND_RELEASE,
                ).build()
            val item = currentUri?.let {
                MediaItem.Builder().setUri(it).setMediaId(it).setMediaMetadata(MediaMetadata.Builder().build()).build()
            }
            val builder = State.Builder()
                .setAvailableCommands(constraints)
                .setPlaybackState(playbackState)
                .setPlayWhenReady(playRequested, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setIsLoading(s is com.watermelon.common.model.PlaybackState.Buffering)
                .setContentPositionMs(_positionMs.value)
                .setTotalBufferedDurationMs(_bufferedMs.value)
                .setPlayerError((s as? com.watermelon.common.model.PlaybackState.Error)?.let {
                    PlaybackException(it.message, null, PlaybackException.ERROR_CODE_UNSPECIFIED)
                })
            if (item != null) {
                builder.setPlaylist(listOf(MediaItemData.Builder("native").setMediaItem(item).setDurationUs(if (_durationMs.value > 0) _durationMs.value * 1000 else C.TIME_UNSET).setIsSeekable(true).build()))
                builder.setCurrentMediaItemIndex(0)
            } else {
                builder.setPlaylist(emptyList())
            }
            return builder.build()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = submit { if (playWhenReady) this@RustNativePlaybackBackend.play() else this@RustNativePlaybackBackend.pause() }
        override fun handlePrepare(): ListenableFuture<*> = submit { val uri = currentUri; if (uri != null && !prepared) this@RustNativePlaybackBackend.prepare(uri, _positionMs.value) }
        override fun handleStop(): ListenableFuture<*> = submit { this@RustNativePlaybackBackend.pause(); this@RustNativePlaybackBackend.seekTo(0) }
        override fun handleRelease(): ListenableFuture<*> = submit { this@RustNativePlaybackBackend.release() }
        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> = submit { this@RustNativePlaybackBackend.seekTo(positionMs) }
        override fun handleSetPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters): ListenableFuture<*> = submit { this@RustNativePlaybackBackend.setSpeed(playbackParameters.speed) }

        private fun submit(block: () -> Unit): ListenableFuture<*> = Futures.submit({ block(); invalidateState() }, executor)
    }
}
