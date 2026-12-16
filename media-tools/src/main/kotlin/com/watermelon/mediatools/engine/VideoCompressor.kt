package com.watermelon.mediatools.engine

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.watermelon.common.util.FileLogger

private const val TAG = "VideoCompressor"

/**
 * Resolution effects are allowed only when metadata proves they downscale.
 * Unknown dimensions are fail-safe: bitrate compression still proceeds, but the code never
 * asks Media3 to force a target dimension that could be larger than the source.
 */
internal fun shouldDownscale(sourceShortSidePx: Int?, targetShortSidePx: Int): Boolean =
    sourceShortSidePx != null && sourceShortSidePx > targetShortSidePx

internal data class CompressionPlan(
    val targetShortSidePx: Int,
    val videoBitrateBps: Int,
    val audioBitrateBps: Int,
    val targetSizeBytes: Long? = null,
)

/**
 * Pure target-size planning used by production and Phase 0 tests. Unknown duration keeps the
 * historical conservative 480p/1 Mbps/96 kbps fallback, but still records the requested byte
 * target so completion can reject an overshoot rather than silently pretending it was met.
 */
internal fun buildTargetSizePlan(targetSizeMb: Int, durationMs: Long?): CompressionPlan {
    require(targetSizeMb > 0) { "targetSizeMb must be positive" }
    val targetSizeBytes = targetSizeMb * 1024L * 1024L
    if (durationMs == null || durationMs <= 0L) {
        return CompressionPlan(
            targetShortSidePx = 480,
            videoBitrateBps = 1_000_000,
            audioBitrateBps = 96_000,
            targetSizeBytes = targetSizeBytes,
        )
    }

    val audioBitrateBps = when {
        targetSizeMb <= 12 -> 64_000
        targetSizeMb <= 50 -> 96_000
        else -> 128_000
    }
    val totalBitrateLong = if (targetSizeBytes > Long.MAX_VALUE / 8_000L) {
        Long.MAX_VALUE
    } else {
        (targetSizeBytes * 8_000L) / durationMs
    }
    // VideoEncoderSettings uses Int bitrates. Saturate rather than letting an extreme
    // target/very-short duration wrap negative and silently collapse to the 250 kbps floor.
    val totalBitrateBps = totalBitrateLong.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val videoBitrateBps = (totalBitrateBps - audioBitrateBps).coerceAtLeast(250_000)
    val targetShortSidePx = when {
        videoBitrateBps >= 4_000_000 -> 1080
        videoBitrateBps >= 1_500_000 -> 720
        videoBitrateBps >= 600_000 -> 480
        else -> 360
    }
    return CompressionPlan(
        targetShortSidePx = targetShortSidePx,
        videoBitrateBps = videoBitrateBps,
        audioBitrateBps = audioBitrateBps,
        targetSizeBytes = targetSizeBytes,
    )
}

/**
 * Quick compressor: downscales resolution via [Presentation.createForShortSide] and re-encodes
 * at a target audio/video bitrate.
 *
 * CONFIRMED via Context7 (Media3 docs): [Presentation.createForShortSide],
 * [AudioEncoderSettings.Builder.setBitrate] (bits per second), the core
 * [DefaultEncoderFactory.Builder] pattern, [Transformer.Builder.setEncoderFactory], and
 * [DefaultEncoderFactory.Builder.setEnableFallback] match this file's usage.
 *
 * REAL BUG FIXED in Phase 0: "compressed" output was landing bigger than the source.
 * Root cause was [DefaultEncoderFactory.Builder]'s enableFallback defaulting to true —
 * when a device's encoder can't exactly honor the requested bitrate, Transformer silently
 * substitutes different settings (sometimes a much higher bitrate) and still reports success.
 * Fixed two ways: (1) setEnableFallback(false) below turns an unhonorable request into a hard
 * job failure instead of a silent wrong success; (2) the job manager independently rejects any
 * COMPRESS job whose real output size isn't smaller than the source.
 *
 * Phase 1: staging allocation/job registration moved to the job manager; this class only
 * builds and starts the Transformer for a validated request.
 */
@OptIn(UnstableApi::class)
class VideoCompressor(private val context: Context) {

    private data class SourceInfo(
        val shortSidePx: Int?,
        val durationMs: Long?,
        val sizeBytes: Long?,
    )

    /** Starts a preset compression on the caller's thread and returns the started Transformer. */
    fun start(
        inputUri: Uri,
        outputPath: String,
        preset: CompressionPreset,
        listener: Transformer.Listener,
    ): Transformer {
        val sourceInfo = readSourceInfo(inputUri)
        val plan = CompressionPlan(
            targetShortSidePx = preset.targetShortSidePx,
            videoBitrateBps = preset.videoBitrateBps,
            audioBitrateBps = preset.audioBitrateBps,
        )
        return startWithPlan(inputUri, outputPath, plan, sourceInfo, listener)
    }

    /** Starts a target-size compression on the caller's thread. */
    fun startTargetSize(
        inputUri: Uri,
        outputPath: String,
        targetSizeMb: Int,
        listener: Transformer.Listener,
    ): Transformer {
        val sourceInfo = readSourceInfo(inputUri)
        val plan = buildTargetSizePlan(targetSizeMb, sourceInfo.durationMs)
        if (sourceInfo.durationMs == null || sourceInfo.durationMs <= 0L) {
            FileLogger.e(
                TAG,
                "duration unknown for target-size compression; using conservative small-file plan",
            )
        }
        return startWithPlan(inputUri, outputPath, plan, sourceInfo, listener)
    }

    /** Reads the source's real size, used by the engine's size-policy evidence. */
    fun readSourceSizeBytes(inputUri: Uri): Long? = queryFileSizeBytes(inputUri)

    /** Reads the source duration, used by the engine's target-size planning evidence. */
    fun readSourceDurationMs(inputUri: Uri): Long? = readSourceInfo(inputUri).durationMs

    private fun startWithPlan(
        inputUri: Uri,
        outputPath: String,
        plan: CompressionPlan,
        sourceInfo: SourceInfo,
        listener: Transformer.Listener,
    ): Transformer {
        val mediaItem = MediaItem.fromUri(inputUri)

        // Never upscale: Presentation.createForShortSide's own release note says it
        // "guarantees the shortest side always matches" the target -- read literally, that
        // implies it would upscale a source already smaller than the target, which would make
        // the file BIGGER. Only apply the resolution effect when the source is genuinely
        // larger than the target.
        val sourceShortSide = sourceInfo.shortSidePx
        val videoEffects: List<Effect> =
            if (shouldDownscale(sourceShortSide, plan.targetShortSidePx)) {
                // Media3's short-side helper may derive an odd opposite side (for example
                // 853x480 from 16:9). Some H.264 encoders reject odd dimensions. Pinned
                // Media3 1.11.0 provides copyWithUnsetSideRoundedTo; round the derived side
                // to an even value while preserving the requested short side.
                listOf(
                    Presentation.createForShortSide(plan.targetShortSidePx)
                        .copyWithUnsetSideRoundedTo(2),
                )
            } else {
                if (sourceShortSide == null) {
                    FileLogger.e(
                        TAG,
                        "source resolution unknown; skipping resolution effect to prevent unverified upscaling",
                    )
                } else {
                    FileLogger.i(
                        TAG,
                        "source shortSide=$sourceShortSide <= target=${plan.targetShortSidePx}, skipping resolution effect",
                    )
                }
                emptyList()
            }

        val editedMediaItem = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(/* audioProcessors= */ emptyList(), videoEffects))
            .build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(plan.videoBitrateBps)
                    .build()
            )
            .setRequestedAudioEncoderSettings(
                AudioEncoderSettings.Builder()
                    .setBitrate(plan.audioBitrateBps)
                    .build()
            )
            .setEnableFallback(false)
            .build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(listener)
            .build()
        transformer.start(editedMediaItem, outputPath)
        return transformer
    }

    fun estimateTargetSizeBytes(inputUri: Uri, preset: CompressionPreset): Long? {
        val sourceInfo = readSourceInfo(inputUri)
        val durationMs = sourceInfo.durationMs ?: return null
        val estimated = ((preset.videoBitrateBps + preset.audioBitrateBps) * durationMs) / 8_000L
        return sourceInfo.sizeBytes?.let { minOf(estimated, it) } ?: estimated
    }

    /**
     * Queries the source content's size in bytes via ContentResolver, the standard way to
     * read a content:// Uri's size (OpenableColumns.SIZE is documented platform API -- same
     * general "query the resolver, don't assume File I/O works on a content Uri" approach
     * this file already takes with MediaMetadataRetriever.setDataSource(context, uri) below).
     * Returns null if the size can't be determined (cursor empty/column missing/query
     * throws) -- callers must treat null as "can't verify," not "size is zero."
     */
    private fun queryFileSizeBytes(uri: Uri): Long? {
        if (uri.scheme == "file") {
            return uri.path
                ?.let { path -> java.io.File(path) }
                ?.takeIf { it.isFile }
                ?.length()
                ?.takeIf { it > 0L }
        }
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (sizeIndex == -1 || !cursor.moveToFirst()) {
                    null
                } else {
                    cursor.getLong(sizeIndex).takeIf { it > 0 }
                }
            }
        } catch (e: Exception) {
            FileLogger.e(TAG, "queryFileSizeBytes failed for $uri", e)
            null
        }
    }

    private fun readSourceInfo(uri: Uri): SourceInfo {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            SourceInfo(
                shortSidePx = if (width != null && height != null) minOf(width, height) else null,
                durationMs = durationMs,
                sizeBytes = queryFileSizeBytes(uri),
            )
        } catch (e: Exception) {
            FileLogger.e(TAG, "readSourceInfo failed for $uri", e)
            SourceInfo(shortSidePx = null, durationMs = null, sizeBytes = queryFileSizeBytes(uri))
        } finally {
            retriever.release()
        }
    }
}
