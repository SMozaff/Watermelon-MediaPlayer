package com.watermelon.rustnativebridge

/**
 * Structured outcome of one bridge call.
 *
 * The native side never reports media-processing success: the Phase 2 runtime
 * only exposes a test operation (bounded stream inspection/copy) whose result
 * is reported here. Production MP3/trim/compression registration is a later
 * phase and must not be claimed by this bridge.
 */
sealed interface BridgeOutcome {
    /** The bounded stream operation finished (or was cancelled). */
    data class OperationDone(
        val inputBytes: Long,
        val outputBytes: Long,
        val cancelled: Boolean,
    ) : BridgeOutcome

    /** The bridge call failed with a structured error code and message. */
    data class OperationFailed(
        val errorCode: Int,
        val message: String,
    ) : BridgeOutcome
}

/**
 * Port of the native bridge.
 *
 * The port exists so JVM unit tests can run without loading a native Android
 * library; the production implementation is [RustMediaBridge].
 */
interface RustNativeBridgePort {
    /** ABI version of the loaded native library, or -1 when unavailable. */
    fun abiVersion(): Int

    /** Creates a native session handle, or null when the library is missing. */
    fun createSession(): RustSession?

    /**
     * Runs the bounded stream operation.
     *
     * `input` is a filesystem path, or null when [fd] (>= 0) is the duplicated
     * descriptor for a `content://` source. `staging` is the only authorized
     * output destination (the job manager allocates it).
     */
    fun runStreamOperation(
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): BridgeOutcome

    /** Signals cancellation on a session (idempotent). */
    fun cancel(session: RustSession): Boolean

    /** Closes a session (idempotent). */
    fun close(session: RustSession)
}

/** Session handle owned by the bridge. */
interface RustSession
