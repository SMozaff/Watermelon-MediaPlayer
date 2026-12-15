package com.watermelon.ui.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Brush
import com.watermelon.ui.theme.WatermelonColors
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.LazyListState
import com.watermelon.ui.R
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing

/** Shared overscan dimensions, backed by the existing TV resources. */
internal object TvLayout {
    val horizontal: androidx.compose.ui.unit.Dp
        @Composable get() = dimensionResource(R.dimen.tv_overscan_horizontal)
    val vertical: androidx.compose.ui.unit.Dp
        @Composable get() = dimensionResource(R.dimen.tv_overscan_vertical)
}

internal fun tvRestoreIndex(keys: List<String>, savedKey: String?): Int =
    keys.indexOf(savedKey).takeIf { it >= 0 } ?: 0

/** Restore the last focused row by stable identity, not by its old list position. */
@Composable
internal fun rememberTvListFocus(keys: List<String>, listState: LazyListState, headerItems: Int = 0): TvListFocus {
    var savedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val requester = remember { FocusRequester() }
    var restored by remember { mutableStateOf(false) }
    val target = keys.getOrNull(tvRestoreIndex(keys, savedKey))
    LaunchedEffect(keys, target) {
        if (!restored && target != null) {
            listState.scrollToItem(tvRestoreIndex(keys, savedKey) + headerItems)
            withFrameNanos { }
            restored = requester.requestFocus()
        }
    }
    return TvListFocus(target, requester) { savedKey = it }
}

internal class TvListFocus(
    private val target: String?,
    private val requester: FocusRequester,
    private val onFocused: (String) -> Unit
) {
    fun modifier(key: String): Modifier =
        (if (key == target) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged { if (it.isFocused) onFocused(key) }
}

/**
 * The common Android TV header. Its horizontal padding matches the project's overscan-safe TV
 * surfaces and its optional supporting copy explains the current remote action rather than
 * relying on a touch-only affordance.
 */
@Composable
fun TvScreenHeader(
    title: String,
    supportingText: String? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(
                start = TvLayout.horizontal,
                top = TvLayout.vertical,
                end = TvLayout.horizontal,
                bottom = WatermelonSpacing.sm
            )
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier.padding(vertical = WatermelonSpacing.sm)
                .fillMaxWidth().height(3.dp)
                .background(Brush.horizontalGradient(listOf(WatermelonColors.Accent, WatermelonColors.Accent.copy(alpha = 0.05f))))
        )
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = WatermelonSpacing.xs)
            )
        }
    }
}

/**
 * A remote-first clickable surface with a dedicated focus color, non-color scale cue, and a
 * sufficiently large visual target for a ten-foot interface. Surface owns click semantics, so
 * this component keeps keyboard, D-pad, and accessibility activation on the same action path.
 */
@Composable
fun TvFocusableSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = WatermelonShapes.card,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (focused && enabled) 1.025f else 1f,
        label = "tvSurfaceFocusScale"
    )

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = WatermelonSpacing.minTvTarget)
            .scale(scale)
            .border(
                width = if (focused && enabled) 3.dp else WatermelonSpacing.hairline,
                color = if (focused && enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                shape = shape
            ),
        content = content
    )
}
