package com.watermelon.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watermelon.ui.R
import com.watermelon.ui.components.WatermelonGlassSurface
import com.watermelon.ui.components.WatermelonGlyph
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography

@Composable
internal fun SettingsIntro() {
    Surface(
        shape = RoundedCornerShape(WatermelonShapes.Radius.card),
        color = WatermelonColors.Accent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(WatermelonSpacing.lg)) {
            Text(
                text = stringResource(R.string.settings_intro_title),
                style = WatermelonTypography.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = WatermelonColors.Palette.PaperWhite
            )
            Text(
                text = stringResource(R.string.settings_intro_summary),
                style = WatermelonTypography.typography.bodyMedium,
                color = WatermelonColors.Palette.PaperWhite.copy(alpha = 0.84f),
                modifier = Modifier.padding(top = WatermelonSpacing.xs)
            )
        }
    }
}

@Composable
internal fun SettingsGroup(
    title: String,
    summary: String,
    initiallyExpanded: Boolean = false,
    content: @Composable () -> Unit
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    val expandLabel = stringResource(R.string.settings_expand_group, title)
    val collapseLabel = stringResource(R.string.settings_collapse_group, title)
    WatermelonGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        elevated = expanded,
        shape = com.watermelon.ui.theme.WatermelonShapes.card
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics { stateDescription = if (expanded) collapseLabel else expandLabel }
                    .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = WatermelonTypography.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = summary,
                        style = WatermelonTypography.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = WatermelonSpacing.xs / 2)
                    )
                }
                WatermelonGlyph(
                    icon = R.drawable.ic_arrow_back,
                    contentDescription = null,
                    modifier = Modifier.graphicsLayer { rotationZ = if (expanded) 90f else -90f }
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    HorizontalDivider(color = WatermelonGlass.borderColor())
                    Column(
                        modifier = Modifier.padding(
                            horizontal = WatermelonSpacing.md,
                            vertical = WatermelonSpacing.xs / 2
                        )
                    ) { content() }
                }
            }
        }
    }
}
@Composable
internal fun ToggleRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .toggleable(
                value = checked,
                onValueChange = onChange,
                role = Role.Switch
            )
            .padding(vertical = WatermelonSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = WatermelonTypography.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(end = WatermelonSpacing.md)
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = WatermelonColors.Palette.PaperWhite,
                checkedTrackColor = WatermelonColors.Accent,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                uncheckedTrackColor = WatermelonGlass.controlSurface(),
                uncheckedBorderColor = WatermelonGlass.borderColor()
            )
        )
    }
}

@Composable
internal fun TextFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    supportingText: String? = null,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = WatermelonSpacing.sm)) {
        Text(
            text = label,
            style = WatermelonTypography.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = WatermelonSpacing.xs),
            shape = RoundedCornerShape(WatermelonShapes.Radius.panel),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedContainerColor = WatermelonGlass.controlSurface(),
                unfocusedContainerColor = WatermelonGlass.controlSurface(),
                focusedBorderColor = WatermelonGlass.highlightColor(),
                unfocusedBorderColor = WatermelonGlass.borderColor(),
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
            )
        )
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = WatermelonTypography.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = WatermelonSpacing.xs)
            )
        }
    }
}

@Composable
internal fun DropdownNavRow(
    label: String,
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(role = Role.Button) { expanded = true }
                .semantics { stateDescription = value }
                .padding(vertical = WatermelonSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = WatermelonTypography.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = value,
                    style = WatermelonTypography.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                WatermelonGlyph(
                    icon = R.drawable.ic_arrow_back,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = WatermelonSpacing.xs)
                        .graphicsLayer(rotationZ = -90f)
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = WatermelonGlass.surfaceFor(WatermelonGlass.Role.Popup),
            border = BorderStroke(1.dp, WatermelonGlass.borderFor(WatermelonGlass.Role.Popup)),
            shape = com.watermelon.ui.theme.WatermelonShapes.card
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option,
                            style = WatermelonTypography.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                    modifier = Modifier.semantics { selected = option == value }
                )
            }
        }
    }
}

@Composable
internal fun NavRow(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .padding(vertical = WatermelonSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = WatermelonTypography.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = WatermelonTypography.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            WatermelonGlyph(
                icon = R.drawable.ic_arrow_back,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = WatermelonSpacing.xs)
                    .graphicsLayer(rotationZ = 180f)
            )
        }
    }
}

@Composable
internal fun StepperRow(
    label: String,
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(vertical = WatermelonSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = WatermelonTypography.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onMinus, modifier = Modifier .clip(RoundedCornerShape(WatermelonShapes.Radius.control))
                .background(WatermelonGlass.controlSurface())
                .border(1.dp, WatermelonGlass.borderColor(), RoundedCornerShape(WatermelonShapes.Radius.control))) {
                Text(
                    text = "-",
                    fontSize = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = value,
                style = WatermelonTypography.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = WatermelonSpacing.sm)
            )
            TextButton(onClick = onPlus, modifier = Modifier.clip(RoundedCornerShape(WatermelonShapes.Radius.control)).background(WatermelonGlass.controlSurface())
                .border(1.dp, WatermelonGlass.borderColor(), RoundedCornerShape(WatermelonShapes.Radius.control))) {
                Text(
                    text = "+",
                    fontSize = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
