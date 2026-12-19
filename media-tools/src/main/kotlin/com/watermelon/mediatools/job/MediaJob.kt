package com.watermelon.mediatools.job

import com.watermelon.mediatools.engine.EngineSelectionReason
import com.watermelon.mediatools.engine.MediaCodecInfo
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEnginePreference
import com.watermelon.mediatools.engine.MediaProcessingPath
import kotlinx.serialization.Serializable

@Serializable
data class EngineAttemptSummary(
    val engineId: String,
    val status: String,
    val failureCategory: String? = null,
    val failureMessage: String? = null,
    val startedAtEpochMs: Long? = null,
    val endedAtEpochMs: Long? = null,
)

/**
 * One in-flight or finished media processing job (extract audio / trim / compress).
 *
 * [progressPercent] is a normalized 0-100 value reported by the selected engine. Engines that
 * cannot estimate progress emit an indeterminate event; the last known determinate value is
 * retained rather than fabricating one.
 *
 * [requestedStartMs] / [requestedEndMs]: TRIM-only, null for other job types. The range the
 * user actually asked for. MediaJobManager combines the requested start with the measured
 * output duration to populate [MediaJobState.Completed.actualTrimRangeMs] and to
 * reject broken exports that silently publish a full-length copy instead of a trimmed file.
 *
 * [sourceSizeBytes]: COMPRESS-only, null for other job types. The source file's size at job
 * start, used to reject any output that isn't actually smaller than the source.
 *
 * [targetSizeBytes]: COMPRESS-only for custom-size jobs. When present, completion rejects
 * output that misses the user's requested size by more than a small muxing tolerance.
 *
 * Phase 1 engine provenance ([requestedEnginePreference], [effectiveEngineId],
 * [processingPath], [selectionReason], [codecInfo]) is filled by the job manager as the
 * selection and execution progress. Unknown values stay null instead of being invented.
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
    val requestedEnginePreference: MediaEnginePreference? = null,
    val effectiveEngineId: MediaEngineId? = null,
    val processingPath: MediaProcessingPath? = null,
    val selectionReason: EngineSelectionReason? = null,
    val codecInfo: MediaCodecInfo? = null,
    val initialEngineId: MediaEngineId? = null,
    val attemptCount: Int = 0,
    val fallbackReason: String? = null,
    val attemptSummaries: List<EngineAttemptSummary> = emptyList(),
    val finalFailureCategory: MediaFailureCategory? = null,
)

/**
 * @Serializable: recorded verbatim inside [MediaJobHistoryEntry] so terminal history survives a
 * restart (WM-403). No other behavior depends on the annotation.
 */
@Serializable
enum class MediaJobType { EXTRACT_AUDIO, TRIM, COMPRESS }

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
     * start timestamp.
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
