package com.watermelon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watermelon.ui.R
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing

/**
 * Watermelon Studio masthead. A deliberately illustrated, full-width editorial hero:
 * the left stack carries actual library state, while the right media-disc motif provides
 * a recognisable brand landmark without a downloaded image or decorative bitmap.
 *
 * Counts are always provided by the caller's visible filtered results. Nothing in this
 * surface relies on fixed English strings or static sample-library data.
 */
@Composable
fun PhoneLibraryOverview(
    title: String,
    count: Int,
    icon: Int,
    modifier: Modifier = Modifier,
    supportingText: String = stringResource(R.string.phone_v3_library_description)
) {
    val ink = Color(0xFF0D1216)
    val coral = WatermelonColors.Accent
    val paper = Color(0xFFF9F8F3)
    val muted = Color(0xFFBCC7C7)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm)
            .clip(WatermelonShapes.card)
            .background(Brush.linearGradient(listOf(Color(0xFF243039), ink)))
            .border(1.dp, coral.copy(alpha = 0.38f), WatermelonShapes.card)
    ) {
        // The narrow brand rail ties the hero to the selected navigation state and thumbnails.
        Box(Modifier.fillMaxWidth().height(5.dp).background(coral))
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                start = WatermelonSpacing.lg,
                top = WatermelonSpacing.lg,
                end = WatermelonSpacing.md,
                bottom = WatermelonSpacing.md
            ),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)) {
                    Box(Modifier.size(8.dp).background(coral, CircleShape))
                    Text(
                        stringResource(R.string.phone_v3_eyebrow).uppercase(),
                        style = MaterialTheme.typography.labelLarge,
                        color = muted,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = paper,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // A media-disc graphic: bright accent on a carbon disc, not a clickable button.
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .background(Color(0xFF354047), CircleShape)
                    .border(2.dp, Color(0xFF536068), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.size(66.dp)
                        .border(1.dp, muted.copy(alpha = 0.4f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(46.dp).background(coral, CircleShape), contentAlignment = Alignment.Center) {
                        WatermelonGlyph(icon, null, tint = ink, modifier = Modifier.size(26.dp))
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF10191E))
                .padding(horizontal = WatermelonSpacing.lg, vertical = WatermelonSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.displaySmall,
                color = paper,
                fontWeight = FontWeight.Bold
            )
            Box(Modifier.width(2.dp).height(32.dp).background(coral))
            Column {
                Text(
                    text = stringResource(R.string.phone_v3_available_items).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = paper
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
