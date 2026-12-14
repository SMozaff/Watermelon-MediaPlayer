package com.watermelon.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.watermelon.common.controller.PlaybackController
import com.watermelon.common.model.PlaybackState
import com.watermelon.common.model.RepeatMode
import com.watermelon.common.model.SleepTimerMode
import com.watermelon.ui.player.rememberVhsEffectController
import com.watermelon.ui.screens.PLAYER_GESTURE_SURFACE_TAG
import com.watermelon.ui.screens.PhonePlayerScreen
import com.watermelon.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Commit 01 regression tests: PlayerUiState must survive position-driven
 * recompositions. Each test opens UI chrome, advances playback position
 * (forcing recomposition through the position StateFlow), and asserts the
 * chrome is still there. Before the fix, every position tick recreated
 * PlayerUiState and dropped controls/lock/sheets.
 */
@RunWith(AndroidJUnit4::class)
class PlayerUiStatePreservationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /**
     * The player shows a one-time tuner tip as a modal AlertDialog on first launch.
     * GestureLayer intentionally ignores touches while any modal is open, so tests that
     * drive the gesture surface must start from the post-onboarding state; otherwise the
     * tap that reveals the controls is swallowed by the tip.
     */
    @Before
    fun markFirstRunTunerTipSeen() {
        composeRule.activity
            .getSharedPreferences("player_ui", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("tuner_seek_tip_seen", true)
            .commit()
    }

    private class FakePlaybackController : PlaybackController {
        val position = MutableStateFlow(0L)
        val state = MutableStateFlow(PlaybackState.IDLE)
        private val repeat = MutableStateFlow(RepeatMode.NONE)
        private val shuffled = MutableStateFlow(false)
        private val sleepRemaining = MutableStateFlow(0L)
        private val sleepRunning = MutableStateFlow(false)

        override val playbackState: StateFlow<PlaybackState> = state
        override val currentPositionMs: StateFlow<Long> = position
        override val repeatMode: StateFlow<RepeatMode> = repeat
        override val shuffleEnabled: StateFlow<Boolean> = shuffled
        override val sleepTimerRemainingMs: StateFlow<Long> = sleepRemaining
        override val sleepTimerRunning: StateFlow<Boolean> = sleepRunning

        override fun play(uri: String, startPositionMs: Long) {}
        override fun pause() {}
        override fun resume() {}
        override fun seekTo(positionMs: Long) {}
        override fun setSpeed(speed: Float) {}
        override fun setRepeat(mode: RepeatMode) {}
        override fun setShuffle(enabled: Boolean) {}
        override fun setSleepTimer(mode: SleepTimerMode) {}
        override fun cancelSleepTimer() {}
        override fun setQueueContext(isLastInQueue: Boolean) {}
        override fun takeScreenshot(): String? = null
    }

    private fun launchPlayer(controller: FakePlaybackController) {
        val viewModel = PlayerViewModel(controller)
        composeRule.setContent {
            val vhs = rememberVhsEffectController(
                shaderProvider = { _, _, _, _ -> null },
                reverseSound = { _, _ -> }
            )
            PhonePlayerScreen(
                viewModel = viewModel,
                vhs = vhs,
                vhsEnabled = false,
                vhsIntensity = 0f,
                durationMs = 60_000L,
                surface = {},
                onBack = {},
                uri = "content://test/video.mp4",
            )
        }
        composeRule.waitForIdle()
    }

    private fun openControls() {
        composeRule
            .onNodeWithTag(PLAYER_GESTURE_SURFACE_TAG)
            .performTouchInput { click(center) }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test
    fun controls_survivePositionUpdate() {
        val controller = FakePlaybackController()
        launchPlayer(controller)

        openControls()

        controller.position.value = 30_000L
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test
    fun lock_survivesPositionUpdate() {
        val controller = FakePlaybackController()
        launchPlayer(controller)

        openControls()
        composeRule.onNodeWithContentDescription("Lock").performClick()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText("Slide both locks up together to unlock")
            .assertIsDisplayed()

        controller.position.value = 30_000L
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText("Slide both locks up together to unlock")
            .assertIsDisplayed()
    }

    @Test
    fun quickToolsSheet_survivesPositionUpdate() {
        val controller = FakePlaybackController()
        launchPlayer(controller)

        openControls()
        composeRule.onNodeWithContentDescription("Player actions").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Quick tools").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Quick tools").assertIsDisplayed()

        controller.position.value = 30_000L
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Quick tools").assertIsDisplayed()
    }
    @Test
    fun quickToolsRemainsOpenDuringPlaybackPastAutoHideDeadline() {
        val controller = FakePlaybackController()
        launchPlayer(controller)
        openControls()
        composeRule.onNodeWithContentDescription("Player actions").performClick()
        composeRule.onNodeWithText("Quick tools").performClick()
        composeRule.waitForIdle()
        controller.state.value = PlaybackState.PLAYING
        composeRule.waitForIdle()
        // The real five-second coroutine timeout must not remove the modal.
        Thread.sleep(6_000)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Quick tools").assertIsDisplayed()
    }

}
