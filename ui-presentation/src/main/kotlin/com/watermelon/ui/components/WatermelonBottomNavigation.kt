package com.watermelon.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography

enum class BottomNavItem(
    val route: String,
    val icon: Int,
    val selectedIcon: Int,
    @StringRes val labelRes: Int
) {
    FOLDERS("folders", WatermelonIcons.Folder, WatermelonIcons.FolderOpen, R.string.nav_folders),
    VIDEOS("all_videos", WatermelonIcons.VideoLibrary, WatermelonIcons.VideoLibrary, R.string.nav_videos),
    PLAYLISTS("playlists", WatermelonIcons.Playlist, WatermelonIcons.Playlist, R.string.nav_playlists),
    FAVORITES("favorites", WatermelonIcons.StarBorder, WatermelonIcons.Star, R.string.nav_favorites),
    SETTINGS("settings", WatermelonIcons.Settings, WatermelonIcons.Settings, R.string.nav_settings)
}

/**
 * Studio dock: readable, consistent tab labels and a continuous red active marker. Unlike the
 * former floating-card stack, the whole bottom navigation now reads as one deliberate surface.
 */
@Composable
fun WatermelonBottomNavigation(navController: NavHostController, modifier: Modifier = Modifier) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destinations = listOf(
        BottomNavItem.FOLDERS, BottomNavItem.VIDEOS, BottomNavItem.PLAYLISTS,
        BottomNavItem.FAVORITES, BottomNavItem.SETTINGS
    )
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth()
            .background(scheme.surface)
            .navigationBarsPadding()
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = WatermelonSpacing.sm, vertical = WatermelonSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            destinations.forEach { item ->
                val selected = backStackEntry?.destination?.hierarchy?.any { it.route == item.route } == true
                val foreground = if (selected) scheme.onSurface else scheme.onSurfaceVariant
                Column(
                    modifier = Modifier.weight(1f)
                        .heightIn(min = 64.dp)
                        .background(
                            if (selected) scheme.primaryContainer else Color.Transparent,
                            WatermelonShapes.control
                        )
                        .semantics { this.selected = selected }
                        .clickable(role = Role.Tab) {
                            if (item == BottomNavItem.FOLDERS) {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                                    launchSingleTop = true
                                    restoreState = false
                                }
                            } else {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(3.dp)
                            .background(if (selected) scheme.primary else Color.Transparent)
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = WatermelonSpacing.xs, vertical = WatermelonSpacing.sm),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.xs)
                    ) {
                        WatermelonGlyph(
                            icon = if (selected) item.selectedIcon else item.icon,
                            contentDescription = null,
                            tint = if (selected) scheme.primary else foreground,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = stringResource(item.labelRes),
                            style = WatermelonTypography.typography.labelSmall,
                            color = foreground,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
