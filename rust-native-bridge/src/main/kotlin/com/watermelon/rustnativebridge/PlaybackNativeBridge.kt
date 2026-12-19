package com.watermelon.rustnativebridge

/**
 * Phase 7 experimental native playback bridge.
 * Separate from the Phase 2-5 job/session bridge: playback uses a long-lived
 * native handle and polling/audio-pull calls rather than a one-shot job result.
 */
data class NativePlaybackSnapshot(
    val state: Int,
    val errorCode: Int,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val sampleRate: Int,
    val channelCount: Int,
    val audioTracks: Int,
    val selectedAudioTrack: Int,
    val ended: Boolean,
    val videoCodec: String?,
    val audioCodec: String?,
    val message: String?,
)

interface PlaybackNativeBridgePort {
    fun createPlayback(): Long
    fun preparePlaybackFd(session: Long, fd: Int, offset: Long, length: Long): Int
    fun preparePlaybackPath(session: Long, path: String): Int
    fun attachPlaybackWindow(session: Long, surface: Any): Int
    fun detachPlaybackWindow(session: Long): Int
    fun playPlayback(session: Long): Int
    fun pausePlayback(session: Long): Int
    fun seekPlayback(session: Long, positionMs: Long): Int
    fun setPlaybackSpeed(session: Long, speedMilli: Int): Int
    fun selectPlaybackAudioTrack(session: Long, index: Int): Int
    fun getPlaybackSnapshot(session: Long): NativePlaybackSnapshot?
    /** Returns bytes read (0 when none available, <0 on error). */
    fun readPlaybackAudio(session: Long, out: ByteArray, size: Int): NativePlaybackAudioChunk
    fun releasePlayback(session: Long): Int
}

data class NativePlaybackAudioChunk(val bytesRead: Int, val ptsUs: Long)

