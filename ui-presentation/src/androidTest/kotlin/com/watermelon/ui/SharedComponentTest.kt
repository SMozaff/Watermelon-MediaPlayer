package com.watermelon.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.watermelon.ui.components.WatermelonGlassButton
import com.watermelon.ui.theme.WatermelonTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedComponentTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun selectedStateFollowsActionAndDisabledRemainsDisabled() {
        val selected = mutableStateOf(false)
        var calls = 0
        composeRule.setContent {
            WatermelonTheme {
                androidx.compose.foundation.layout.Column {
                    WatermelonGlassButton(onClick = { selected.value = !selected.value; calls++ }, selected = selected.value) {
                        Text("Toggle sample")
                    }
                    WatermelonGlassButton(onClick = { calls++ }, enabled = false) {
                        Text("Disabled sample")
                    }
                }
            }
        }
        composeRule.onNodeWithText("Toggle sample").performClick().assertIsSelected()
        composeRule.onNodeWithText("Disabled sample").assertIsNotEnabled()
        composeRule.runOnIdle { assertEquals(1, calls) }
    }
}
