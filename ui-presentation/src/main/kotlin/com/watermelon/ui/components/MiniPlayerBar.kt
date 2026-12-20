package com.watermelon.ui.components

import com.watermelon.ui.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watermelon.ui.WatermelonIcons
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonColors
import com.watermelon.ui.theme.WatermelonSpacing

private val MiniPlayerHeight = 64.dp
private val CompactMiniPlayerWidth = 360.dp

/**
 * Docked mini-player that switches to an essentials-only layout on narrow widths and enlarged
 * text. The compact variant retains the video surface, readable media title, Play/Pause, and
 * Close, while previous/next/mute remain available from the restored full player.
 */
@Composable
fun MiniPlayerBar(
    visible: Boolean,
    title: String,
    isPlaying: Boolean,
    isMuted: Boolean,
    progressFraction: Float,
    hasNext: Boolean,
    hasPrevious: Boolean,
    videoSurface: @Composable (Modifier) -> Unit,
    onRestore: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onMuteToggle: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(animationSpec = tween(220)) { -it } + fadeIn(tween(220)),
        exit = slideOutVertically(animationSpec = tween(180)) { -it } + fadeOut(tween(180)),
        modifier = modifier,
    ) {
        BoxWithConstraints {
            val fontScale = LocalConfiguration.current.fontScale
            val compact = maxWidth <= CompactMiniPlayerWidth || fontScale >= 1.3f
            val openFullPlayerDescription = stringResource(R.string.cd_open_full_player, title)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(WatermelonShapes.card)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        1.dp,
                        WatermelonGlass.borderColor(),
                        WatermelonShapes.card
                    )
                    .semantics { contentDescription = openFullPlayerDescription }
                    .clickable(onClick = onRestore),
            ) {
                // A red studio status rail provides a clear visual landmark above the transport.
                Box(
                    Modifier.fillMaxWidth().height(3.dp).background(
                        Brush.horizontalGradient(listOf(
                            WatermelonColors.Accent,
                            WatermelonColors.Accent.copy(alpha = 0.14f)
                        ))
                    )
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MiniPlayerHeight)
                        .padding(horizontal = WatermelonSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .height(MiniPlayerHeight)
                            .padding(vertical = WatermelonSpacing.xs)
                            .aspectRatio(16f / 9f)
                            .clip(WatermelonShapes.control)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, WatermelonShapes.control),
                    ) {
                        videoSurface(Modifier.fillMaxSize())
                    }

                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = WatermelonSpacing.sm),
                    )

                    if (!compact) {
                        IconButton(onClick = onPrevious, enabled = hasPrevious) {
                            WatermelonGlyph(
                                WatermelonIcons.SkipPrevious,
                                contentDescription = stringResource(R.string.cd_previous),
                                tint = if (hasPrevious) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                            )
                        }
                    }
                    IconButton(
                        onClick = onPlayPause,
                        modifier = Modifier.size(WatermelonSpacing.minTouchTarget)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                    ) {
                        WatermelonGlyph(
                            if (isPlaying) WatermelonIcons.Pause else WatermelonIcons.Play,
                            contentDescription = if (isPlaying) stringResource(R.string.cd_pause) else stringResource(R.string.cd_play),
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    if (!compact) {
                        IconButton(onClick = onNext, enabled = hasNext) {
                            WatermelonGlyph(
                                WatermelonIcons.SkipNext,
                                contentDescription = stringResource(R.string.cd_next),
                                tint = if (hasNext) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                            )
                        }
                        IconButton(onClick = onMuteToggle) {
                            WatermelonGlyph(
                                if (isMuted) WatermelonIcons.VolumeMute else WatermelonIcons.VolumeHigh,
                                contentDescription = if (isMuted) stringResource(R.string.player_unmute) else stringResource(R.string.player_mute),
                            )
                        }
                    } else if (hasNext) {
                        // Compact: keep next-track control as a queue cue without crowding the row.
                        IconButton(onClick = onNext) {
                            WatermelonGlyph(
                                WatermelonIcons.SkipNext,
                                contentDescription = stringResource(R.string.cd_next),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    IconButton(onClick = onClose) {
                        WatermelonGlyph(WatermelonIcons.Close, contentDescription = stringResource(R.string.cd_close_player))
                    }
                }

                LinearProgressIndicator(
                    progress = { progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerLow,
                )
            }
        }
    }
}
