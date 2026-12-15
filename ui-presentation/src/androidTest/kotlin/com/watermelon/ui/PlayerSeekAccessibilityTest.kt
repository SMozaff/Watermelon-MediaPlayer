package com.watermelon.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.watermelon.ui.components.WatermelonSeekBar
import com.watermelon.ui.components.WatermelonTunerSeekBar
import com.watermelon.ui.theme.WatermelonTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerSeekAccessibilityTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun bothSeekControlsExposeProgressActionsAndDisableUnknownDuration() {
        var standard = -1L
        var tuner = -1L
        composeRule.setContent {
            WatermelonTheme {
                Column {
                    WatermelonSeekBar(0L, 10_000L, { standard = it }, Modifier.testTag("standard"))
                    WatermelonTunerSeekBar(0L, 10_000L, { tuner = it }, Modifier.testTag("tuner"))
                    WatermelonSeekBar(0L, 0L, {}, Modifier.testTag("unknownStandard"))
                    WatermelonTunerSeekBar(0L, 0L, {}, Modifier.testTag("unknownTuner"))
                }
            }
        }
        composeRule.onNodeWithTag("standard").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        composeRule.onNodeWithTag("tuner").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        composeRule.onNodeWithTag("unknownStandard").assertIsNotEnabled()
        composeRule.onNodeWithTag("unknownTuner").assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(5_000L, standard)
            assertEquals(5_000L, tuner)
        }
    }
}
