package com.watermelon.mediatools.job

import kotlinx.serialization.Serializable

/**
 * One in-flight or finished media processing job (extract audio / trim / compress).
 *
 * [progressPercent] comes from polling `Transformer.getProgress()` on a timer while
 * [state] is [MediaJobState.Running] — Transformer has no push-based progress stream.
 *
 * [requestedStartMs] / [requestedEndMs]: TRIM-only, null for other job types. The range the
 * user actually asked for. MediaJobManager combines the requested start with the measured
 * output duration to populate [MediaJobState.Completed.actualTrimRangeMs] and to
 * reject broken exports that silently publish a full-length copy instead of a trimmed file.
 *
 * [sourceSizeBytes]: COMPRESS-only, null for other job types. The source file's size at job
 * start, used by MediaJobManager.onCompleted to reject any output that isn't actually
 * smaller than the source (see VideoCompressor's class doc for why this check exists in
 * addition to setEnableFallback(false)).
 *
 * [targetSizeBytes]: COMPRESS-only for custom-size jobs. When present, completion rejects
 * output that misses the user's requested size by more than a small muxing tolerance.
 */
data class MediaJob(
    val id: String,
    val type: MediaJobType,
    val inputUri: String,
    val outputPath: String,
    val state: MediaJobState,
    val progressPercent: Int = 0,
    val requestedStartMs: Long? = null,
    val requestedEndMs: Long? = null,
    val sourceSizeBytes: Long? = null,
    val targetSizeBytes: Long? = null,
)

/**
 * @Serializable: recorded verbatim inside [MediaJobHistoryEntry] so terminal history survives a
 * restart (WM-403). No other behavior depends on the annotation.
 */
@Serializable
enum class MediaJobType { EXTRACT_AUDIO, TRIM, COMPRESS }

/** Phase 0 structured failure taxonomy. New categories may be added without changing job flow. */
@Serializable
enum class MediaFailureCategory {
    SOURCE_NOT_FOUND,
    SOURCE_UNREADABLE,
    SOURCE_UNSUPPORTED,
    SOURCE_CORRUPT,
    NO_AUDIO_TRACK,
    UNSUPPORTED_PCM_FORMAT,
    UNSUPPORTED_CHANNEL_LAYOUT,
    CODEC_UNAVAILABLE,
    CODEC_INIT_FAILED,
    TRANSFORM_FAILED,
    ENCODER_FAILED,
    MUXER_FAILED,
    OUTPUT_VALIDATION_FAILED,
    OUTPUT_PUBLISH_FAILED,
    PERMISSION_DENIED,
    STORAGE_FULL,
    CANCELLED,
    UNKNOWN,
}

class MediaProcessingException(
    val category: MediaFailureCategory,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

sealed class MediaJobState {
    data object Queued : MediaJobState()
    data object Running : MediaJobState()

    /**
     * [awaitingOriginalFileDecision]: true only for TRIM/COMPRESS jobs, right after
     * completion — UI should show a "keep or delete the original video?" prompt bound to
     * [MediaJob.inputUri]. False for EXTRACT_AUDIO (source video isn't replaced) and false
     * again once the user has answered (see MediaJobManager.resolveOriginalFileDecision).
     *
     * [actualTrimRangeMs]: TRIM-only, null for other job types. The start is the requested
     * source start and the end is derived from the measured output duration. It is useful
     * evidence for duration drift, but it does not independently prove a different source
     * start timestamp. Phase 0 records this limitation rather than calling it keyframe snap.
     *
     * [outputSizeBytes]: COMPRESS-only for now, used by UI to show before/after size and
     * saved percentage in the original-file decision dialog.
     *
     * [transformEvidence]: TRIM/COMPRESS Media3 evidence captured from ExportResult. It records
     * the conversion processes and encoder/codec fields without inferring STREAM_COPY from a
     * coarser TRANSMUXED signal.
     */
    data class Completed(
        val outputUri: String,
        val awaitingOriginalFileDecision: Boolean = false,
        val actualTrimRangeMs: Pair<Long, Long>? = null,
        val outputSizeBytes: Long? = null,
        val transformEvidence: MediaTransformEvidence? = null,
    ) : MediaJobState()
    data class Failed(
        val reason: String,
        val category: MediaFailureCategory = MediaFailureCategory.UNKNOWN,
    ) : MediaJobState()
    data object Cancelled : MediaJobState()
}
