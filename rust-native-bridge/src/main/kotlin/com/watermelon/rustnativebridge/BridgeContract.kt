package com.watermelon.rustnativebridge

sealed interface BridgeOutcome {
    data class OperationDone(
        val inputBytes: Long,
        val outputBytes: Long,
        val inputDigest: ByteArray = ByteArray(32),
        val outputDigest: ByteArray = ByteArray(32),
        val cancelled: Boolean,
    ) : BridgeOutcome {
        override fun equals(other: Any?): Boolean =
            other is OperationDone &&
                inputBytes == other.inputBytes &&
                outputBytes == other.outputBytes &&
                inputDigest.contentEquals(other.inputDigest) &&
                outputDigest.contentEquals(other.outputDigest) &&
                cancelled == other.cancelled

        override fun hashCode(): Int {
            var result = inputBytes.hashCode()
            result = 31 * result + outputBytes.hashCode()
            result = 31 * result + inputDigest.contentHashCode()
            result = 31 * result + outputDigest.contentHashCode()
            result = 31 * result + cancelled.hashCode()
            return result
        }
    }

    data class Mp3Done(
        val inputBytes: Long,
        val outputBytes: Long,
        val durationMs: Long?,
        val cancelled: Boolean,
    ) : BridgeOutcome

    data class TrimDone(
        val inputBytes: Long,
        val outputBytes: Long,
        val requestedStartMs: Long,
        val requestedEndMs: Long,
        val actualStartMs: Long,
        val actualEndMs: Long,
        val cancelled: Boolean,
    ) : BridgeOutcome

    data class CompressDone(
        val inputBytes: Long,
        val outputBytes: Long,
        val durationMs: Long?,
        val width: Int,
        val height: Int,
        val videoBitrateBps: Int,
        val audioBitrateBps: Int,
        val usedHardware: Boolean,
        val videoEncoderName: String?,
        val audioEncoderName: String?,
        val cancelled: Boolean,
    ) : BridgeOutcome

    data class OperationFailed(val errorCode: Int, val message: String) : BridgeOutcome
}
