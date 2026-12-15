package com.watermelon.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import com.watermelon.ui.R
import com.watermelon.ui.theme.WatermelonTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography
import com.watermelon.ui.components.WatermelonGlassCard
import com.watermelon.ui.components.WatermelonGlassButton
import com.watermelon.ui.theme.WatermelonGlass

/**
 * Design System Showcase screen displaying the Watermelon MediaPlayer color palette.
 * Implements the "Color palette showcase" requirement from the UI Design System.
 */
@Composable
fun DesignSystemScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(WatermelonSpacing.md),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.lg)
    ) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
        // Header
        Text(
            text = stringResource(R.string.design_system_v2_title),
            style = WatermelonTypography.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = stringResource(R.string.design_system_v2_glass),
            style = WatermelonTypography.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        GlassSurfaceShowcase()
        SemanticColorShowcase()

        // Color Palette Section
        Text(
            text = "Color Palette",
            style = WatermelonTypography.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.sm))

        // Primary Colors
        ColorPaletteRow(
            title = "Primary",
            colors = listOf(
                ColorItem(WatermelonColors.Palette.WatermelonRed, "Watermelon Red", "#E63946", "Primary brand accent"),
                ColorItem(WatermelonColors.Accent, "Accent", "#E63946", "Primary actions")
            )
        )

        // Surface Colors
        ColorPaletteRow(
            title = "Surface",
            colors = listOf(
                ColorItem(WatermelonColors.Palette.DeepCarbon, "Deep Carbon", "#0D0D0D", "OLED background"),
                ColorItem(WatermelonColors.Palette.SlateGray, "Slate Gray", "#1A1A1A", "Elevated surfaces")
            )
        )

        // Text Colors
        ColorPaletteRow(
            title = "Text",
            colors = listOf(
                ColorItem(WatermelonColors.Palette.PaperWhite, "Paper White", "#F1FAEE", "Primary text")
            )
        )

        // Accent Colors
        ColorPaletteRow(
            title = "Accent & Secondary",
            colors = listOf(
                ColorItem(WatermelonColors.Palette.SoftTeal, "Soft Teal", "#457B9D", "Secondary accent"),
                ColorItem(WatermelonColors.AccentVariant, "Accent Variant", "#457B9D", "Secondary actions")
            )
        )

        // Warning Colors
        ColorPaletteRow(
            title = "Warning & Status",
            colors = listOf(
                ColorItem(WatermelonColors.Palette.WarningYellow, "Warning Yellow", "#F4A261", "Warnings, buffering"),
                ColorItem(WatermelonColors.Warning, "Warning", "#F4A261", "Status indicators")
            )
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.xl))

        // Typography Section
        Text(
            text = "Typography",
            style = WatermelonTypography.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.sm))

        TypographyShowcase()

        Spacer(modifier = Modifier.height(WatermelonSpacing.xl))

        // Spacing Section
        Text(
            text = "Spacing System",
            style = WatermelonTypography.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.sm))

        SpacingShowcase()

        Spacer(modifier = Modifier.height(WatermelonSpacing.xl))

        // Shapes Section
        Text(
            text = "Shapes",
            style = WatermelonTypography.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.sm))

        ShapesShowcase()
    }
}

@Composable
private fun GlassSurfaceShowcase() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            WatermelonGlassCard(modifier = Modifier.weight(1f), elevated = false) {
                Text(text = "Glass Surface", style = WatermelonTypography.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(WatermelonSpacing.md))
                Text(text = "Role.Card · ${WatermelonGlass.shadowElevationFor(WatermelonGlass.Role.Card)} elevation", style = WatermelonTypography.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = WatermelonSpacing.md))
            }
            WatermelonGlassCard(modifier = Modifier.weight(1f), elevated = true) {
                Text(text = "Elevated Glass", style = WatermelonTypography.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(WatermelonSpacing.md))
                Text(text = "Role.Control · ${WatermelonGlass.shadowElevationFor(WatermelonGlass.Role.Control)} elevation", style = WatermelonTypography.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = WatermelonSpacing.md))
            }
        }
        var selected by rememberSaveable { mutableStateOf(false) }
        WatermelonGlassButton(onClick = { selected = !selected }, selected = selected) {
            Text(stringResource(if (selected) R.string.design_system_v2_selected else R.string.design_system_v2_default))
        }
        WatermelonGlassButton(onClick = {}, enabled = false) {
            Text(stringResource(R.string.design_system_v2_disabled), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The role labels are API identifiers, intentionally not translated. */
@Composable
private fun SemanticColorShowcase() {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)) {
        Text(stringResource(R.string.design_system_v2_roles), style = MaterialTheme.typography.titleLarge)
        listOf(
            Triple("primary / onPrimary", scheme.primary, scheme.onPrimary),
            Triple("secondary / onSecondary", scheme.secondary, scheme.onSecondary),
            Triple("tertiary / onTertiary", scheme.tertiary, scheme.onTertiary),
            Triple("error / onError", scheme.error, scheme.onError),
            Triple("surface / onSurface", scheme.surface, scheme.onSurface),
            Triple("surfaceContainerHigh / onSurface", scheme.surfaceContainerHigh, scheme.onSurface)
        ).forEach { (name, fill, ink) ->
            Text(name, color = ink, modifier = Modifier.fillMaxWidth()
                .background(fill, WatermelonShapes.control).padding(WatermelonSpacing.md))
        }
        WatermelonGlass.Role.entries.forEach { role ->
            WatermelonGlassCard(modifier = Modifier.fillMaxWidth(), role = role) {
                Text(role.name, modifier = Modifier.padding(WatermelonSpacing.md),
                    color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun ColorPaletteRow(
    title: String,
    colors: List<ColorItem>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
    ) {
        Text(
            text = title,
            style = WatermelonTypography.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
        ) {
            colors.forEach { colorItem ->
                ColorSwatch(
                    color = colorItem.color,
                    name = colorItem.name,
                    hex = colorItem.hex,
                    description = colorItem.description,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ColorSwatch(
    color: Color,
    name: String,
    hex: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(color, WatermelonShapes.card)
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.xs))

        Text(
            text = name,
            style = WatermelonTypography.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )

        Text(
            text = hex,
            style = WatermelonTypography.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            text = description,
            style = WatermelonTypography.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TypographyShowcase() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
    ) {
        TypographySample("Display Large", WatermelonTypography.typography.displayLarge)
        TypographySample("Title Large", WatermelonTypography.typography.titleLarge)
        TypographySample("Title Medium", WatermelonTypography.typography.titleMedium)
        TypographySample("Body Large", WatermelonTypography.typography.bodyLarge)
        TypographySample("Body Medium", WatermelonTypography.typography.bodyMedium)
        TypographySample("Label Large", WatermelonTypography.typography.labelLarge)
        TypographySample("Label Medium", WatermelonTypography.typography.labelMedium)
        TypographySample("Label Small", WatermelonTypography.typography.labelSmall)
        TypographySample("Timecode", WatermelonTypography.timecode)
    }
}

@Composable
private fun TypographySample(
    name: String,
    style: androidx.compose.ui.text.TextStyle
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "The quick brown fox jumps over the lazy dog 1234567890",
            style = style,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = name,
            style = WatermelonTypography.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SpacingShowcase() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
    ) {
        SpacingSample("xs", WatermelonSpacing.xs)
        SpacingSample("sm", WatermelonSpacing.sm)
        SpacingSample("md", WatermelonSpacing.md)
        SpacingSample("lg", WatermelonSpacing.lg)
        SpacingSample("xl", WatermelonSpacing.xl)
        SpacingSample("hairline", WatermelonSpacing.hairline)
    }
}

@Composable
private fun SpacingSample(
    name: String,
    spacing: androidx.compose.ui.unit.Dp
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(spacing, 40.dp)
                .background(WatermelonColors.Accent, WatermelonShapes.sharp)
        )
        Spacer(modifier = Modifier.size(WatermelonSpacing.sm))
        Text(
            text = "$name: ${spacing.value}dp",
            style = WatermelonTypography.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ShapesShowcase() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            ShapeSample("Sharp", WatermelonShapes.sharp)
            ShapeSample("Small", WatermelonShapes.small)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            ShapeSample("Control", WatermelonShapes.control)
            ShapeSample("Card", WatermelonShapes.card)
        }
    }
}

@Composable
private fun ShapeSample(
    name: String,
    shape: androidx.compose.foundation.shape.RoundedCornerShape
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(100.dp)
                .background(WatermelonColors.Accent, shape)
        )
        Spacer(modifier = Modifier.height(WatermelonSpacing.xs))
        Text(
            text = name,
            style = WatermelonTypography.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

data class ColorItem(
    val color: Color,
    val name: String,
    val hex: String,
    val description: String
)

@Preview
@Composable
private fun DesignSystemScreenPreview() {
    WatermelonTheme { DesignSystemScreen(onBack = {}) }
}

@Preview
@Composable
private fun DesignSystemScreenLightPreview() {
    WatermelonTheme(darkTheme = false) { DesignSystemScreen(onBack = {}) }
}

@Preview
@Composable
private fun DesignSystemScreenRtlPreview() {
    WatermelonTheme(forceRtl = true) { DesignSystemScreen(onBack = {}) }
}
