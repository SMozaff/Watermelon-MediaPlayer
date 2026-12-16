package com.watermelon.ui.components

import com.watermelon.ui.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.watermelon.ui.theme.PlayerColors
import com.watermelon.ui.theme.WatermelonGlass
import com.watermelon.ui.theme.WatermelonShapes
import com.watermelon.ui.theme.WatermelonSpacing

/**
 * Post-completion "what happens to the original file?" prompt -- a hard product requirement,
 * shown only for Trim/Compress jobs (MediaJobState.Completed.awaitingOriginalFileDecision).
 *
 * On API 29+, deleting a pre-existing library video the app didn't itself insert requires
 * the system consent dialog (MediaStore.createDeleteRequest -- see OriginalFileDeleter in
 * media-tools). That means "Delete Original" doesn't complete instantly on those OS versions
 * -- [isPendingSystemConsent] lets the caller show a brief loading state while waiting for
 * OriginalFileDeleter's result callback, per the UI manifest's explicit note not to assume
 * deletion succeeded the moment the button is tapped.
 *
 * If the user dismisses/cancels the system consent dialog, the caller's OriginalFileDeleter
 * callback fires with deleted=false -- per the manifest, that should be treated the same as
 * "Keep Original" was chosen, not surfaced as an error. This composable doesn't need special
 * handling for that case itself; it just won't be shown anymore once the caller resolves it.
 *
 * [actualTrimRangeMs]: trim-only. Shows the requested source start plus the measured output
 * duration-derived end. This exposes duration drift without claiming that Media3 moved the
 * source start to a different keyframe. Null/ignored for compress.
 */
@Composable
fun KeepOrDeleteOriginalDialog(
    originalFileName: String,
    outputFileName: String,
    isTrim: Boolean,
    isPendingSystemConsent: Boolean,
    onKeepOriginal: () -> Unit,
    onDeleteOriginal: () -> Unit,
    actualTrimRangeMs: Pair<Long, Long>? = null,
    compressionSizeBytes: Pair<Long, Long>? = null,
) {
    Dialog(
        onDismissRequest = { /* no dismiss-by-scrim -- user must pick one of the two options */ },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.85f)
                 .background(WatermelonGlass.surfaceFor(WatermelonGlass.Role.Modal), WatermelonShapes.sheet)
                .border(1.dp, WatermelonGlass.highlightColor(), WatermelonShapes.sheet)
                .padding(WatermelonSpacing.lg),
            contentAlignment = Alignment.Center
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(R.string.keep_original_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    stringResource(
                        if (isTrim) R.string.keep_original_body_trim else R.string.keep_original_body_compress,
                        originalFileName,
                        outputFileName
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isTrim && actualTrimRangeMs != null) {
                    val (actualStart, actualEnd) = actualTrimRangeMs
                    Text(
                        stringResource(
                            R.string.keep_original_trim_range,
                            formatMsForDialog(actualStart),
                            formatMsForDialog(actualEnd)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!isTrim && compressionSizeBytes != null) {
                    val (originalSize, compressedSize) = compressionSizeBytes
                    val savedPercent = if (originalSize > 0L) {
                        (((originalSize - compressedSize).coerceAtLeast(0L) * 100L) / originalSize).toInt()
                    } else 0
                    Text(
                        stringResource(
                            R.string.keep_original_size_summary,
                            formatBytes(originalSize),
                            formatBytes(compressedSize),
                            savedPercent
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isPendingSystemConsent) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        stringResource(R.string.keep_original_waiting),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onKeepOriginal,
                            shape = WatermelonShapes.control,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WatermelonGlass.controlSurface(),
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.keep_original_keep))
                        }
                        Button(
                            onClick = onDeleteOriginal,
                            shape = WatermelonShapes.control,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlayerColors.current.warning,
                                contentColor = PlayerColors.current.background
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.keep_original_delete))
                        }
                    }
                }
            }
        }
    }
}

private fun formatMsForDialog(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 100) {
        "${mb.toInt()} MB"
    } else {
        "%.1f MB".format(mb)
    }
}
