package com.watermelon.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import com.watermelon.ui.components.ItemSizeSlider
import com.watermelon.ui.components.pinchItemSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.watermelon.common.model.FolderNode
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.components.FolderListItem
import com.watermelon.ui.components.IconType
import com.watermelon.ui.components.LabeledIconButton
import com.watermelon.ui.components.WatermelonHeader
import com.watermelon.ui.components.PhoneLibraryOverview
import com.watermelon.ui.components.FolderLoadingAnimation
import com.watermelon.ui.components.WatermelonGlassButton
import com.watermelon.ui.components.WatermelonGlassCard
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography
import com.watermelon.ui.viewmodel.BrowserRow
import com.watermelon.ui.viewmodel.FolderViewModel
import com.watermelon.ui.viewmodel.LibraryUiState

enum class FolderLayout { LIST, GRID }
enum class FolderSort { NAME, SIZE, MODIFIED, VIDEO_COUNT }

private val LayoutSaver = androidx.compose.runtime.saveable.Saver<FolderLayout, String>(
    save = { it.name },
    restore = { FolderLayout.valueOf(it) }
)

@Composable
fun FolderBrowserScreen(
    viewModel: FolderViewModel,
    onFolderClick: (FolderNode) -> Unit,
    onSettingsClick: () -> Unit = {},
    onJobsClick: () -> Unit = {},
    layout: FolderLayout = FolderLayout.LIST,
    showDurations: Boolean = true,
    showFileSize: Boolean = false,
    modifier: Modifier = Modifier
) {
    val rowsRaw by viewModel.rows.collectAsStateWithLifecycle()
    val libraryState by viewModel.libraryState.collectAsStateWithLifecycle()

    var currentLayout by rememberSaveable(layout, stateSaver = LayoutSaver) { mutableStateOf(layout) }
    var currentItemSize by rememberSaveable { mutableStateOf(com.watermelon.ui.components.ItemSize.MEDIUM) }
    var ascending by rememberSaveable { mutableStateOf(true) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var viewOptionsOpen by remember { mutableStateOf(false) }
    var currentSort by rememberSaveable { mutableStateOf(FolderSort.NAME) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val rows by remember(rowsRaw, currentSort, ascending) {
        derivedStateOf {
            val baseComparator: Comparator<FolderNode> = when (currentSort) {
                FolderSort.NAME -> compareBy { it.displayName.lowercase() }
                FolderSort.SIZE -> compareBy { it.totalSizeBytes }
                FolderSort.MODIFIED -> compareBy { it.lastModifiedAt }
                FolderSort.VIDEO_COUNT -> compareBy { it.itemCount }
            }
            val nodeComparator = if (ascending) baseComparator else java.util.Collections.reverseOrder(baseComparator)
            val folderComparator = Comparator<BrowserRow.Folder> { a, b -> nodeComparator.compare(a.node, b.node) }

            val result = mutableListOf<BrowserRow>()
            var bucket = mutableListOf<BrowserRow.Folder>()
            fun flushBucket() {
                result += bucket.sortedWith(folderComparator)
                bucket = mutableListOf()
            }
            for (row in rowsRaw) {
                when (row) {
                    is BrowserRow.Header -> { flushBucket(); result += row }
                    is BrowserRow.Folder -> bucket += row
                }
            }
            flushBucket()
            result
        }
    }

    val visibleRows = remember(rows, searchQuery) { filterBrowserRows(rows, searchQuery) }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val isScrolling by remember {
        derivedStateOf { listState.isScrollInProgress || gridState.isScrollInProgress }
    }
    // Deliberately `remember`, not `rememberSaveable`: when this destination is recreated
    // (returning from a subfolder or a configuration change) the flag must start false, so
    // the effect below can restore the saved scroll position instead of forcing it to 0.
    // Only a real browse-option change after the first composition scrolls back to the top.
    var hasAppliedBrowseOptions by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(currentSort, ascending, currentLayout, searchQuery) {
        if (hasAppliedBrowseOptions) {
            runCatching { listState.scrollToItem(0) }
            runCatching { gridState.scrollToItem(0) }
        } else {
            hasAppliedBrowseOptions = true
        }
    }

    val isGrid = currentLayout == FolderLayout.GRID
    val gridColumns = when (currentItemSize) {
        // One distinct column count per slider detent, matching VideoListScreen. This ladder
        // used to read 4/3/2/2/1, so the fourth detent redrew the grid identically.
        com.watermelon.ui.components.ItemSize.TINY -> GridCells.Fixed(5)
        com.watermelon.ui.components.ItemSize.SMALL -> GridCells.Fixed(4)
        com.watermelon.ui.components.ItemSize.MEDIUM -> GridCells.Fixed(3)
        com.watermelon.ui.components.ItemSize.LARGE -> GridCells.Fixed(2)
        com.watermelon.ui.components.ItemSize.XLARGE -> GridCells.Fixed(1)
    }

    Column(modifier = modifier.fillMaxSize()) {
        WatermelonHeader(
            title = stringResource(R.string.library_title),
            showBackButton = false,
            showSettingsButton = true,
            onSettingsClick = onSettingsClick,
            // Always visible (not only while a job is running) — WM-403's persistent entry.
            showJobsButton = true,
            onJobsClick = onJobsClick,
            modifier = Modifier.fillMaxWidth()
        )

        PhoneLibraryOverview(
            title = stringResource(R.string.library_title),
            count = visibleRows.count { it is BrowserRow.Folder },
            icon = WatermelonIcons.FolderOpen
        )
        LibrarySearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            label = stringResource(R.string.library_search_folders)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm),
        ) {
            LabeledIconButton(
                icon = IconType.DrawableIcon(WatermelonIcons.Sort),
                label = stringResource(R.string.toolbar_sort, currentSort.label()),
                onClick = { sortMenuOpen = true },
            )
            LabeledIconButton(
                icon = IconType.DrawableIcon(
                    if (isGrid) WatermelonIcons.ViewGrid else WatermelonIcons.ViewList
                ),
                label = stringResource(
                    R.string.toolbar_view,
                    stringResource(if (isGrid) R.string.layout_grid else R.string.layout_list)
                ),
                onClick = { viewOptionsOpen = true },
            )
            ItemSizeSlider(
                value = currentItemSize.ordinal,
                onValueChange = { currentItemSize = com.watermelon.ui.components.ItemSize.entries[it] },
                leadingIcon = WatermelonIcons.Folder,
                trailingIcon = WatermelonIcons.FolderOpen,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = WatermelonSpacing.xs),
            )
        }

        HorizontalDivider(
            thickness = WatermelonSpacing.hairline,
            color = WatermelonGlass.borderColor()
        )

        if (libraryState !is LibraryUiState.Content) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (val state = libraryState) {
                    LibraryUiState.Loading -> WatermelonGlassCard(
                        modifier = Modifier.padding(WatermelonSpacing.lg),
                        elevated = true
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
                            modifier = Modifier.padding(WatermelonSpacing.xl)
                        ) {
                            FolderLoadingAnimation(Modifier.size(112.dp))
                            Text(
                                stringResource(R.string.library_scanning_folders),
                                style = WatermelonTypography.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                stringResource(R.string.library_scanning_folders_hint),
                                style = WatermelonTypography.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    LibraryUiState.Empty -> WatermelonGlassCard(
                        modifier = Modifier.padding(WatermelonSpacing.lg),
                        elevated = true
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
                            modifier = Modifier.padding(WatermelonSpacing.xl)
                        ) {
                            Text(
                                stringResource(R.string.library_empty_folders_title),
                                style = WatermelonTypography.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                stringResource(R.string.library_empty_folders_body),
                                style = WatermelonTypography.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            WatermelonGlassButton(
                                onClick = viewModel::refresh,
                                selected = true
                            ) {
                                Text(stringResource(R.string.library_refresh), color = WatermelonColors.Accent)
                            }
                        }
                    }
                    is LibraryUiState.Error -> WatermelonGlassCard(
                        modifier = Modifier.padding(WatermelonSpacing.lg),
                        elevated = true
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
                            modifier = Modifier.padding(WatermelonSpacing.xl)
                        ) {
                            Text(
                                stringResource(R.string.library_error_title),
                                style = WatermelonTypography.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                stringResource(R.string.library_error_body),
                                style = WatermelonTypography.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            WatermelonGlassButton(
                                onClick = viewModel::refresh,
                                selected = true
                            ) {
                                Text(stringResource(R.string.library_try_again), color = WatermelonColors.Accent)
                            }
                        }
                    }
                    LibraryUiState.Content -> Unit
                }
            }
            return@Column
        }

        if (visibleRows.none { it is BrowserRow.Folder } && searchQuery.isNotBlank()) {
            LibraryNoMatches(onClear = { searchQuery = "" })
            return@Column
        }

        when (currentLayout) {
            FolderLayout.LIST -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().pinchItemSize(currentItemSize.ordinal) { currentItemSize = com.watermelon.ui.components.ItemSize.entries[it] }.padding(horizontal = WatermelonSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
            ) {
                visibleRows.forEach { row ->
                    when (row) {
                        is BrowserRow.Header -> item(key = "hdr-${row.titleRes}") {
                            SectionHeader(stringResource(row.titleRes))
                        }
                        is BrowserRow.Folder -> item(key = row.node.path) {
                            FolderListItem(
                                folder = row.node,
                                onClick = onFolderClick,
                                itemSize = currentItemSize,
                                isGrid = false,
                                showDurations = showDurations,
                                showFileSize = showFileSize,
                                isScrollingFast = isScrolling
                            )
                        }
                    }
                }
            }

            FolderLayout.GRID -> LazyVerticalGrid(
                state = gridState,
                columns = gridColumns,
                modifier = Modifier.fillMaxSize().pinchItemSize(currentItemSize.ordinal) { currentItemSize = com.watermelon.ui.components.ItemSize.entries[it] }.padding(WatermelonSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
            ) {
                visibleRows.forEach { row ->
                    when (row) {
                        is BrowserRow.Header -> item(
                            key = "hdr-${row.titleRes}",
                            span = { GridItemSpan(maxLineSpan) }
                        ) { SectionHeader(stringResource(row.titleRes)) }
                        is BrowserRow.Folder -> gridItems(
                            listOf(row.node), key = { it.path }
                        ) { folder ->
                            FolderListItem(
                                folder = folder,
                                onClick = onFolderClick,
                                itemSize = currentItemSize,
                                isGrid = true,
                                showDurations = showDurations,
                                showFileSize = showFileSize,
                                isScrollingFast = isScrolling
                            )
                        }
                    }
                }
            }
        }
    }

    if (sortMenuOpen) {
        AlertDialog(
            containerColor = WatermelonGlass.surfaceFor(WatermelonGlass.Role.Modal),
            tonalElevation = 0.dp,
            onDismissRequest = { sortMenuOpen = false },
            title = { Text(stringResource(R.string.sort_folders_title)) },
            text = {
                Column {
                    FolderSort.values().forEach { option ->
                        SortOptionRow(
                            label = option.label(),
                            selected = option == currentSort,
                            onClick = {
                                currentSort = option
                                sortMenuOpen = false
                            }
                        )
                    }
                    HorizontalDivider()
                    SortOptionRow(stringResource(R.string.sort_ascending), ascending) { ascending = true }
                    SortOptionRow(stringResource(R.string.sort_descending), !ascending) { ascending = false }
                }
            },
            confirmButton = {
                TextButton(onClick = { sortMenuOpen = false }) { Text(stringResource(R.string.action_done)) }
            },
        )
    }

    if (viewOptionsOpen) {
        AlertDialog(
            containerColor = WatermelonGlass.surfaceFor(WatermelonGlass.Role.Modal),
            tonalElevation = 0.dp,
            onDismissRequest = { viewOptionsOpen = false },
            title = { Text(stringResource(R.string.view_options_title)) },
            text = {
                Column {
                    FolderLayout.values().forEach { option ->
                        TextButton(
                            onClick = { currentLayout = option },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val label = stringResource(
                                if (option == FolderLayout.GRID) R.string.layout_grid else R.string.layout_list
                            )
                            Text(
                                text = if (option == currentLayout) "✓ $label" else label,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                }
            },
            confirmButton = {
                TextButton(onClick = { viewOptionsOpen = false }) { Text(stringResource(R.string.action_done)) }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = WatermelonTypography.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = WatermelonSpacing.md,
                top = WatermelonSpacing.md,
                bottom = WatermelonSpacing.xs
            )
    )
}

@Composable
private fun FolderSort.label(): String = stringResource(
    when (this) {
        FolderSort.NAME -> R.string.sort_by_name
        FolderSort.SIZE -> R.string.sort_by_size
        FolderSort.MODIFIED -> R.string.sort_by_modified
        FolderSort.VIDEO_COUNT -> R.string.sort_by_video_count
    }
)
