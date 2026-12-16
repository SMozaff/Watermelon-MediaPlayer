package com.watermelon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonSpacing

/** Shared visual state policy. Disabled wins over selection; focus wins over enabled borders. */
internal fun componentRole(enabled: Boolean, selected: Boolean): WatermelonGlass.Role = when {
    !enabled -> WatermelonGlass.Role.Disabled
    selected -> WatermelonGlass.Role.Selected
    else -> WatermelonGlass.Role.Control
}

@Composable
internal fun componentBorder(role: WatermelonGlass.Role, focused: Boolean = false): Color =
    if (focused && role != WatermelonGlass.Role.Disabled) MaterialTheme.colorScheme.onSurface
    else WatermelonGlass.borderFor(role)

@Composable
internal fun componentForeground(enabled: Boolean, selected: Boolean, normal: Color): Color = when {
    !enabled -> normal.copy(alpha = 0.38f)
    // Use readable ink on the translucent selected surface. The outline retains the brand accent.
    selected -> MaterialTheme.colorScheme.onSurface
    else -> normal
}

@Composable
internal fun Modifier.mediaCardSurface(
    shape: RoundedCornerShape,
    selected: Boolean = false,
    focused: Boolean = false
): Modifier {
    val role = if (selected) WatermelonGlass.Role.Selected else WatermelonGlass.Role.Card
    return background(
        if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLow,
        shape
    ).border(
            width = if (selected || focused) 2.dp else WatermelonSpacing.hairline,
            color = componentBorder(role, focused),
            shape = shape
        )
}
