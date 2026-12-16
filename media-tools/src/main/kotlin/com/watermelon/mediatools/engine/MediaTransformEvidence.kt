package com.watermelon.mediatools.engine

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.ExportResult

/**
 * Phase 0 classification vocabulary for how an output track was produced.
 *
 * Media3 reports TRANSMUXED rather than a separate packet-level "stream copy" signal.
 * Therefore [STREAM_COPY] is intentionally never inferred from [ExportResult] alone; it is
 * reserved for stronger packet/sample inspection evidence. This avoids claiming precision the
 * pinned Media3 API does not expose.
 */
enum class MediaConversionClassification {
    STREAM_COPY,
    TRANSMUX,
    TRANSCODE,
    MIXED,
    UNKNOWN,
}

/**
 * Captures the exact Media3 export evidence available at completion.
 *
 * The data class itself is backend-neutral (plain strings and Media3 enum-independent ints),
 * so it travels in the shared engine result. Only the [from] factory touches Media3.
 */
data class MediaTransformEvidence(
    val classification: MediaConversionClassification,
    val audioConversionProcess: Int,
    val videoConversionProcess: Int,
    val audioMimeType: String?,
    val videoMimeType: String?,
    val audioEncoderName: String?,
    val videoEncoderName: String?,
) {
    companion object {
        @OptIn(UnstableApi::class)
        fun from(exportResult: ExportResult): MediaTransformEvidence =
            MediaTransformEvidence(
                classification = classifyMedia3Conversion(
                    audioProcess = exportResult.audioConversionProcess,
                    videoProcess = exportResult.videoConversionProcess,
                ),
                audioConversionProcess = exportResult.audioConversionProcess,
                videoConversionProcess = exportResult.videoConversionProcess,
                audioMimeType = exportResult.audioMimeType,
                videoMimeType = exportResult.videoMimeType,
                audioEncoderName = exportResult.audioEncoderName,
                videoEncoderName = exportResult.videoEncoderName,
            )
    }
}

/**
 * Converts Media3's per-track conversion processes into the Phase 0 result vocabulary.
 *
 * NA tracks are ignored. A single track reported as both transmuxed and transcoded, or a
 * composition where one present track is transmuxed and another is transcoded, is [MIXED].
 */
@OptIn(UnstableApi::class)
internal fun classifyMedia3Conversion(
    audioProcess: Int,
    videoProcess: Int,
): MediaConversionClassification {
    val present = listOf(audioProcess, videoProcess)
        .filter { it != ExportResult.CONVERSION_PROCESS_NA }

    if (present.isEmpty()) return MediaConversionClassification.UNKNOWN
    if (present.any { it == ExportResult.CONVERSION_PROCESS_TRANSMUXED_AND_TRANSCODED }) {
        return MediaConversionClassification.MIXED
    }
    if (present.any {
            it != ExportResult.CONVERSION_PROCESS_TRANSMUXED &&
                it != ExportResult.CONVERSION_PROCESS_TRANSCODED
        }
    ) {
        return MediaConversionClassification.UNKNOWN
    }

    val hasTransmux = present.any { it == ExportResult.CONVERSION_PROCESS_TRANSMUXED }
    val hasTranscode = present.any { it == ExportResult.CONVERSION_PROCESS_TRANSCODED }
    return when {
        hasTransmux && hasTranscode -> MediaConversionClassification.MIXED
        hasTranscode -> MediaConversionClassification.TRANSCODE
        hasTransmux -> MediaConversionClassification.TRANSMUX
        else -> MediaConversionClassification.UNKNOWN
    }
}
