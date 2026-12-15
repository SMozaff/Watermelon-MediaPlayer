package com.watermelon.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.WatermelonIcons

/**
 * Shared Watermelon Glass surface.
 *
 * There is deliberately no `blur` argument. It used to exist here and be passed at four call
 * sites, but was never applied: Compose's `blur` modifier blurs the primitive itself rather than
 * arbitrary content behind it, so a "backdrop blur" is not expressible this way. Readability
 * comes from the semantic surface role and border hierarchy below, which is why the parameter was
 * removed rather than left in place implying an effect that did not exist.
 */
@Composable
fun WatermelonGlassSurface(
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    role: WatermelonGlass.Role = if (elevated) WatermelonGlass.Role.Control else WatermelonGlass.Role.Card,
    shape: RoundedCornerShape = WatermelonShapes.card,
    border: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val fill = WatermelonGlass.surfaceFor(role)
    val borderColor = WatermelonGlass.borderFor(role)

    Surface(
        modifier = modifier,
        shape = shape,
        color = fill,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (border) BorderStroke(1.dp, borderColor) else null,
        tonalElevation = 0.dp,
        shadowElevation = WatermelonGlass.shadowElevationFor(role),
        content = { Column(content = content) }
    )
}

@Composable
fun WatermelonGlassCard(
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    role: WatermelonGlass.Role = if (elevated) WatermelonGlass.Role.Control else WatermelonGlass.Role.Card,
    content: @Composable ColumnScope.() -> Unit
) = WatermelonGlassSurface(
    modifier = modifier,
    elevated = elevated,
    role = role,
    shape = WatermelonShapes.card,
    content = content
)

@Composable
fun WatermelonGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val role = componentRole(enabled, selected)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fill = WatermelonGlass.surfaceFor(role)
    val borderColor = componentBorder(role, focused)

    Row(
        modifier = modifier
            .sizeIn(minWidth = WatermelonSpacing.minTouchTarget, minHeight = WatermelonSpacing.minTouchTarget)
            .shadow(WatermelonGlass.shadowElevationFor(role), WatermelonShapes.control)
            .clip(WatermelonShapes.control)
            .background(fill)
            .border(if (focused && enabled) 2.dp else WatermelonSpacing.hairline, borderColor, WatermelonShapes.control)
            .semantics { this.selected = selected }
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
fun WatermelonGlassIconButton(
    onClick: () -> Unit,
    icon: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true
) {
    val role = componentRole(enabled, selected)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val tint = componentForeground(enabled, selected, MaterialTheme.colorScheme.onSurface)

    Box(
        modifier = modifier
            .shadow(WatermelonGlass.shadowElevationFor(role), WatermelonShapes.control)
            .clip(WatermelonShapes.control)
            .background(WatermelonGlass.surfaceFor(role))
            .border(
                if (focused && enabled) 2.dp else WatermelonSpacing.hairline,
                componentBorder(role, focused),
                WatermelonShapes.control
            ),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interaction,
            modifier = Modifier.semantics { this.selected = selected }
        ) {
            WatermelonGlyph(
                icon,
                contentDescription = contentDescription,
                tint = tint
            )
        }
    }
}

@Composable
fun WatermelonGlassPanel(
    modifier: Modifier = Modifier,
    elevated: Boolean = true,
    role: WatermelonGlass.Role = WatermelonGlass.Role.Modal,
    content: @Composable ColumnScope.() -> Unit
) = WatermelonGlassSurface(
    modifier = modifier,
    elevated = elevated,
    role = role,
    shape = WatermelonShapes.sheet,
    content = content
)

@Composable
fun WatermelonGlassDivider(
    modifier: Modifier = Modifier,
    color: Color = WatermelonGlass.borderColor()
) {
    Box(
        modifier = modifier
            .background(color)
    )
}
