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

/**
 * JNA-backed Phase 2 bridge. The native token is opaque: Kotlin never
 * dereferences it. ConcurrentHashMap prevents Kotlin-side session-map races.
 */
class JnaRustNativeBridge(
    libraryName: String = "watermelon_media_engine",
) : RustNativeBridgePort {
    private val lib: Phase2NativeLib = Native.load(libraryName, Phase2NativeLib::class.java)
    private val sessions = ConcurrentHashMap<Long, Pointer>()

    override fun abiVersion(): Int = lib.phase2_abi_version()

    override fun createSession(): Long {
        val ptr = lib.phase2_create_session() ?: return 0L
        val id = Pointer.nativeValue(ptr)
        if (id == 0L) return 0L
        sessions[id] = ptr
        return id
    }

    private fun ptr(session: Long): Pointer? = sessions[session]

    override fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): Int = lib.phase2_run_stream_operation(
        ptr(session), input, fd, staging, chunkSize, progressEvery,
    )

    override fun runMp3Extract(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        bitrateKbps: Int,
    ): Int = lib.phase3_run_mp3_extract(ptr(session), input, fd, staging, bitrateKbps)

    override fun runTrim(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean,
    ): Int = lib.phase4_run_trim(ptr(session), input, fd, staging, startMs, endMs, if (startIsVerifiedKeyframe) 1 else 0)

    override fun lastResult(session: Long): BridgeOutcome.OperationDone? {
        val p = ptr(session) ?: return null
        val r = Phase2ResultStruct.ByReference()
        if (lib.phase2_copy_last_result(p, r) != 0) return null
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
        if (lib.phase3_copy_last_mp3_result(p, r) != 0) return null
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
        if (lib.phase4_copy_last_trim_result(p, r) != 0) return null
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

    override fun lastError(session: Long): String {
        val p = ptr(session) ?: return ""
        val buffer = ByteArray(512)
        val count = lib.phase2_copy_last_error(p, buffer, buffer.size)
        if (count <= 0) return ""
        return buffer.copyOf(count).toString(Charsets.UTF_8)
    }

    override fun sessionState(session: Long): Int =
        ptr(session)?.let(lib::phase2_session_state) ?: -1

    override fun cancelSession(session: Long): Int =
        ptr(session)?.let(lib::phase2_cancel_session) ?: -1

    override fun closeSession(session: Long): Int {
        val p = sessions.remove(session) ?: return -1
        return lib.phase2_close_session(p)
    }
}
