package com.watermelon.ui.screens

import com.watermelon.ui.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography
import com.watermelon.ui.components.LevelIndicator
import com.watermelon.ui.components.LockOverlay
import com.watermelon.ui.player.VhsEffectController
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.PlayerColors
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.components.WatermelonGlyph

@Composable
fun TransientIndicatorsLayer(
    state: PlayerScreenState,
    ui: PlayerUiState,
    vhs: VhsEffectController,
) {
    // Full-screen overlay scope (see ControlsLayer): .align() needs a BoxScope.
    Box(Modifier.fillMaxSize()) {
    if (state.isHolding) {
        Row(
            modifier = Modifier.align(Alignment.Center)
                .background(PlayerColors.Overlay.surface, RoundedCornerShape(WatermelonShapes.Radius.chip))
                .padding(horizontal = WatermelonSpacing.lg, vertical = WatermelonSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
        ) {
            if (state.holdIsLeft) WatermelonGlyph(WatermelonIcons.Rewind, null, tint = PlayerColors.Overlay.foreground, modifier = Modifier.width(24.dp).height(24.dp))
            Text("${state.holdSpeed.toInt()}×", color = PlayerColors.Overlay.foreground, style = WatermelonTypography.typography.headlineSmall)
            if (!state.holdIsLeft) WatermelonGlyph(WatermelonIcons.FastForward, null, tint = PlayerColors.Overlay.foreground, modifier = Modifier.width(24.dp).height(24.dp))
        }
    }
    if (state.showVolumeIndicator) {
        LevelIndicator(
            fraction = state.volumeFraction,
            icon = if (state.currentVolume == 0) WatermelonIcons.VolumeMute else WatermelonIcons.VolumeHigh,
            contentDescription = stringResource(R.string.cd_volume),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 24.dp)
        )
    }
    if (state.showBrightnessIndicator) {
        LevelIndicator(
            fraction = state.currentBrightness,
            icon = WatermelonIcons.BrightnessHigh,
            contentDescription = stringResource(R.string.cd_brightness),
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp)
        )
    }
    state.screenshotMessage?.let { msg ->
        Box(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 60.dp)
                .background(PlayerColors.Overlay.surface, RoundedCornerShape(WatermelonShapes.Radius.small))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) { Text(msg, color = PlayerColors.Overlay.foreground) }
    }

    if (ui.isLocked) {
        LockOverlay(
            onUnlock = { ui.unlock(); state.onLockChanged?.invoke(false) },
            modifier = Modifier.fillMaxSize()
        )
    }
    }
}