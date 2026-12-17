package com.watermelon.rustnativebridge

/**
 * Facade over [RustNativeBridgePort].
 *
 * Owns version negotiation and session-friendly helpers. The Phase 2 test
 * operation is the only operation exposed; it is not registered as production
 * media processing.
 */
class RustNativeBridge(
    private val port: RustNativeBridgePort,
    private val supportedAbiVersion: Int = 1,
) {
    fun abiVersionChecked(): Int {
        val version = port.abiVersion()
        if (version != supportedAbiVersion) {
            throw IllegalStateException("native library version mismatch: $version (expected $supportedAbiVersion)")
        }
        return version
    }

    fun createSession(): Long {
        abiVersionChecked()
        val session = port.createSession()
        if (session == 0L) throw IllegalStateException("failed to create native session")
        return session
    }

    fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int = 64 * 1024,
        progressEvery: Int = 100,
        injectionMode: Int = 0,
    ): BridgeOutcome {
        val status = port.runStreamOperation(session, input, fd, staging, chunkSize, progressEvery, injectionMode)
        if (status == 0) {
            val r = port.lastResult(session)
            return r ?: BridgeOutcome.OperationDone(inputBytes = 0, outputBytes = 0, cancelled = false)
        }
        val msg = port.lastError(session)
        // Cancellation is terminal, not a failure: the native side reports
        // status 2 / cancelled result; a nonzero status with empty message
        // may still indicate cancellation depending on mapping.
        val last = port.lastResult(session)
        if (last != null && last.cancelled) return last
        return BridgeOutcome.OperationFailed(errorCode = status, message = msg)
    }

    fun cancel(session: Long): Int = port.cancelSession(session)
    fun close(session: Long) = port.closeSession(session)
    fun sessionState(session: Long): Int = port.sessionState(session)
}
