package com.watermelon.mediatools.engine

import kotlinx.serialization.Serializable

/**
 * How the output bytes were actually produced. Deliberately independent from engine identity:
 * Android does not imply hardware, Rust does not imply software.
 *
 * The current Android backend reports [SOFTWARE] for the Java-LAME MP3 path and [UNKNOWN] or
 * [MIXED] for Media3 exports, because pinned Media3 does not prove packet-level stream copy or
 * hardware/software accelerator identity. [STREAM_COPY] is reserved for future packet/sample
 * evidence (see `MediaTransformEvidence`).
 */
enum class MediaProcessingPath(val storageId: String) {
    HARDWARE("hardware"),
    SOFTWARE("software"),
    STREAM_COPY("stream_copy"),
    MIXED("mixed"),
    UNKNOWN("unknown"),
    ;

    companion object {
        /** Tolerant lookup for durable records; unknown values decode to null, never throw. */
        fun fromStorageId(value: String?): MediaProcessingPath? {
            val stored = value?.trim().orEmpty()
            if (stored.isEmpty()) return null
            return entries.firstOrNull { it.storageId == stored || it.name == stored }
        }
    }
}

/**
 * Actual codec component identity observed during processing. Every field is nullable: a
 * backend that cannot prove a value must leave it unknown rather than fabricate one.
 *
 * Persisted inside job history, so it is annotated [Serializable]; only plain strings cross
 * the module boundary.
 */
@Serializable
data class MediaCodecInfo(
    val audioMimeType: String? = null,
    val videoMimeType: String? = null,
    val audioEncoderName: String? = null,
    val videoEncoderName: String? = null,
    val audioDecoderName: String? = null,
) {
    val isUnknown: Boolean
        get() = audioMimeType == null &&
            videoMimeType == null &&
            audioEncoderName == null &&
            videoEncoderName == null &&
            audioDecoderName == null

    companion object {
        val Unknown = MediaCodecInfo()
    }
}

/** The completed staging file. The engine writes only here; publication is not its job. */
data class MediaStagingOutput(
    val path: String,
    val sizeBytes: Long,
    val durationMs: Long? = null,
)

/** Monotonic processing duration where the backend can measure it. */
data class MediaProcessingTiming(
    val elapsedMs: Long,
)

/**
 * Result of one engine execution.
 *
 * This is **processing completion**, not application completion: the job manager still
 * validates the file and publishes it through the output store. A returned result therefore
 * never implies `Completed`.
 *
 * [sourceSizeBytes] is optional evidence measured by the engine (for example the Android
 * adapter reads the source's real size); the job manager uses it for the compression
 * smaller-than-source policy. It is never a substitute for validating the output.
 */
data class MediaEngineResult(
    val engineId: MediaEngineId,
    val operation: MediaOperation,
    val stagingOutput: MediaStagingOutput,
    val processingPath: MediaProcessingPath = MediaProcessingPath.UNKNOWN,
    val codecInfo: MediaCodecInfo = MediaCodecInfo.Unknown,
    val transformEvidence: MediaTransformEvidence? = null,
    val sourceSizeBytes: Long? = null,
    /** Trim-only: actual output start/end in source timeline ms, as produced by the engine. */
    val actualTrimStartMs: Long? = null,
    val actualTrimEndMs: Long? = null,
    val warnings: List<String> = emptyList(),
    val timing: MediaProcessingTiming? = null,
) {
    /** True when the engine actually wrote a non-empty staging file. */
    val hasOutput: Boolean get() = stagingOutput.sizeBytes > 0L
}
