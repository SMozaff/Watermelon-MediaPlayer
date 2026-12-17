package com.watermelon.rustnativebridge

/** Test fake of [RustNativeBridgePort] for JVM unit tests. */
class FakeRustNativeBridgePort : RustNativeBridgePort {
    var abiVersionValue: Int = -1
    var session: RustSession? = null
    var runOutcome: BridgeOutcome = BridgeOutcome.OperationFailed(-1, "not set")
    var cancelCount: Int = 0
    var closeCount: Int = 0

    override fun abiVersion(): Int = abiVersionValue

    override fun createSession(): RustSession? = session

    override fun runStreamOperation(
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): BridgeOutcome = runOutcome

    override fun cancel(session: RustSession): Boolean {
        cancelCount++
        return true
    }

    override fun close(session: RustSession) {
        closeCount++
    }
}
