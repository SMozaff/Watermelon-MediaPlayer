package com.watermelon.rustnativebridge

/**
 * Port of the native bridge.
 *
 * The port exists so JVM unit tests can run without loading a native Android
 * library; the production implementation is [JnaRustNativeBridge].
 */
interface RustNativeBridgePort {
    /** ABI version of the loaded native library, or -1 when unavailable. */
    fun abiVersion(): Int

    /** Creates a native session handle, or null when the library is missing. */
    fun createSession(): Long

    /**
     * Runs the bounded stream operation.
     *
     * `input` is a filesystem path, or null when [fd] (>= 0) is the duplicated
     * descriptor for a `content://` source. `staging` is the only authorized
     * output destination (the job manager allocates it). `injectionMode` is a
     * test-only hook (0 = none).
     */
    fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
        injectionMode: Int = 0,
    ): Int

    /** Reads the last structured result as [BridgeOutcome.OperationDone] fields; returns null when absent. */
    fun lastResult(session: Long): BridgeOutcome.OperationDone?

    /** Reads the last structured error message (empty when none). */
    fun lastError(session: Long): String

    /** Session state (0 Created .. 5 Closed, -1 unknown). */
    fun sessionState(session: Long): Int

    /** Signals cancellation on a session (idempotent). */
    fun cancelSession(session: Long): Int

    /** Closes a session (idempotent). */
    fun closeSession(session: Long)
}
