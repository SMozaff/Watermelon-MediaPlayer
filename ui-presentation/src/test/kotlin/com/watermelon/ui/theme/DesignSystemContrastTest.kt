package com.watermelon.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignSystemContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
    }

    @Test
    fun primarySecondaryTertiaryAndErrorTextPairsMeetNormalTextContrast() {
        for (scheme in listOf(WatermelonColors.darkScheme(), WatermelonColors.lightScheme())) {
            for ((name, fill, ink) in listOf(
                Triple("primary", scheme.primary, scheme.onPrimary),
                Triple("secondary", scheme.secondary, scheme.onSecondary),
                Triple("tertiary", scheme.tertiary, scheme.onTertiary),
                Triple("error", scheme.error, scheme.onError)
            )) {
                val ratio = contrast(fill, ink)
                assertTrue("$name contrast was $ratio", ratio >= 4.5f)
            }
        }
    }
}
