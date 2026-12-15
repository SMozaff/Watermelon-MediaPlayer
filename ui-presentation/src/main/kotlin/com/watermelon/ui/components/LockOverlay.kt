package com.watermelon.ui.components

import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.rememberUpdatedState
import com.watermelon.ui.R
import com.watermelon.ui.theme.PlayerColors
import com.watermelon.ui.theme.WatermelonSpacing

/**
 * Full-screen lock overlay. Blocks all touch to the player beneath. Two corner lock handles;
 * drag BOTH up past the threshold to unlock. Handles are ALWAYS visible while locked (simpler
 * and more discoverable than hide-until-touch, which was confusing).
 *
 * Each handle owns its own vertical-drag detector and consumes its own events, so dragging one
 * never leaks to the backdrop or the player. The backdrop itself only shows a hint on tap.
 */
@Composable
fun LockOverlay(
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    var heightPx by remember { mutableFloatStateOf(1f) }
    var leftProgress by remember { mutableFloatStateOf(0f) }
    var rightProgress by remember { mutableFloatStateOf(0f) }
    var showHint by remember { mutableStateOf(true) }
    var showUnlockConfirmation by remember { mutableStateOf(false) }
    val unlockActionLabel = stringResource(R.string.player_accessible_unlock)

    val threshold = 0.6f
    var unlocked by remember { mutableStateOf(false) }
    LaunchedEffect(leftProgress, rightProgress) {
        if (!unlocked && leftProgress >= threshold && rightProgress >= threshold) {
            unlocked = true
            onUnlock()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics { customActions = listOf(CustomAccessibilityAction(unlockActionLabel) { showUnlockConfirmation = true; true }) }
            .onSizeChanged { heightPx = it.height.toFloat().coerceAtLeast(1f) }
            // Backdrop swallows taps so the player beneath gets nothing.
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, _ -> showHint = true }
            }
    ) {
        if (showHint) {
            Text(
                stringResource(R.string.cd_slide_both_locks),
                color = PlayerColors.Overlay.foreground,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = WatermelonSpacing.xl + WatermelonSpacing.md)
                    .padding(horizontal = WatermelonSpacing.md)
                    .background(PlayerColors.Overlay.surface, com.watermelon.ui.theme.WatermelonShapes.control)
                    .padding(WatermelonSpacing.sm)
            )
        }
        LockHandle(
            progress = leftProgress,
            onDrag = { delta -> leftProgress = (leftProgress - delta / (heightPx * 0.20f)).coerceIn(0f, 1f) },
            onRelease = { if (!unlocked) leftProgress = 0f },
            modifier = Modifier.align(Alignment.BottomStart).padding(start = WatermelonSpacing.xl, bottom = WatermelonSpacing.xl + WatermelonSpacing.sm)
        )
        LockHandle(
            progress = rightProgress,
            onDrag = { delta -> rightProgress = (rightProgress - delta / (heightPx * 0.20f)).coerceIn(0f, 1f) },
            onRelease = { if (!unlocked) rightProgress = 0f },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = WatermelonSpacing.xl, bottom = WatermelonSpacing.xl + WatermelonSpacing.sm)
        )
    }
    if (showUnlockConfirmation) {
        AlertDialog(
            onDismissRequest = { showUnlockConfirmation = false },
            title = { Text(stringResource(R.string.player_accessible_unlock)) },
            text = { Text(stringResource(R.string.player_accessible_unlock_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    showUnlockConfirmation = false
                    if (!unlocked) { unlocked = true; onUnlock() }
                }) { Text(stringResource(R.string.player_accessible_unlock)) }
            },
            dismissButton = {
                TextButton(onClick = { showUnlockConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun LockHandle(
    progress: Float,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animated by animateFloatAsState(progress, label = "lockSlide")
    val open = progress >= 0.6f
    Box(
        modifier = modifier
            .size(56.dp)
            .graphicsLayer { translationY = -animated * 120f }
            // Fully round — this is a circular slide-puck affordance, not a card, so it's
            // kept outside the shared card/control shape scale (spec's single named
            // exception pattern) rather than forced onto WatermelonShapes.card's 14dp.
            .background(PlayerColors.current.sheetBackground.copy(alpha = 0.9f), CircleShape)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { onRelease() },
                    onDragCancel = { onRelease() }
                ) { change, dragAmount ->
                    onDrag(dragAmount)
                    change.consume()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painterResource(if (open) R.drawable.ic_lock_open else R.drawable.ic_lock),
            contentDescription = stringResource(R.string.cd_slide_up_to_unlock),
            tint = Color.Unspecified,
            modifier = Modifier.size(26.dp)
        )
    }
}
