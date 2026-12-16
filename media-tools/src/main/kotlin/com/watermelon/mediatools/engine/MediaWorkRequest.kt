package com.watermelon.mediatools.engine

/** Offline media operation. Maps 1:1 to the durable `MediaJobType`. */
enum class MediaOperation {
    EXTRACT_MP3,
    TRIM,
    COMPRESS,
}

/**
 * Backend-independent description of the input.
 *
 * [uri] is an opaque reference (Android `content://`, `file://`, a plain path for tests).
 * Engines that need a native descriptor must open it through their own platform layer; the
 * caller-facing contract never contains a raw file path assumption.
 *
 * [durationMs] / [sizeBytes] are optional hints already known by the caller (for example
 * from the library index). They are hints only: an engine must not treat a missing hint as a
 * zero-length source.
 */
data class MediaWorkSource(
    val uri: String,
    val displayName: String? = null,
    val sizeBytes: Long? = null,
    val durationMs: Long? = null,
)

/**
 * Product compression presets. Lives in the shared contract because the values describe the
 * product intent, not a backend: every engine must honor the same preset semantics.
 */
enum class CompressionPreset(
    val label: String,
    val description: String,
    val targetShortSidePx: Int,
    val videoBitrateBps: Int,
    val audioBitrateBps: Int,
) {
    BEST_QUALITY(
        "Best Quality",
        "Gentle compression, keeps detail when the source is already good.",
        1080,
        6_000_000,
        192_000,
    ),
    BALANCED(
        "Balanced",
        "Good everyday size reduction without making the file look cheap.",
        720,
        2_500_000,
        128_000,
    ),
    SMALL_FILE(
        "Small File",
        "Aggressive 480p compression for storage saving.",
        480,
        1_000_000,
        96_000,
    ),
    SHARE_READY(
        "Share Ready",
        "Very small output for quick messaging and upload.",
        480,
        550_000,
        64_000,
    ),
}

/**
 * Strongly typed, mutually exclusive operation parameters.
 *
 * The request never carries an arbitrary map: an engine can rely on the sealed subtype and
 * the validator rejects combinations that do not make sense for the operation.
 */
sealed interface MediaOperationParameters {

    data class ExtractMp3(
        /** LAME target bitrate in kbps. Product presets are 96/128/320. */
        val bitrateKbps: Int,
    ) : MediaOperationParameters

    data class Trim(
        val startMs: Long,
        val endMs: Long,
        /**
         * True only when the caller verified this exact start is a source sync sample.
         * Media3 treats the flag as a promise, not a snapping request.
         */
        val startIsVerifiedKeyframe: Boolean = false,
    ) : MediaOperationParameters

    sealed interface Compress : MediaOperationParameters {
        data class Preset(
            val preset: CompressionPreset,
        ) : Compress

        data class TargetSize(
            val targetSizeMb: Int,
        ) : Compress
    }
}

/** Requested container/format of the staging output. */
enum class MediaOutputFormat(val mimeType: String, val extension: String) {
    MP3("audio/mpeg", "mp3"),
    MP4("video/mp4", "mp4"),
    ;

    companion object {
        fun forOperation(operation: MediaOperation): MediaOutputFormat = when (operation) {
            MediaOperation.EXTRACT_MP3 -> MP3
            MediaOperation.TRIM,
            MediaOperation.COMPRESS -> MP4
        }
    }
}

/**
 * Everything an engine needs for one attempt, and nothing backend-specific.
 *
 * [jobId] is the application job identity, used only for diagnostics correlation.
 * [stagingDestination] is an app-private path allocated by the job manager's output store;
 * the engine must write exactly there and nowhere else.
 */
data class MediaWorkRequest(
    val jobId: String,
    val operation: MediaOperation,
    val source: MediaWorkSource,
    val parameters: MediaOperationParameters,
    val stagingDestination: String,
    val outputFormat: MediaOutputFormat = MediaOutputFormat.forOperation(operation),
)

sealed interface MediaRequestValidation {
    data object Valid : MediaRequestValidation
    data class Invalid(val reason: String) : MediaRequestValidation
}

private const val MIN_MP3_BITRATE_KBPS = 32
private const val MAX_MP3_BITRATE_KBPS = 320

/**
 * Validates a request before any engine is invoked. Pure and backend-independent so both the
 * job manager and the selector can rely on it.
 *
 * Trim bounds: when the caller knows the source duration, a start at/after the end of the
 * source and an end more than one second beyond it are rejected. When duration is unknown the
 * documented limit is "start >= 0, end > start"; the backend still rejects an out-of-range
 * export when it can read the real source.
 */
fun MediaWorkRequest.validate(): MediaRequestValidation {
    if (jobId.isBlank()) return MediaRequestValidation.Invalid("Job id is missing")
    if (stagingDestination.isBlank()) return MediaRequestValidation.Invalid("Staging destination is missing")
    if (source.uri.isBlank()) return MediaRequestValidation.Invalid("Source reference is missing")
    if (outputFormat != MediaOutputFormat.forOperation(operation)) {
        return MediaRequestValidation.Invalid(
            "Output format ${outputFormat.extension} does not match operation $operation",
        )
    }

    return when (operation) {
        MediaOperation.EXTRACT_MP3 -> {
            val parameters = parameters as? MediaOperationParameters.ExtractMp3
                ?: return MediaRequestValidation.Invalid("EXTRACT_MP3 requires ExtractMp3 parameters")
            if (parameters.bitrateKbps !in MIN_MP3_BITRATE_KBPS..MAX_MP3_BITRATE_KBPS) {
                MediaRequestValidation.Invalid(
                    "MP3 bitrate ${parameters.bitrateKbps} kbps is outside " +
                        "$MIN_MP3_BITRATE_KBPS..$MAX_MP3_BITRATE_KBPS kbps",
                )
            } else {
                MediaRequestValidation.Valid
            }
        }

        MediaOperation.TRIM -> {
            val parameters = parameters as? MediaOperationParameters.Trim
                ?: return MediaRequestValidation.Invalid("TRIM requires Trim parameters")
            if (parameters.startMs < 0L) {
                return MediaRequestValidation.Invalid("Trim start must be >= 0 ms")
            }
            if (parameters.endMs <= parameters.startMs) {
                return MediaRequestValidation.Invalid(
                    "Trim end (${parameters.endMs} ms) must be greater than start (${parameters.startMs} ms)",
                )
            }
            val duration = source.durationMs
            if (duration != null && duration > 0L) {
                if (parameters.startMs >= duration) {
                    return MediaRequestValidation.Invalid(
                        "Trim start (${parameters.startMs} ms) is outside the source duration ($duration ms)",
                    )
                }
                // One second of tolerance: container duration metadata is often rounded and
                // must not cause a user-visible range ending exactly at the source end to be
                // rejected before the backend can try it.
                if (parameters.endMs > duration + 1_000L) {
                    return MediaRequestValidation.Invalid(
                        "Trim end (${parameters.endMs} ms) exceeds the source duration ($duration ms)",
                    )
                }
            }
            MediaRequestValidation.Valid
        }

        MediaOperation.COMPRESS -> when (val parameters = parameters) {
            is MediaOperationParameters.Compress.Preset -> MediaRequestValidation.Valid
            is MediaOperationParameters.Compress.TargetSize -> {
                if (parameters.targetSizeMb <= 0) {
                    MediaRequestValidation.Invalid("Target size must be greater than 0 MB")
                } else {
                    MediaRequestValidation.Valid
                }
            }
            else -> MediaRequestValidation.Invalid("COMPRESS requires compression parameters")
        }
    }
}
