package com.watermelon.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.ln
import kotlin.math.roundToInt

/** Preserve normal one-finger scrolling and clicks; resize only after a two-finger pinch. */
@Composable
internal fun Modifier.pinchItemSize(index: Int, onSizeChange: (Int) -> Unit): Modifier {
    val latestIndex by rememberUpdatedState(index)
    val latestChange by rememberUpdatedState(onSizeChange)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var zoom = 1f
            var start = latestIndex
            var pinching = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    if (!pinching) { start = latestIndex; pinching = true }
                    zoom *= event.calculateZoom()
                    event.changes.forEach { it.consume() }
                } else if (pinching) {
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
            if (pinching && zoom.isFinite() && zoom > 0f) {
                val delta = (ln(zoom) / ln(1.25f)).roundToInt()
                val target = (start + delta).coerceIn(0, 4)
                if (target != start) latestChange(target)
            }
        }
    }
}
