package com.watermelon.rustnativebridge

class RustNativeBridge(
    private val port: RustNativeBridgePort,
    private val supportedAbiVersion: Int = 3,
) {
    fun abiVersionChecked(): Int {
        val version = port.abiVersion()
        check(version == supportedAbiVersion) {
            "native library version mismatch: $version (expected $supportedAbiVersion)"
        }
        return version
    }

    fun createSession(): Long {
        abiVersionChecked()
        val session = port.createSession()
        check(session != 0L) { "failed to create native session" }
        return session
    }

    fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int = 64 * 1024,
        progressEvery: Int = 100,
    ): BridgeOutcome {
        val status = port.runStreamOperation(session, input, fd, staging, chunkSize, progressEvery)
        val last = port.lastResult(session)
        if (status == 0) {
            return last ?: BridgeOutcome.OperationFailed(-1, "native operation returned no result")
        }
        if (last?.cancelled == true) return last
        return BridgeOutcome.OperationFailed(status, port.lastError(session))
    }

    fun runMp3Extract(
        session: Long,
        input: String?,
        fd: Int,
        staging: String,
        bitrateKbps: Int,
    ): BridgeOutcome {
        val status = port.runMp3Extract(session, input, fd, staging, bitrateKbps)
        val last = port.lastMp3Result(session)
        if (status == 0) {
            return last ?: BridgeOutcome.OperationFailed(-1, "native mp3 operation returned no result")
        }
        if (last?.cancelled == true) return last
        return BridgeOutcome.OperationFailed(status, port.lastError(session))
    }

    fun runTrim(
        session: Long,
        input: String?,
        fd: Int,
        staging: String,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean,
    ): BridgeOutcome {
        val status = port.runTrim(session, input, fd, staging, startMs, endMs, startIsVerifiedKeyframe)
        val last = port.lastTrimResult(session)
        if (status == 0) {
            return last ?: BridgeOutcome.OperationFailed(-1, "native trim operation returned no result")
        }
        if (last?.cancelled == true) return last
        return BridgeOutcome.OperationFailed(status, port.lastError(session))
    }

    fun runCompress(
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
    ): BridgeOutcome {
        val status = port.runCompress(
            session, input, fd, staging, mode, videoBitrateBps, audioBitrateBps,
            targetSizeMb, sourceDurationMs, sourceSizeBytes, rotationDegrees,
        )
        val last = port.lastCompressResult(session)
        if (status == 0) {
            return last ?: BridgeOutcome.OperationFailed(-1, "native compress operation returned no result")
        }
        if (last?.cancelled == true) return last
        return BridgeOutcome.OperationFailed(status, port.lastError(session))
    }

    fun cancel(session: Long): Int = port.cancelSession(session)
    fun close(session: Long): Int = port.closeSession(session)
    fun sessionState(session: Long): Int = port.sessionState(session)
}
