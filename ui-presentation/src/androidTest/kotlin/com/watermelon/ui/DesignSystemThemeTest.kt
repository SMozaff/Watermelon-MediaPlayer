package com.watermelon.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DesignSystemThemeTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun lightGlassBackgroundMatchesTheme() = assertBackground(false)
    @Test fun darkGlassBackgroundMatchesTheme() = assertBackground(true)

    private fun assertBackground(dark: Boolean) {
        var actual = Color.Unspecified
        var expected = Color.Unspecified
        composeRule.setContent {
            WatermelonTheme(darkTheme = dark) {
                val glass = WatermelonGlass.surfaceFor(WatermelonGlass.Role.Background)
                val background = MaterialTheme.colorScheme.background
                SideEffect {
                    actual = glass
                    expected = background
                }
            }
        }
        composeRule.runOnIdle {
            assertEquals(expected, actual)
            check(actual != Color.Unspecified)
        }
    }
}
