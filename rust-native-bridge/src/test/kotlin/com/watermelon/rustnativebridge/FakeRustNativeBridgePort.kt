package com.watermelon.rustnativebridge

class FakeRustNativeBridgePort : RustNativeBridgePort {
    var abiVersionValue: Int = 3
    var nextSession: Long = 1L
    var runStatus: Int = 0
    var runResult: BridgeOutcome.OperationDone? = BridgeOutcome.OperationDone(0, 0, cancelled = false)
    var runMp3Status: Int = 0
    var runMp3Result: BridgeOutcome.Mp3Done? = BridgeOutcome.Mp3Done(0, 0, null, cancelled = false)
    var runTrimStatus: Int = 0
    var runTrimResult: BridgeOutcome.TrimDone? = BridgeOutcome.TrimDone(0, 0, 0, 0, 0, 0, cancelled = false)
    var runCompressStatus: Int = 0
    var runCompressResult: BridgeOutcome.CompressDone? = BridgeOutcome.CompressDone(
        inputBytes = 0,
        outputBytes = 0,
        durationMs = null,
        width = 0,
        height = 0,
        videoBitrateBps = 0,
        audioBitrateBps = 0,
        usedHardware = false,
        videoEncoderName = null,
        audioEncoderName = null,
        cancelled = false,
    )
    var runError: String = ""
    var state: Int = 0
    var cancelCount: Int = 0
    var closeCount: Int = 0

    override fun abiVersion(): Int = abiVersionValue
    override fun createSession(): Long = nextSession++
    override fun runStreamOperation(session: Long, input: String?, fd: Int, staging: String?, chunkSize: Int, progressEvery: Int): Int = runStatus
    override fun runMp3Extract(session: Long, input: String?, fd: Int, staging: String?, bitrateKbps: Int): Int = runMp3Status
    override fun runTrim(session: Long, input: String?, fd: Int, staging: String?, startMs: Long, endMs: Long, startIsVerifiedKeyframe: Boolean): Int = runTrimStatus
    override fun lastResult(session: Long): BridgeOutcome.OperationDone? = runResult
    override fun lastMp3Result(session: Long): BridgeOutcome.Mp3Done? = runMp3Result
    override fun lastTrimResult(session: Long): BridgeOutcome.TrimDone? = runTrimResult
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
    ): Int = runCompressStatus
    override fun lastCompressResult(session: Long): BridgeOutcome.CompressDone? = runCompressResult
    override fun lastError(session: Long): String = runError
    override fun sessionState(session: Long): Int = state
    override fun cancelSession(session: Long): Int { cancelCount++; return 0 }
    override fun closeSession(session: Long): Int { closeCount++; return 0 }
}
