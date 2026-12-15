package com.watermelon.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonShapes
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonTypography

/**
 * Bottom navigation bar for Watermelon MediaPlayer.
 * Implements the "Bottom navigation" requirement from the UI Design System.
 *
 * Labels are string resources so the bar localizes with the app (fa/ar) instead of
 * shipping English-only literals.
 */
enum class BottomNavItem(
    val route: String,
    val icon: Int,
    val selectedIcon: Int,
    @StringRes val labelRes: Int
) {
    FOLDERS(
        route = "folders",
        icon = WatermelonIcons.Folder,
        selectedIcon = WatermelonIcons.FolderOpen,
        labelRes = R.string.nav_folders
    ),
    VIDEOS(
        route = "all_videos",
        icon = WatermelonIcons.VideoLibrary,
        selectedIcon = WatermelonIcons.VideoLibrary,
        labelRes = R.string.nav_videos
    ),
    PLAYLISTS(
        route = "playlists",
        icon = WatermelonIcons.Playlist,
        selectedIcon = WatermelonIcons.Playlist,
        labelRes = R.string.nav_playlists
    ),
    FAVORITES(
        route = "favorites",
        icon = WatermelonIcons.StarBorder,
        selectedIcon = WatermelonIcons.Star,
        labelRes = R.string.nav_favorites
    ),
    SETTINGS(
        route = "settings",
        icon = WatermelonIcons.Settings,
        selectedIcon = WatermelonIcons.Settings,
        labelRes = R.string.nav_settings
    )
}

@Composable
fun WatermelonBottomNavigation(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val items = listOf(
        BottomNavItem.FOLDERS,
        BottomNavItem.VIDEOS,
        BottomNavItem.PLAYLISTS,
        BottomNavItem.FAVORITES,
        BottomNavItem.SETTINGS
    )

    val scheme = MaterialTheme.colorScheme
    val currentRoute = backStackEntry?.destination
    // Compact but clearly differentiated phone navigation: floating rail with a selected
    // raised capsule, branded icon badge and a persistent caption on every destination.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(scheme.surface)
            .navigationBarsPadding()
            .padding(horizontal = WatermelonSpacing.sm, vertical = WatermelonSpacing.sm)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(scheme.surfaceContainerHigh, WatermelonShapes.card)
                .border(1.dp, scheme.outlineVariant, WatermelonShapes.card)
                .padding(WatermelonSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val selected = currentRoute?.hierarchy?.any { it.route == item.route } == true
                val itemColor = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (selected) scheme.primaryContainer else Color.Transparent, WatermelonShapes.control)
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
                        }
                        .padding(vertical = WatermelonSpacing.sm, horizontal = WatermelonSpacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.xs)
                ) {
                    Box(modifier = Modifier.size(30.dp)
                        .background(if (selected) scheme.primary else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        WatermelonGlyph(
                            icon = if (selected) item.selectedIcon else item.icon,
                            contentDescription = null,
                            tint = if (selected) scheme.onPrimary else itemColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = stringResource(item.labelRes),
                        style = WatermelonTypography.typography.labelSmall,
                        color = itemColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
