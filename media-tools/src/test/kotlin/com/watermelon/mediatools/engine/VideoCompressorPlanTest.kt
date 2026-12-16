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
    fun unknownSourceSize_isFailSafeAndNeverRequestsResize() {
        assertFalse(shouldDownscale(sourceShortSidePx = null, targetShortSidePx = 720))
    }
}
