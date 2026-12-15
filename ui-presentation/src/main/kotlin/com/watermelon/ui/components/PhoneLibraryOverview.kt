package com.watermelon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watermelon.ui.R
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing

/**
 * V3 phone-only library masthead. The large figure deliberately replaces the previous
 * small stand-alone results label. Always uses the caller's filtered visible count,
 * so search and selection do not display a misleading total.
 */
@Composable
fun PhoneLibraryOverview(
    title: String,
    count: Int,
    icon: Int,
    modifier: Modifier = Modifier,
    supportingText: String = stringResource(R.string.phone_v3_library_description)
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm)
            .background(
                Brush.linearGradient(listOf(scheme.primaryContainer, scheme.surfaceContainerHigh)),
                WatermelonShapes.card
            )
            .border(1.dp, scheme.outlineVariant, WatermelonShapes.card)
            .padding(WatermelonSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)) {
            Box(
                modifier = Modifier.size(44.dp).background(scheme.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                WatermelonGlyph(icon, null, tint = scheme.onPrimary, modifier = Modifier.size(25.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.phone_v3_eyebrow).uppercase(),
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                Text(title, style = MaterialTheme.typography.headlineSmall,
                    color = scheme.onSurface, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)) {
            Text(count.toString(), style = MaterialTheme.typography.displayMedium,
                color = scheme.onSurface, fontWeight = FontWeight.Bold)
            Column(modifier = Modifier.weight(1f).padding(bottom = WatermelonSpacing.xs)) {
                Text(stringResource(R.string.phone_v3_available_items),
                    style = MaterialTheme.typography.titleSmall, color = scheme.onSurface,
                    fontWeight = FontWeight.SemiBold)
                Text(supportingText, style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant, maxLines = 2)
            }
        }
    }
}
