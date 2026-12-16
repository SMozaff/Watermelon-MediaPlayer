package com.watermelon.mediatools.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCompressorPlanTest {

    @Test
    fun smallerSource_isNeverUpscaled() {
        assertFalse(shouldDownscale(sourceShortSidePx = 360, targetShortSidePx = 720))
    }

    @Test
    fun exactTarget_isNotRescaled() {
        assertFalse(shouldDownscale(sourceShortSidePx = 720, targetShortSidePx = 720))
    }

    @Test
    fun largerSource_isDownscaled() {
        assertTrue(shouldDownscale(sourceShortSidePx = 1080, targetShortSidePx = 720))
    }

    @Test
    fun unknownDuration_usesDocumentedConservativeTargetSizeFallback() {
        val plan = buildTargetSizePlan(targetSizeMb = 10, durationMs = null)

        assertTrue(plan.targetSizeBytes == 10L * 1024L * 1024L)
        assertTrue(plan.targetShortSidePx == 480)
        assertTrue(plan.videoBitrateBps == 1_000_000)
        assertTrue(plan.audioBitrateBps == 96_000)
    }

    @Test
    fun knownDuration_derivesBitrateAndResolutionFromRequestedBytes() {
        val plan = buildTargetSizePlan(targetSizeMb = 1, durationMs = 2_000L)

        assertTrue(plan.targetSizeBytes == 1L * 1024L * 1024L)
        assertTrue(plan.videoBitrateBps == 4_130_304)
        assertTrue(plan.audioBitrateBps == 64_000)
        assertTrue(plan.targetShortSidePx == 1080)
    }

    @Test
    fun extremeTargetOnVeryShortClip_saturatesInsteadOfWrappingBitrate() {
        val plan = buildTargetSizePlan(targetSizeMb = 9_999, durationMs = 1L)

        assertTrue(plan.videoBitrateBps == Int.MAX_VALUE - 128_000)
        assertTrue(plan.videoBitrateBps > 0)
        assertTrue(plan.targetShortSidePx == 1080)
    }

    @Test
    fun unknownSourceSize_isFailSafeAndNeverRequestsResize() {
        assertFalse(shouldDownscale(sourceShortSidePx = null, targetShortSidePx = 720))
    }
}
