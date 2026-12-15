package com.watermelon.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonTypography
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.watermelon.ui.theme.PlayerColors
import com.watermelon.ui.theme.WatermelonSpacing

/**
 * Transient brightness/volume indicator shown during a vertical drag gesture. A vertical
 * capsule track filled (bottom-up) by [fraction], with a level-aware [icon] above it.
 * All colors from [PlayerColors] tokens.
 *
 * The caller decides when to show/hide this (e.g. fade out shortly after the gesture ends).
 *
 * [isWarning] routes the fill/icon tint to the Warning Yellow semantic token instead of
 * the normal accent-driven [PlayerColors.Scheme.levelFill] — reused by callers that want
 * this same vertical-capsule HUD language for a transient buffering/caution state, kept
 * visually distinct from hard errors (which stay red).
 */
@Composable
fun LevelIndicator(
    fraction: Float,
    icon: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false
) {
    val level = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    Column(
        modifier = modifier
            .width(64.dp)
            .height(180.dp)
            .background(PlayerColors.Overlay.surface, WatermelonShapes.card)
            .padding(WatermelonSpacing.sm)
            .semantics {
                this.contentDescription = contentDescription
                progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
    ) {
        WatermelonGlyph(
            icon = icon,
            contentDescription = null,
            tint = if (isWarning) PlayerColors.Overlay.warning else PlayerColors.Overlay.foreground,
            modifier = Modifier.size(24.dp)
        )
        Canvas(modifier = Modifier.weight(1f).width(8.dp)) {
            drawLevel(level, isWarning)
        }
        Text(
            text = androidx.compose.ui.res.stringResource(com.watermelon.ui.R.string.player_level_percent, (level * 100).roundToInt()),
            color = PlayerColors.Overlay.foreground,
            style = WatermelonTypography.timecode
        )
    }
}

private fun DrawScope.drawLevel(fraction: Float, isWarning: Boolean) {
    val w = size.width
    val h = size.height
    val radius = CornerRadius(w / 2f, w / 2f)
    // track
    drawRoundRect(
        color = PlayerColors.Overlay.track,
        topLeft = Offset(0f, 0f),
        size = Size(w, h),
        cornerRadius = radius
    )
    // fill from the bottom up
    val fillH = h * fraction
    drawRoundRect(
        color = if (isWarning) PlayerColors.Overlay.warning else PlayerColors.Overlay.fill,
        topLeft = Offset(0f, h - fillH),
        size = Size(w, fillH),
        cornerRadius = radius
    )
}
