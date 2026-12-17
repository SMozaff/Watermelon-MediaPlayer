package com.watermelon.rustnativebridge

/**
 * Facade over [RustNativeBridgePort].
 *
 * It owns session bookkeeping: a session is created through the port, used
 * for one bounded stream operation, and closed exactly once. Version
 * negotiation is enforced here: a library reporting a version other than the
 * supported one is treated as unusable.
 */
class RustNativeBridge(
    private val port: RustNativeBridgePort,
) : RustNativeBridgePort {

    override fun abiVersion(): Int {
        val version = port.abiVersion()
        if (version <= 0) {
            throw IllegalStateException("native library version mismatch: $version")
        }
        return version
    }

    override fun createSession(): RustSession? = port.createSession()

    override fun runStreamOperation(
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): BridgeOutcome {
        val outcome = port.runStreamOperation(input, fd, staging, chunkSize, progressEvery)
        return when (outcome) {
            is BridgeOutcome.OperationDone -> outcome
            is BridgeOutcome.OperationFailed -> outcome
        }
    }

    override fun cancel(session: RustSession): Boolean = port.cancel(session)

    override fun close(session: RustSession) {
        port.close(session)
    }
}
