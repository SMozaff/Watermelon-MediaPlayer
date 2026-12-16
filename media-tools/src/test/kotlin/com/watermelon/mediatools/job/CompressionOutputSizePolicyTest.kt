package com.watermelon.mediatools.job

import org.junit.Assert.assertEquals
import org.junit.Test

class CompressionOutputSizePolicyTest {

    @Test
    fun unsetOrNonPositiveOutputSize_isRejected() {
        assertEquals(
            CompressionOutputSizeDecision.INVALID_OUTPUT_SIZE,
            compressionOutputSizeDecision(
                actualBytes = -1L,
                sourceBytes = 1_000L,
                targetBytes = 500L,
            ),
        )
        assertEquals(
            CompressionOutputSizeDecision.INVALID_OUTPUT_SIZE,
            compressionOutputSizeDecision(
                actualBytes = 0L,
                sourceBytes = null,
                targetBytes = null,
            ),
        )
    }

    @Test
    fun outputEqualToSource_isRejected() {
        assertEquals(
            CompressionOutputSizeDecision.NOT_SMALLER_THAN_SOURCE,
            compressionOutputSizeDecision(
                actualBytes = 1_000L,
                sourceBytes = 1_000L,
                targetBytes = null,
            ),
        )
    }

    @Test
    fun outputLargerThanSource_isRejected() {
        assertEquals(
            CompressionOutputSizeDecision.NOT_SMALLER_THAN_SOURCE,
            compressionOutputSizeDecision(
                actualBytes = 1_001L,
                sourceBytes = 1_000L,
                targetBytes = null,
            ),
        )
    }

    @Test
    fun targetOvershootAboveFivePercent_isRejected() {
        assertEquals(
            CompressionOutputSizeDecision.ABOVE_TARGET_TOLERANCE,
            compressionOutputSizeDecision(
                actualBytes = 1_051L,
                sourceBytes = null,
                targetBytes = 1_000L,
            ),
        )
    }

    @Test
    fun targetAtFivePercentTolerance_isAccepted() {
        assertEquals(
            CompressionOutputSizeDecision.ACCEPT,
            compressionOutputSizeDecision(
                actualBytes = 1_050L,
                sourceBytes = null,
                targetBytes = 1_000L,
            ),
        )
    }

    @Test
    fun smallerOutputWithinTargetTolerance_isAccepted() {
        assertEquals(
            CompressionOutputSizeDecision.ACCEPT,
            compressionOutputSizeDecision(
                actualBytes = 800L,
                sourceBytes = 1_200L,
                targetBytes = 1_000L,
            ),
        )
    }
}
