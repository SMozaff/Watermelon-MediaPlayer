package com.watermelon.rustnativebridge

interface RustNativeBridgePort {
    fun abiVersion(): Int
    fun createSession(): Long
    fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): Int
    fun runMp3Extract(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        bitrateKbps: Int,
    ): Int
    fun lastResult(session: Long): BridgeOutcome.OperationDone?
    fun lastMp3Result(session: Long): BridgeOutcome.Mp3Done?
    fun lastError(session: Long): String
    fun sessionState(session: Long): Int
    fun cancelSession(session: Long): Int
    fun closeSession(session: Long): Int
}
