package com.watermelon.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tier decides how expensive the VHS shader is, and an off-by-one here either drops the
 * effect on capable devices or pushes tracking distortion onto weak ones.
 */
class VhsTierTest {

    private val gb = 1024L * 1024L * 1024L

    @Test
    fun `six gigabytes and above selects tier A`() {
        assertEquals(VhsTier.A, VhsTier.fromTotalRamBytes(6 * gb))
        assertEquals(VhsTier.A, VhsTier.fromTotalRamBytes(12 * gb))
    }

    @Test
    fun `three to six gigabytes selects tier B`() {
        assertEquals(VhsTier.B, VhsTier.fromTotalRamBytes(3 * gb))
        assertEquals(VhsTier.B, VhsTier.fromTotalRamBytes(6 * gb - 1))
    }

    @Test
    fun `below three gigabytes selects tier C`() {
        assertEquals(VhsTier.C, VhsTier.fromTotalRamBytes(3 * gb - 1))
        assertEquals(VhsTier.C, VhsTier.fromTotalRamBytes(0))
    }

    @Test
    fun `effect layers taper down with the tier`() {
        assertTrue(VhsTier.A.hasScanlines)
        assertTrue(VhsTier.B.hasScanlines)
        assertTrue(VhsTier.C.hasScanlines)

        assertTrue(VhsTier.A.hasJitter)
        assertTrue(VhsTier.B.hasJitter)
        assertFalse(VhsTier.C.hasJitter)

        assertTrue(VhsTier.A.hasTracking)
        assertFalse(VhsTier.B.hasTracking)
        assertFalse(VhsTier.C.hasTracking)
    }
}
