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
