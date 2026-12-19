package com.watermelon.rustnativebridge

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.LongByReference
import java.util.concurrent.ConcurrentHashMap

interface PlaybackNativeLib : Library {
    fun phase7_playback_create(): Pointer?
    fun phase7_playback_prepare_fd(session: Pointer?, fd: Int, offset: Long, length: Long): Int
    fun phase7_playback_prepare_path(session: Pointer?, path: String?): Int
    fun phase7_playback_attach_window(session: Pointer?, window: Pointer?): Int
    fun phase7_playback_detach_window(session: Pointer?): Int
    fun phase7_playback_play(session: Pointer?): Int
    fun phase7_playback_pause(session: Pointer?): Int
    fun phase7_playback_seek(session: Pointer?, positionMs: Long): Int
    fun phase7_playback_set_speed(session: Pointer?, speedMilli: Int): Int
    fun phase7_playback_select_audio_track(session: Pointer?, index: Int): Int
    fun phase7_playback_get_snapshot(session: Pointer?, out: Phase7PlaybackSnapshotStruct.ByReference): Int
    fun phase7_playback_read_audio(session: Pointer?, out: ByteArray, cap: Int, ptsUs: LongByReference?): Int
    fun phase7_playback_release(session: Pointer?): Int
}

@Structure.FieldOrder(
    "state", "error_code", "position_ms", "duration_ms", "buffered_ms",
    "has_video", "has_audio", "width", "height", "rotation_degrees",
    "sample_rate", "channel_count", "audio_tracks", "selected_audio_track", "ended",
    "video_codec", "audio_codec", "message",
)
open class Phase7PlaybackSnapshotStruct : Structure() {
    @JvmField var state: Int = 0
    @JvmField var error_code: Int = 0
    @JvmField var position_ms: Long = 0
    @JvmField var duration_ms: Long = 0
    @JvmField var buffered_ms: Long = 0
    @JvmField var has_video: Int = 0
    @JvmField var has_audio: Int = 0
    @JvmField var width: Int = 0
    @JvmField var height: Int = 0
    @JvmField var rotation_degrees: Int = 0
    @JvmField var sample_rate: Int = 0
    @JvmField var channel_count: Int = 0
    @JvmField var audio_tracks: Int = 0
    @JvmField var selected_audio_track: Int = -1
    @JvmField var ended: Int = 0
    @JvmField var video_codec: ByteArray = ByteArray(64)
    @JvmField var audio_codec: ByteArray = ByteArray(64)
    @JvmField var message: ByteArray = ByteArray(256)

    class ByReference : Phase7PlaybackSnapshotStruct(), Structure.ByReference
}

class JnaPlaybackNativeBridge(
    private val libraryName: String = "watermelon_media_engine",
) : PlaybackNativeBridgePort {
    private val lib: PlaybackNativeLib by lazy { Native.load(libraryName, PlaybackNativeLib::class.java) }
    private val sessions = ConcurrentHashMap<Long, Pointer>()

    private fun l(): PlaybackNativeLib = lib
    private fun ptr(session: Long): Pointer? = sessions[session]

    override fun createPlayback(): Long {
        val p = l().phase7_playback_create() ?: return 0L
        val id = Pointer.nativeValue(p)
        if (id == 0L) return 0L
        sessions[id] = p
        return id
    }

    override fun preparePlaybackFd(session: Long, fd: Int, offset: Long, length: Long): Int =
        l().phase7_playback_prepare_fd(ptr(session), fd, offset, length)

    override fun preparePlaybackPath(session: Long, path: String): Int =
        l().phase7_playback_prepare_path(ptr(session), path)

    override fun attachPlaybackWindow(session: Long, surface: Any): Int {
        val p = ptr(session) ?: return -1
        val windowPtr = when (surface) {
            is Long -> if (surface == 0L) null else Pointer(surface)
            is Pointer -> surface
            else -> return -1
        }
        return l().phase7_playback_attach_window(p, windowPtr)
    }

    override fun detachPlaybackWindow(session: Long): Int =
        l().phase7_playback_detach_window(ptr(session))

    override fun playPlayback(session: Long): Int = l().phase7_playback_play(ptr(session))
    override fun pausePlayback(session: Long): Int = l().phase7_playback_pause(ptr(session))
    override fun seekPlayback(session: Long, positionMs: Long): Int = l().phase7_playback_seek(ptr(session), positionMs)
    override fun setPlaybackSpeed(session: Long, speedMilli: Int): Int = l().phase7_playback_set_speed(ptr(session), speedMilli)
    override fun selectPlaybackAudioTrack(session: Long, index: Int): Int = l().phase7_playback_select_audio_track(ptr(session), index)

    override fun getPlaybackSnapshot(session: Long): NativePlaybackSnapshot? {
        val p = ptr(session) ?: return null
        val s = Phase7PlaybackSnapshotStruct.ByReference()
        if (l().phase7_playback_get_snapshot(p, s) != 0) return null
        s.read()
        fun str(bytes: ByteArray): String? {
            val end = bytes.indexOf(0)
            val v = bytes.copyOf(if (end >= 0) end else bytes.size).toString(Charsets.UTF_8)
            return v.takeIf { it.isNotBlank() }
        }
        return NativePlaybackSnapshot(
            state = s.state,
            errorCode = s.error_code,
            positionMs = s.position_ms,
            durationMs = s.duration_ms,
            bufferedMs = s.buffered_ms,
            hasVideo = s.has_video != 0,
            hasAudio = s.has_audio != 0,
            width = s.width,
            height = s.height,
            rotationDegrees = s.rotation_degrees,
            sampleRate = s.sample_rate,
            channelCount = s.channel_count,
            audioTracks = s.audio_tracks,
            selectedAudioTrack = s.selected_audio_track,
            ended = s.ended != 0,
            videoCodec = str(s.video_codec),
            audioCodec = str(s.audio_codec),
            message = str(s.message),
        )
    }

    override fun readPlaybackAudio(session: Long, out: ByteArray, size: Int): NativePlaybackAudioChunk {
        val p = ptr(session) ?: return NativePlaybackAudioChunk(-1, -1)
        val pts = LongByReference(-1)
        val n = l().phase7_playback_read_audio(p, out, size, pts)
        return NativePlaybackAudioChunk(n, pts.value)
    }

    override fun releasePlayback(session: Long): Int {
        val p = sessions.remove(session) ?: return -1
        return l().phase7_playback_release(p)
    }
}
