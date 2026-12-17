package com.watermelon.rustnativebridge

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/**
 * JNA direct binding to the Phase 2 native ABI (`watermelon_media_engine`).
 *
 * This uses the same JNA mechanism as the existing UniFFI-generated bindings.
 * It is intentionally small and handle-based: commands/status cross the bridge;
 * bulk data stays in native memory.
 */
interface Phase2NativeLib : Library {
    fun phase2_abi_version(): Int
    fun phase2_create_session(): Pointer?
    fun phase2_close_session(session: Pointer?)
    fun phase2_session_state(session: Pointer?): Int
    fun phase2_cancel_session(session: Pointer?): Int
    fun phase2_run_stream_operation(
        session: Pointer?,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
        injectionMode: Int,
    ): Int
    fun phase2_last_result(session: Pointer?): Phase2ResultStruct.ByReference?
    fun phase2_last_error(session: Pointer?): Pointer?
}

@Structure.FieldOrder(
    "status",
    "error_code",
    "input_bytes",
    "output_bytes",
    "input_digest",
    "output_digest",
    "cancelled",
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

/** Production JNA-backed port. */
class JnaRustNativeBridge(
    libraryName: String = "watermelon_media_engine",
) : RustNativeBridgePort {
    private val lib: Phase2NativeLib = Native.load(libraryName, Phase2NativeLib::class.java)
    private val sessions = mutableMapOf<Long, Pointer>()

    override fun abiVersion(): Int = lib.phase2_abi_version()

    override fun createSession(): Long {
        val ptr = lib.phase2_create_session() ?: return 0L
        val id = Pointer.nativeValue(ptr)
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
        injectionMode: Int,
    ): Int = lib.phase2_run_stream_operation(ptr(session), input, fd, staging, chunkSize, progressEvery, injectionMode)

    override fun lastResult(session: Long): BridgeOutcome.OperationDone? {
        val r = lib.phase2_last_result(ptr(session)) ?: return null
        return BridgeOutcome.OperationDone(
            inputBytes = r.input_bytes,
            outputBytes = r.output_bytes,
            cancelled = r.cancelled != 0 || r.status == 2,
        )
    }

    override fun lastError(session: Long): String {
        val p = lib.phase2_last_error(ptr(session)) ?: return ""
        return p.getString(0, "UTF-8")
    }

    override fun sessionState(session: Long): Int = lib.phase2_session_state(ptr(session))

    override fun cancelSession(session: Long): Int = lib.phase2_cancel_session(ptr(session))

    override fun closeSession(session: Long) {
        val p = sessions.remove(session) ?: return
        lib.phase2_close_session(p)
    }
}
