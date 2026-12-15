package com.watermelon.ui.components

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.watermelon.ui.R
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonTypography

/**
 * Status badge for folder/video list items — the "status badges (new / favorite /
 * duration)" component called out in the UI Design System spec. Previously this had
 * no real component: a bare [R.drawable.ic_badge_new] icon was inlined ad hoc at each
 * call site with hand-picked size/padding/tint, and [R.drawable.ic_star] existed in
 * `res/drawable/` completely unreferenced. This gives every call site the same shape,
 * spacing, and type-scale tokens instead of re-deriving them per screen.
 *
 * Three variants:
 * - [StatusBadge.New] — unplayed / newly indexed item. Uses the Watermelon Red accent,
 *   matching the pre-existing (correct) meaning of "new" in this app; the spec's
 *   Warning Yellow token is reserved for buffering/error states (Team 4), not this.
 * - [StatusBadge.Favorite] — starred item. Uses the existing but previously-unused
 *   `ic_star` asset.
 * - [StatusBadge.Duration] — text chip for a formatted duration (e.g. grid thumbnails
 *   with no room for a separate label row).
 */
object StatusBadge {

    @Composable
    fun New(modifier: Modifier = Modifier, compact: Boolean = false) {
        IconBadge(
            icon = WatermelonIcons.New,
            contentDescription = stringResource(R.string.cd_new),
            tint = WatermelonColors.Accent,
            compact = compact,
            modifier = modifier
        )
    }

    @Composable
    fun Favorite(modifier: Modifier = Modifier, compact: Boolean = false) {
        IconBadge(
            icon = WatermelonIcons.Star,
            contentDescription = stringResource(R.string.cd_favorite),
            tint = WatermelonColors.Warning,
            compact = compact,
            modifier = modifier
        )
    }

    @Composable
    fun Duration(text: String, modifier: Modifier = Modifier) {
        Text(
            text = text,
            style = WatermelonTypography.timecode,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = modifier
                .clip(WatermelonShapes.small)
                .background(WatermelonGlass.surfaceFor(WatermelonGlass.Role.ThumbnailOverlay))
                .border(1.dp, WatermelonGlass.borderFor(WatermelonGlass.Role.ThumbnailOverlay), WatermelonShapes.small)
                .padding(horizontal = WatermelonSpacing.xs, vertical = WatermelonSpacing.xs / 2)
        )
    }

    /** Row that lays out any combination of badges with consistent spacing. */
    @Composable
    fun Row(
        isNew: Boolean,
        isFavorite: Boolean,
        modifier: Modifier = Modifier,
        compact: Boolean = false
    ) {
        if (!isNew && !isFavorite) return
        androidx.compose.foundation.layout.Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.xs / 2),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isFavorite) Favorite(compact = compact)
            if (isNew) New(compact = compact)
        }
    }

    @Composable
    private fun IconBadge(
        icon: Int,
        contentDescription: String,
        tint: Color,
        compact: Boolean,
        modifier: Modifier = Modifier
    ) {
        // New/Favorite are chipped exactly like Duration below, so all three badge variants
        // share one treatment. Previously these two rendered as bare 12/14dp glyphs while
        // Duration was a bordered chip, so badges on the same thumbnail came from two
        // different visual systems. This matches the outlined-chip treatment the design
        // reference shows for REC / VHS / CC / resolution indicators.
        val size = if (compact) 22.dp else 26.dp
        val iconSize = if (compact) 12.dp else 14.dp
        Box(
            modifier = modifier
                .size(size)
                .clip(WatermelonShapes.small)
                .background(WatermelonGlass.surfaceFor(WatermelonGlass.Role.ThumbnailOverlay))
                .border(1.dp, WatermelonGlass.borderFor(WatermelonGlass.Role.ThumbnailOverlay), WatermelonShapes.small),
            contentAlignment = Alignment.Center
        ) {
            WatermelonGlyph(
                icon = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
