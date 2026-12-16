package com.watermelon.mediatools.engine

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Transformer

/**
 * Media3 video trim with evidence-backed keyframe hints.
 *
 * Media3 1.11.0 documents
 * [MediaItem.ClippingConfiguration.Builder.setStartsAtKeyFrame] as a declaration that the supplied
 * start point is already guaranteed to be a key frame; it does not perform snapping. This class
 * therefore sets it to true only when [startIsVerifiedKeyframe] is true. Arbitrary start positions
 * remain arbitrary and may require transcoding.
 *
 * Phase 1: this is the Android implementation detail behind [AndroidMediaEngine]. It no longer
 * owns staging allocation, job registration or terminal publication — the adapter supplies the
 * validated staging path and a [Transformer.Listener], and the manager remains the single owner
 * of the job lifecycle.
 */
@OptIn(UnstableApi::class)
class VideoTrimmer(private val context: Context) {

    /**
     * Builds the Transformer for a trim and starts it on the caller's thread (the adapter calls
     * this on the application looper, preserving Media3's thread confinement).
     *
     * @return the started Transformer so the adapter can cancel it.
     */
    fun start(
        inputUri: Uri,
        outputPath: String,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean,
        listener: Transformer.Listener,
    ): Transformer {
        require(endMs > startMs) { "endMs ($endMs) must be greater than startMs ($startMs)" }

        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .setEndPositionMs(endMs)
            .setStartsAtKeyFrame(startIsVerifiedKeyframe)
            .build()
        val mediaItem = MediaItem.Builder()
            .setUri(inputUri)
            .setClippingConfiguration(clipping)
            .build()
        val editedMediaItem = EditedMediaItem.Builder(mediaItem).build()

        val transformer = Transformer.Builder(context)
            .addListener(listener)
            .build()
        transformer.start(editedMediaItem, outputPath)
        return transformer
    }
}
