package com.watermelon.mediatools.engine

import androidx.annotation.OptIn
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import com.watermelon.mediatools.job.MediaJobManager
import com.watermelon.mediatools.job.MediaJobType
import com.watermelon.mediatools.output.OutputFileStore
import com.watermelon.mediatools.output.OutputNaming

/**
 * Keyframe-snapped Media3 video trim.
 *
 * [MediaItem.ClippingConfiguration.Builder.setStartsAtKeyFrame] requests a cut that begins at
 * a sync sample, which makes transmuxing possible for compatible inputs. It is not a proof that
 * no track was re-encoded. The pinned Media3 1.11.0 [ExportResult] reports the actual audio/video
 * conversion process at completion; [MediaJobManager] preserves that evidence and classifies it
 * without calling TRANSMUXED "stream copy".
 *
 * The cut may land before the user's exact selection because the start snaps to a keyframe.
 * MediaJobManager validates the output duration before publication so a broken full-length copy
 * cannot be presented as a successful trim. Phase 0 instrumentation measures the actual output
 * timing and codec behavior for deterministic fixtures.
 *
 * Historical documentation may describe a stream-copy-only product intent. That intent is not
 * treated as verified behavior until output evidence proves it for a concrete export.
 */
@OptIn(UnstableApi::class)
class VideoTrimmer(private val context: Context, private val outputFileStore: OutputFileStore) {

    /**
     * Starts a trim job. [originalDisplayName] is the source file's existing display name
     * (e.g. "vacation.mp4") -- output is named per [OutputNaming.trimmedName], not a caller-
     * chosen name, per product requirement (original name + "_trimmed_<start>_<end>").
     */
    fun trim(
        jobManager: MediaJobManager,
        inputUri: Uri,
        originalDisplayName: String,
        startMs: Long,
        endMs: Long,
    ): String {
        require(endMs > startMs) { "endMs ($endMs) must be greater than startMs ($startMs)" }

        val outputName = OutputNaming.trimmedName(originalDisplayName, startMs, endMs)
        val outputPath = outputFileStore.stagingPathFor(MediaJobType.TRIM, outputName)

        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .setEndPositionMs(endMs)
            .setStartsAtKeyFrame(true) // keyframe-aligned request; actual conversion is read from ExportResult
            .build()
        val mediaItem = MediaItem.Builder()
            .setUri(inputUri)
            .setClippingConfiguration(clipping)
            .build()
        val editedMediaItem = EditedMediaItem.Builder(mediaItem).build()

        lateinit var jobId: String
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    jobManager.onCompleted(jobId, exportResult)
                }
                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    jobManager.onError(jobId, exportException)
                }
                override fun onFallbackApplied(
                    composition: Composition,
                    originalRequest: TransformationRequest,
                    fallbackRequest: TransformationRequest,
                ) {
                    // Fallback itself is not treated as failure. The completed ExportResult
                    // records whether each output track was transmuxed, transcoded or mixed.
                    jobManager.onFallbackApplied(jobId, originalRequest, fallbackRequest)
                }
            })
            .build()

        jobId = jobManager.register(
            MediaJobType.TRIM,
            inputUri.toString(),
            outputPath,
            transformer,
            requestedStartMs = startMs,
            requestedEndMs = endMs,
        )
        try {
            transformer.start(editedMediaItem, outputPath)
        } catch (e: Exception) {
            jobManager.onStartFailure(jobId, e)
        }
        return jobId
    }
}
