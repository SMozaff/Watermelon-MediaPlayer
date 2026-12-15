package com.watermelon.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

    WatermelonGlassSurface(
        // Edge-to-edge is enforced for targetSdk 35+, so the bar's 72dp content height and the
        // system gesture inset are separate: the inset is padding *inside* the surface, not part
        // of the 72dp. Previously NavigationBar folded the inset into its own height, squeezing
        // ~48dp of gesture area out of the labels on Android 15+.
        // The padding stays inside the surface (rather than on this modifier) so the glass
        // background still covers the gesture strip instead of stopping above the pill.
        modifier = modifier.fillMaxWidth(),
        elevated = true,
        shape = com.watermelon.ui.theme.WatermelonShapes.sheet
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            NavigationBar(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp),
                // The inset is already applied by the Column above — applying it a second time
                // inside NavigationBar would double the gesture padding and re-squeeze the row.
                windowInsets = WindowInsets(0, 0, 0, 0),
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                items.forEach { item ->
                    val selected = backStackEntry?.destination?.hierarchy?.any {
                        it.route == item.route
                    } == true

                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            if (item == BottomNavItem.FOLDERS) {
                                // Re-open the root instead of restoring the saved child stack.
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
                        icon = {
                            WatermelonGlyph(
                                icon = if (selected) item.selectedIcon else item.icon,
                                contentDescription = null, // Visible label already names this destination.
                                tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(item.labelRes),
                                // labelMedium (12sp), not labelSmall (10sp): Material guidance for
                                // navigation labels — 10sp falls below the minimum legibility floor.
                                style = WatermelonTypography.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onSurface,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            indicatorColor = WatermelonGlass.surfaceFor(WatermelonGlass.Role.Selected)
                        )
                    )
                }
            }
        }
    }
}
