package com.watermelon.common.playback

import com.watermelon.common.model.PlaybackState
import kotlinx.coroutines.flow.StateFlow

enum class PlaybackBackendId(val storageId: String) {
    MEDIA3("media3"),
    RUST_NATIVE("rust_native");

    companion object {
        fun fromStorageId(value: String?): PlaybackBackendId? = when (value?.trim()?.lowercase()) {
            MEDIA3.storageId, "android", "exoplayer" -> MEDIA3
            RUST_NATIVE.storageId, "rust" -> RUST_NATIVE
            else -> null
        }
    }
}

enum class PlaybackBackendPreference(val storageId: String) {
    AUTOMATIC("automatic"),
    MEDIA3("media3"),
    RUST_NATIVE("rust_native");

    companion object {
        fun fromStorageId(value: String?): PlaybackBackendPreference = when (value?.trim()?.lowercase()) {
            MEDIA3.storageId -> MEDIA3
            RUST_NATIVE.storageId, "rust" -> RUST_NATIVE
            else -> AUTOMATIC
        }
    }
}

enum class PlaybackBackendAvailability {
    AVAILABLE,
    DISABLED,
    UNSUPPORTED,
    NATIVE_LIBRARY_UNAVAILABLE,
    ABI_INCOMPATIBLE,
    EXPERIMENTAL_GATE_DISABLED,
    OPERATION_UNSUPPORTED,
}

data class PlaybackTrackInfo(
    val id: String,
    val group: String,
    val label: String? = null,
    val language: String? = null,
    val mimeType: String? = null,
    val isSelected: Boolean = false,
    val isSupported: Boolean = true,
)

data class PlaybackTracks(
    val audio: List<PlaybackTrackInfo> = emptyList(),
    val subtitles: List<PlaybackTrackInfo> = emptyList(),
)

data class PlaybackFailure(
    val category: String,
    val message: String,
    val recoverable: Boolean = false,
)

data class PlaybackBackendStatus(
    val requestedPreference: PlaybackBackendPreference = PlaybackBackendPreference.AUTOMATIC,
    val selectedBackend: PlaybackBackendId = PlaybackBackendId.MEDIA3,
    val effectiveBackend: PlaybackBackendId = PlaybackBackendId.MEDIA3,
    val availability: PlaybackBackendAvailability = PlaybackBackendAvailability.AVAILABLE,
    val reason: String? = null,
    val decoderPath: String? = null,
    val lastFailure: PlaybackFailure? = null,
)

interface PlaybackBackend {
    val id: PlaybackBackendId
    val playbackState: StateFlow<PlaybackState>
    val currentPositionMs: StateFlow<Long>
    val durationMs: StateFlow<Long>
    val bufferedPositionMs: StateFlow<Long>
    val isBuffering: StateFlow<Boolean>
    val tracks: StateFlow<PlaybackTracks>
    val status: StateFlow<PlaybackBackendStatus>

    fun prepare(uri: String, startPositionMs: Long = 0L)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun setVolume(volume: Float)
    fun selectAudioTrack(trackId: String?)
    fun selectSubtitleTrack(trackId: String?)
    fun attachVideoSurface(surface: Any?)
    fun detachVideoSurface()
    fun release()
}
