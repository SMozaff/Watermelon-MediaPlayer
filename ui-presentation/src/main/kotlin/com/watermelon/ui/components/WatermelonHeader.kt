package com.watermelon.ui.components

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonTypography

/**
 * Watermelon MediaPlayer header with logo and branding.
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
    WatermelonGlassSurface(
        // heightIn, not height: at large font scales a titleMedium header is taller than
        // 64dp, and the old fixed height clipped it (the title could also wrap to two lines).
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
        elevated = true,
        shape = WatermelonShapes.sheet
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Vertical padding, not just the surface's 64dp minimum: the content Row is
                // top-aligned in the surface's Column, so a 48dp icon/title row left all the
                // slack below it. 48 + 2×8 = 64 keeps the content centred and stays symmetric
                // when a large font scale makes the row taller.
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
            } else {
                Box(modifier = Modifier.size(WatermelonSpacing.minTouchTarget))
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_watermelon_logo),
                    contentDescription = null, // Decorative brand mark next to the screen title.
                    tint = androidx.compose.ui.graphics.Color.Unspecified,
                    modifier = Modifier
                        .size(28.dp)
                        .padding(end = WatermelonSpacing.sm)
                )
                Text(
                    text = title,
                    style = WatermelonTypography.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    // Long folder names used to wrap and be clipped by the fixed header
                    // height; ellipsize instead so the trailing actions stay on one row.
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                if (showJobsButton) {
                    // Labelled Jobs entry point (WM-403): reachable whether or not any job is
                    // running, and announced to TalkBack through its contentDescription.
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
    }
}
