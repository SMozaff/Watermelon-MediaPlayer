package com.watermelon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography

/**
 * Studio toolbar: flat elevated ink, a strong brand/title lockup and a thin accent baseline.
 * Existing navigation actions remain 48dp touch targets with unchanged callbacks.
 */
@Composable
fun WatermelonHeader(
    title: String,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = false,
    onBackClick: () -> Unit = {},
    showSettingsButton: Boolean = false,
    onSettingsClick: () -> Unit = {},
    showMenuButton: Boolean = false,
    onMenuClick: () -> Unit = {},
    showJobsButton: Boolean = false,
    onJobsClick: () -> Unit = {}
) {
    Column(modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (showBackButton) {
                WatermelonGlassIconButton(
                    onClick = onBackClick,
                    icon = WatermelonIcons.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    modifier = Modifier.size(WatermelonSpacing.minTouchTarget)
                )
            }
            Row(
                modifier = Modifier.weight(1f).padding(start = if (showBackButton) WatermelonSpacing.sm else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
            ) {
                Box(
                    modifier = Modifier.size(40.dp).background(
                        MaterialTheme.colorScheme.primaryContainer,
                        com.watermelon.ui.theme.WatermelonShapes.control
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_watermelon_logo),
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.Unspecified,
                        modifier = Modifier.size(27.dp)
                    )
                }
                Text(
                    text = title,
                    style = WatermelonTypography.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showJobsButton) {
                    WatermelonGlassIconButton(
                        onClick = onJobsClick,
                        icon = WatermelonIcons.Jobs,
                        contentDescription = stringResource(R.string.cd_jobs),
                        modifier = Modifier.size(WatermelonSpacing.minTouchTarget)
                    )
                }
                if (showSettingsButton) {
                    WatermelonGlassIconButton(
                        onClick = onSettingsClick,
                        icon = WatermelonIcons.Settings,
                        contentDescription = stringResource(R.string.cd_settings),
                        modifier = Modifier.size(WatermelonSpacing.minTouchTarget)
                    )
                }
                if (showMenuButton) {
                    WatermelonGlassIconButton(
                        onClick = onMenuClick,
                        icon = WatermelonIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_menu),
                        modifier = Modifier.size(WatermelonSpacing.minTouchTarget)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(WatermelonColors.Accent, WatermelonColors.Accent.copy(alpha = 0.12f))
                    )
                )
        )
    }
}
