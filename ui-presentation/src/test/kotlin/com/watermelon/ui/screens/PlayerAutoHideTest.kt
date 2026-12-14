package com.watermelon.ui.screens
import org.junit.Assert.*
import org.junit.Test
class PlayerAutoHideTest {
    @Test fun modalSuppressesAutoHide() {
        val ui = PlayerUiState()
        ui.showControls()
        assertTrue(ui.autoHideEligible(true))
        assertFalse(ui.autoHideEligible(true, true))
        assertTrue(ui.autoHideEligible(true, false))
    }
}
