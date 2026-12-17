package com.watermelon.rustnativebridge

/** Test fake of [RustNativeBridgePort] for JVM unit tests. */
class FakeRustNativeBridgePort : RustNativeBridgePort {
    var abiVersionValue: Int = 1
    var nextSession: Long = 1L
    var runStatus: Int = 0
    var runResult: BridgeOutcome.OperationDone? = BridgeOutcome.OperationDone(0, 0, false)
    var runError: String = ""
    var state: Int = 0
    var cancelCount: Int = 0
    var closeCount: Int = 0

    override fun abiVersion(): Int = abiVersionValue
    override fun createSession(): Long = nextSession++
    override fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
        injectionMode: Int,
    ): Int = runStatus

    override fun lastResult(session: Long): BridgeOutcome.OperationDone? = runResult
    override fun lastError(session: Long): String = runError
    override fun sessionState(session: Long): Int = state
    override fun cancelSession(session: Long): Int { cancelCount++; return 0 }
    override fun closeSession(session: Long) { closeCount++ }
}
