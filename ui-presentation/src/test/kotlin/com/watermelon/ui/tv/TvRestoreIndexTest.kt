package com.watermelon.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvRestoreIndexTest {
    @Test fun restoresByIdentityAfterReorder() {
        assertEquals(2, tvRestoreIndex(listOf("c", "a", "b"), "b"))
    }
    @Test fun missingKeyFallsBackToFirstRow() {
        assertEquals(0, tvRestoreIndex(listOf("a", "b"), "deleted"))
        assertEquals(0, tvRestoreIndex(emptyList(), null))
    }
}
