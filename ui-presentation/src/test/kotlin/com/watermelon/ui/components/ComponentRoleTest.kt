package com.watermelon.ui.components

import com.watermelon.ui.theme.WatermelonGlass
import org.junit.Assert.assertEquals
import org.junit.Test

class ComponentRoleTest {
    @Test fun disabledOverridesSelected() {
        assertEquals(WatermelonGlass.Role.Disabled, componentRole(false, true))
        assertEquals(WatermelonGlass.Role.Disabled, componentRole(false, false))
    }

    @Test fun enabledRoles() {
        assertEquals(WatermelonGlass.Role.Selected, componentRole(true, true))
        assertEquals(WatermelonGlass.Role.Control, componentRole(true, false))
    }
}
