package com.watermelon.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class RelativeTunerMathTest {
    @Test fun oneTickIsConfiguredSecondsRegardlessOfDuration() {
        assertEquals(605_000L, relativeTunerTarget(600_000L,28f,28f,5000L,7200000L))
        assertEquals(595_000L, relativeTunerTarget(600_000L,-28f,28f,5000L,7200000L))
    }
    @Test fun smallDragDoesNotRestartLongVideo() {
        assertEquals(599_500L, relativeTunerTarget(600_000L,-2.8f,28f,5000L,7200000L))
    }
    @Test fun clampsAtMediaBounds() {
        assertEquals(0L, relativeTunerTarget(1000L,-28f,28f,5000L,10000L))
        assertEquals(10000L, relativeTunerTarget(9000L,28f,28f,5000L,10000L))
    }
}
