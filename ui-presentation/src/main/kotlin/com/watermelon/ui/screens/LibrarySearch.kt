package com.watermelon.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Brush
import com.watermelon.ui.theme.WatermelonColors
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.components.WatermelonGlassCard
import com.watermelon.ui.components.WatermelonGlyph
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.viewmodel.BrowserRow

/** Match every whitespace-separated term, case-insensitively, across searchable fields. */
internal fun matchesLibraryQuery(query: String, vararg fields: String): Boolean {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return terms.all { term -> fields.any { field -> field.contains(term, ignoreCase = true) } }
}

/** Preserve section order and remove headers whose sections have no matching folders. */
internal fun filterBrowserRows(rows: List<BrowserRow>, query: String): List<BrowserRow> {
    if (query.isBlank()) return rows
    return buildList {
        var pendingHeader: BrowserRow.Header? = null
        for (row in rows) {
            when (row) {
                is BrowserRow.Header -> pendingHeader = row
                is BrowserRow.Folder -> if (matchesLibraryQuery(query, row.node.displayName)) {
                    pendingHeader?.let { add(it) }
                    pendingHeader = null
                    add(row)
                }
            }
        }
    }
}

@Composable
internal fun LibrarySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm)
            .background(MaterialTheme.colorScheme.surfaceContainerLow, WatermelonShapes.card)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, WatermelonShapes.card)
    ) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        shape = WatermelonShapes.card,
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        ),
        leadingIcon = {
            WatermelonGlyph(WatermelonIcons.Search, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }, enabled = enabled) {
                    WatermelonGlyph(WatermelonIcons.Close,
                        contentDescription = stringResource(R.string.library_clear_search),
                        tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        } else null,
        modifier = Modifier.fillMaxWidth()
    )
    Box(
        modifier = Modifier.fillMaxWidth().height(2.dp)
            .background(Brush.horizontalGradient(listOf(
                WatermelonColors.Accent,
                WatermelonColors.Accent.copy(alpha = 0.06f)
            )))
    )
    }
}

@Composable
internal fun LibraryResultCount(count: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.library_result_count, count),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.xs)
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
internal fun LibraryNoMatches(onClear: () -> Unit, modifier: Modifier = Modifier) {
    WatermelonGlassCard(modifier = modifier.fillMaxWidth().padding(WatermelonSpacing.md)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(WatermelonSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
        ) {
            Text(stringResource(R.string.library_no_matches),
                style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(stringResource(R.string.library_no_matches_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            TextButton(onClick = onClear) { Text(stringResource(R.string.library_clear_search)) }
        }
    }
}
