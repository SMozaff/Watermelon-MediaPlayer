package com.watermelon.rustnativebridge

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.util.concurrent.ConcurrentHashMap

interface Phase2NativeLib : Library {
    fun phase2_abi_version(): Int
    fun phase2_create_session(): Pointer?
    fun phase2_close_session(session: Pointer?): Int
    fun phase2_session_state(session: Pointer?): Int
    fun phase2_cancel_session(session: Pointer?): Int
    fun phase2_run_stream_operation(
        session: Pointer?,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): Int
    fun phase2_copy_last_result(session: Pointer?, out: Phase2ResultStruct.ByReference): Int
    fun phase3_run_mp3_extract(
        session: Pointer?,
        input: String?,
        fd: Int,
        staging: String?,
        bitrateKbps: Int,
    ): Int
    fun phase3_copy_last_mp3_result(session: Pointer?, out: Phase3Mp3ResultStruct.ByReference): Int
    fun phase4_run_trim(
        session: Pointer?,
        input: String?,
        fd: Int,
        staging: String?,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Int,
    ): Int
    fun phase4_copy_last_trim_result(session: Pointer?, out: Phase4TrimResultStruct.ByReference): Int
    fun phase5_run_compress(
        session: Pointer?,
        input: String?,
        fd: Int,
        staging: String?,
        mode: Int,
        videoBitrateBps: Int,
        audioBitrateBps: Int,
        targetSizeMb: Int,
        sourceDurationMs: Long,
        sourceSizeBytes: Long,
        rotationDegrees: Int,
    ): Int
    fun phase5_copy_last_compress_result(session: Pointer?, out: Phase5CompressResultStruct.ByReference): Int
    fun phase2_copy_last_error(session: Pointer?, out: ByteArray, capacity: Int): Int
}

@Structure.FieldOrder(
    "status", "error_code", "input_bytes", "output_bytes",
    "input_digest", "output_digest", "cancelled",
)
open class Phase2ResultStruct : Structure() {
    @JvmField var status: Int = 0
    @JvmField var error_code: Int = 0
    @JvmField var input_bytes: Long = 0
    @JvmField var output_bytes: Long = 0
    @JvmField var input_digest: ByteArray = ByteArray(32)
    @JvmField var output_digest: ByteArray = ByteArray(32)
    @JvmField var cancelled: Int = 0
    class ByReference : Phase2ResultStruct(), Structure.ByReference
}

@Structure.FieldOrder(
    "status", "error_code", "input_bytes", "output_bytes", "duration_ms", "cancelled",
)
open class Phase3Mp3ResultStruct : Structure() {
    @JvmField var status: Int = 0
    @JvmField var error_code: Int = 0
    @JvmField var input_bytes: Long = 0
    @JvmField var output_bytes: Long = 0
    @JvmField var duration_ms: Long = -1
    @JvmField var cancelled: Int = 0
    class ByReference : Phase3Mp3ResultStruct(), Structure.ByReference
}

@Structure.FieldOrder(
    "status", "error_code", "input_bytes", "output_bytes",
    "requested_start_ms", "requested_end_ms", "actual_start_ms", "actual_end_ms", "cancelled",
)
open class Phase4TrimResultStruct : Structure() {
    @JvmField var status: Int = 0
    @JvmField var error_code: Int = 0
    @JvmField var input_bytes: Long = 0
    @JvmField var output_bytes: Long = 0
    @JvmField var requested_start_ms: Long = -1
    @JvmField var requested_end_ms: Long = -1
    @JvmField var actual_start_ms: Long = -1
    @JvmField var actual_end_ms: Long = -1
    @JvmField var cancelled: Int = 0
    class ByReference : Phase4TrimResultStruct(), Structure.ByReference
}

@Structure.FieldOrder(
    "status", "error_code", "input_bytes", "output_bytes",
    "duration_ms", "width", "height", "video_bitrate_bps", "audio_bitrate_bps",
    "used_hardware", "cancelled", "video_encoder_name", "audio_encoder_name",
)
open class Phase5CompressResultStruct : Structure() {
    @JvmField var status: Int = 0
    @JvmField var error_code: Int = 0
    @JvmField var input_bytes: Long = 0
    @JvmField var output_bytes: Long = 0
    @JvmField var duration_ms: Long = -1
    @JvmField var width: Int = 0
    @JvmField var height: Int = 0
    @JvmField var video_bitrate_bps: Int = 0
    @JvmField var audio_bitrate_bps: Int = 0
    @JvmField var used_hardware: Int = 0
    @JvmField var cancelled: Int = 0
    @JvmField var video_encoder_name: ByteArray = ByteArray(128)
    @JvmField var audio_encoder_name: ByteArray = ByteArray(128)
    class ByReference : Phase5CompressResultStruct(), Structure.ByReference
}

/**
 * JNA-backed Phase 2 bridge. The native token is opaque: Kotlin never
 * dereferences it. ConcurrentHashMap prevents Kotlin-side session-map races.
 */
class JnaRustNativeBridge(
    private val libraryName: String = "watermelon_media_engine",
) : RustNativeBridgePort {
    private val lib: Phase2NativeLib by lazy { Native.load(libraryName, Phase2NativeLib::class.java) }
    private val sessions = ConcurrentHashMap<Long, Pointer>()

    @Synchronized
    private fun ensureLoaded(): Phase2NativeLib = lib

    override fun abiVersion(): Int = ensureLoaded().phase2_abi_version()

    override fun createSession(): Long {
        val ptr = lib.phase2_create_session() ?: return 0L
        val id = Pointer.nativeValue(ptr)
        if (id == 0L) return 0L
        sessions[id] = ptr
        return id
    }

    private fun ptr(session: Long): Pointer? = sessions[session]
    private fun l(): Phase2NativeLib = ensureLoaded()

    override fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): Int = l().phase2_run_stream_operation(
        ptr(session), input, fd, staging, chunkSize, progressEvery,
    )

    override fun runMp3Extract(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        bitrateKbps: Int,
    ): Int = l().phase3_run_mp3_extract(ptr(session), input, fd, staging, bitrateKbps)

    override fun runTrim(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean,
    ): Int = l().phase4_run_trim(ptr(session), input, fd, staging, startMs, endMs, if (startIsVerifiedKeyframe) 1 else 0)

    override fun runCompress(
        session: Long,
        input: String?,
        fd: Int,
        staging: String,
        mode: Int,
        videoBitrateBps: Int,
        audioBitrateBps: Int,
        targetSizeMb: Int,
        sourceDurationMs: Long,
        sourceSizeBytes: Long,
        rotationDegrees: Int,
    ): Int = l().phase5_run_compress(
        ptr(session), input, fd, staging, mode, videoBitrateBps, audioBitrateBps,
        targetSizeMb, sourceDurationMs, sourceSizeBytes, rotationDegrees,
    )

    override fun lastResult(session: Long): BridgeOutcome.OperationDone? {
        val p = ptr(session) ?: return null
        val r = Phase2ResultStruct.ByReference()
        if (l().phase2_copy_last_result(p, r) != 0) return null
        r.read()
        return BridgeOutcome.OperationDone(
            inputBytes = r.input_bytes,
            outputBytes = r.output_bytes,
            inputDigest = r.input_digest.copyOf(),
            outputDigest = r.output_digest.copyOf(),
            cancelled = r.cancelled != 0 || r.status == 2,
        )
    }

    override fun lastMp3Result(session: Long): BridgeOutcome.Mp3Done? {
        val p = ptr(session) ?: return null
        val r = Phase3Mp3ResultStruct.ByReference()
        if (l().phase3_copy_last_mp3_result(p, r) != 0) return null
        r.read()
        return BridgeOutcome.Mp3Done(
            inputBytes = r.input_bytes,
            outputBytes = r.output_bytes,
            durationMs = if (r.duration_ms >= 0) r.duration_ms else null,
            cancelled = r.cancelled != 0 || r.status == 2,
        )
    }

    override fun lastTrimResult(session: Long): BridgeOutcome.TrimDone? {
        val p = ptr(session) ?: return null
        val r = Phase4TrimResultStruct.ByReference()
        if (l().phase4_copy_last_trim_result(p, r) != 0) return null
        r.read()
        return BridgeOutcome.TrimDone(
            inputBytes = r.input_bytes,
            outputBytes = r.output_bytes,
            requestedStartMs = r.requested_start_ms,
            requestedEndMs = r.requested_end_ms,
            actualStartMs = r.actual_start_ms,
            actualEndMs = r.actual_end_ms,
            cancelled = r.cancelled != 0 || r.status == 2,
        )
    }

    override fun lastCompressResult(session: Long): BridgeOutcome.CompressDone? {
        val p = ptr(session) ?: return null
        val r = Phase5CompressResultStruct.ByReference()
        if (l().phase5_copy_last_compress_result(p, r) != 0) return null
        r.read()
        fun name(bytes: ByteArray): String? {
            val end = bytes.indexOf(0)
            val value = bytes.copyOf(if (end >= 0) end else bytes.size).toString(Charsets.UTF_8)
            return value.takeIf { it.isNotEmpty() }
        }
        return BridgeOutcome.CompressDone(
            inputBytes = r.input_bytes,
            outputBytes = r.output_bytes,
            durationMs = if (r.duration_ms >= 0) r.duration_ms else null,
            width = r.width,
            height = r.height,
            videoBitrateBps = r.video_bitrate_bps,
            audioBitrateBps = r.audio_bitrate_bps,
            usedHardware = r.used_hardware != 0,
            videoEncoderName = name(r.video_encoder_name),
            audioEncoderName = name(r.audio_encoder_name),
            cancelled = r.cancelled != 0 || r.status == 2,
        )
    }

    override fun lastError(session: Long): String {
        val p = ptr(session) ?: return ""
        val buffer = ByteArray(512)
        val count = l().phase2_copy_last_error(p, buffer, buffer.size)
        if (count <= 0) return ""
        return buffer.copyOf(count).toString(Charsets.UTF_8)
    }

    override fun sessionState(session: Long): Int =
        ptr(session)?.let(lib::phase2_session_state) ?: -1

    override fun cancelSession(session: Long): Int =
        ptr(session)?.let(lib::phase2_cancel_session) ?: -1

    override fun closeSession(session: Long): Int {
        val p = sessions.remove(session) ?: return -1
        return l().phase2_close_session(p)
    }
}
