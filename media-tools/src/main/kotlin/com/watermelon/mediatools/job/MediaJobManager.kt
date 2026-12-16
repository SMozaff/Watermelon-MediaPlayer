package com.watermelon.mediatools.job

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import com.watermelon.common.util.FileLogger
import com.watermelon.mediatools.output.MediaJobOutputStore
import com.watermelon.mediatools.output.MediaOutputValidationException
import com.watermelon.mediatools.output.OutputNaming
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

private const val TAG = "MediaJobManager"
private const val PROGRESS_POLL_MS = 250L

@OptIn(UnstableApi::class)
internal fun classifyTransformerFailure(errorCode: Int): MediaFailureCategory =
    when (errorCode) {
        ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            MediaFailureCategory.SOURCE_UNSUPPORTED
        ExportException.ERROR_CODE_DECODER_INIT_FAILED,
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED ->
            MediaFailureCategory.CODEC_INIT_FAILED
        ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
            MediaFailureCategory.CODEC_UNAVAILABLE
        ExportException.ERROR_CODE_ENCODING_FAILED ->
            MediaFailureCategory.ENCODER_FAILED
        ExportException.ERROR_CODE_MUXING_FAILED,
        ExportException.ERROR_CODE_MUXING_TIMEOUT,
        ExportException.ERROR_CODE_MUXING_APPEND ->
            MediaFailureCategory.MUXER_FAILED
        ExportException.ERROR_CODE_IO_NO_PERMISSION ->
            MediaFailureCategory.PERMISSION_DENIED
        else -> MediaFailureCategory.TRANSFORM_FAILED
    }

internal enum class CompressionOutputSizeDecision {
    ACCEPT,
    INVALID_OUTPUT_SIZE,
    NOT_SMALLER_THAN_SOURCE,
    ABOVE_TARGET_TOLERANCE,
}

internal fun compressionOutputSizeDecision(
    actualBytes: Long,
    sourceBytes: Long?,
    targetBytes: Long?,
): CompressionOutputSizeDecision {
    if (actualBytes <= 0L) {
        return CompressionOutputSizeDecision.INVALID_OUTPUT_SIZE
    }
    if (sourceBytes != null && actualBytes >= sourceBytes) {
        return CompressionOutputSizeDecision.NOT_SMALLER_THAN_SOURCE
    }
    if (targetBytes != null && actualBytes > (targetBytes * 1.05).toLong()) {
        return CompressionOutputSizeDecision.ABOVE_TARGET_TOLERANCE
    }
    return CompressionOutputSizeDecision.ACCEPT
}

/**
 * Single owner of media-processing job state, exposed as [StateFlow] — same shape as
 * [com.watermelon.playback.controller.PlaybackControllerImpl]'s `_playbackState`, not
 * [com.watermelon.playback.service.PlaybackConnection] (that class only holds a
 * MediaController reference; it doesn't own or publish state).
 *
 * Two registration paths, since not all engines use Transformer:
 * - [register]: Transformer-backed jobs (VideoTrimmer, VideoCompressor). Caller builds a
 *   Transformer + EditedMediaItem, registers it here, then calls `transformer.start(...)`
 *   itself; progress comes from polling `Transformer.getProgress()`.
 * - [registerCoroutineJob]: non-Transformer jobs (AudioExtractor — see its class doc for
 *   why it bypasses Transformer). Caller supplies a suspend block; this class runs it on
 *   Dispatchers.IO and reports progress via callback.
 * Neither engine talks to UI directly — both push through this manager's [jobs] StateFlow.
 */
@OptIn(UnstableApi::class)
class MediaJobManager(
    private val outputFileStore: MediaJobOutputStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    /**
     * Optional application Context, used only to start MediaJobService's foreground
     * notification when a job begins. Nullable/optional so this class stays constructible
     * without Android context (e.g. in tests) -- if null, jobs still run correctly, just
     * without the persistent notification / foreground-process protection, which is a real
     * but non-fatal degradation (see startJobServiceIfNeeded's doc).
     */
    private val appContext: android.content.Context? = null,
    /**
     * Durable terminal-history owner (WM-403). Every state transition is fed through
     * [MediaJobHistory.onJobUpdated] from [setState]; defaults to an in-memory store so the
     * manager stays constructible in tests, while the application passes a file-backed store
     * so recent outcomes survive a restart.
     */
    private val jobHistory: MediaJobHistory = MediaJobHistory(),
    /**
     * Phase 0 observation hooks. Defaults are no-ops and production behavior never depends
     * on them; benchmark/instrumentation code uses them to measure real lifecycle boundaries.
     */
    private val phase0Hooks: Phase0Hooks = Phase0Hooks(),
    /**
     * Blocking media I/O dispatcher. Default remains Dispatchers.IO; injected in tests so
     * callback ordering can be proven without sleeps or real thread scheduling.
     */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Phase 0 deterministic-test seam: invoked only after publication has returned a URI and
     * immediately before the manager attempts the terminal Completed transition. Production
     * uses the no-op default. Tests can block here to prove cancel-vs-completion ordering
     * without sleeps or scheduler timing assumptions.
     */
    private val beforeTerminalCompletionCommit: () -> Unit = {},
) {
    class Phase0Hooks(
        val onCoroutineWorkStarted: (jobId: String) -> Unit = {},
        val onProcessingFinished: (jobId: String) -> Unit = {},
        val onPublicationStarted: (jobId: String) -> Unit = {},
        val onPublicationFinished: (jobId: String, succeeded: Boolean) -> Unit = { _, _ -> },
    )

    private val _jobs = MutableStateFlow<List<MediaJob>>(emptyList())
    val jobs: StateFlow<List<MediaJob>> = _jobs.asStateFlow()

    /** Terminal outcomes recorded so far, newest first, bounded. See [MediaJobHistory]. */
    val history: StateFlow<List<MediaJobHistoryEntry>> = jobHistory.entries

    private val transformers = mutableMapOf<String, Transformer>()
    private val progressPollers = mutableMapOf<String, Job>()

    /**
     * Registers a new job and starts polling its progress. The caller (an engine class)
     * is responsible for building the [Transformer] with a listener that calls
     * [onCompleted]/[onError]/[onFallbackApplied] below, and for calling `transformer.start(...)`.
     */
    fun register(
        type: MediaJobType,
        inputUri: String,
        outputPath: String,
        transformer: Transformer,
        requestedStartMs: Long? = null,
        requestedEndMs: Long? = null,
        sourceSizeBytes: Long? = null,
        targetSizeBytes: Long? = null,
    ): String {
        val id = UUID.randomUUID().toString()
        transformers[id] = transformer
        _jobs.update {
            it + MediaJob(
                id = id,
                type = type,
                inputUri = inputUri,
                outputPath = outputPath,
                state = MediaJobState.Queued,
                requestedStartMs = requestedStartMs,
                requestedEndMs = requestedEndMs,
                sourceSizeBytes = sourceSizeBytes,
                targetSizeBytes = targetSizeBytes,
            )
        }
        setState(id, MediaJobState.Running)
        pollProgress(id, transformer)
        startJobServiceIfNeeded()
        FileLogger.i(TAG, "job registered id=$id type=$type")
        return id
    }

    /**
     * Registers a job for engines that don't use Transformer (currently: AudioExtractor,
     * which decodes via plain MediaCodec — see its class doc for why). The caller runs its
     * own work on [scope] via [work], reporting progress through the given callback and
     * returning the finished output path on success (must throw on failure/let CancellationException propagate).
     */
    fun registerCoroutineJob(
        type: MediaJobType,
        inputUri: String,
        outputPath: String,
        work: suspend (onProgress: (Int) -> Unit) -> Unit,
    ): String {
        val id = UUID.randomUUID().toString()
        _jobs.update { it + MediaJob(id, type, inputUri, outputPath, MediaJobState.Queued) }
        setState(id, MediaJobState.Running)
        startJobServiceIfNeeded()
        FileLogger.i(TAG, "coroutine job registered id=$id type=$type")

        progressPollers[id] = scope.launch(ioDispatcher) {
            try {
                phase0Hooks.onCoroutineWorkStarted(id)
                work { pct ->
                    _jobs.update { list ->
                        list.map { if (it.id == id) it.copy(progressPercent = pct.coerceIn(0, 100)) else it }
                    }
                }
                phase0Hooks.onProcessingFinished(id)
                completeJob(id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                failCleanup(id)
                setStateIfNotTerminal(id, MediaJobState.Cancelled)
                FileLogger.i(TAG, "coroutine job cancelled id=$id")
                throw e
            } catch (e: Exception) {
                failCleanup(id)
                setStateIfNotTerminal(
                    id,
                    MediaJobState.Failed(
                        e.message ?: "Unknown error",
                        (e as? MediaProcessingException)?.category ?: MediaFailureCategory.UNKNOWN,
                    ),
                )
                FileLogger.e(TAG, "coroutine job failed id=$id", e)
            } catch (e: LinkageError) {
                // A third-party codec/encoder class failing to link must fail this job, not
                // take down the process. Deliberately do not catch VirtualMachineError.
                failCleanup(id)
                setStateIfNotTerminal(
                    id,
                    MediaJobState.Failed(
                        "Audio encoder is unavailable on this device",
                        MediaFailureCategory.ENCODER_FAILED,
                    ),
                )
                FileLogger.e(TAG, "coroutine job encoder linkage failed id=$id", e)
            }
        }
        return id
    }

    /**
     * Hands the finished job to [finishJob] on [Dispatchers.IO].
     *
     * Called from the Transformer listener (which Media3 invokes on the application looper --
     * the main thread here) and from the coroutine-job path. Everything finishJob does touches
     * disk: MediaMetadataRetriever reads, a full byte copy of the output into MediaStore, and
     * the history JSON write. Doing that on the main thread was an ANR on every trim/compress
     * of a large video.
     */
    private fun completeJob(id: String, exportResult: ExportResult? = null) {
        scope.launch(ioDispatcher) { finishJob(id, exportResult) }
    }

    /**
     * The disk-touching half of [completeJob]. Re-reads the job by id rather than trusting a
     * snapshot: the user may have cancelled or dismissed it while this was queued, and a
     * terminal job must never be repainted.
     */
    private fun finishJob(id: String, exportResult: ExportResult?) {
        val job = _jobs.value.find { it.id == id } ?: run {
            FileLogger.e(TAG, "completeJob for unknown job id=$id")
            return
        }
        if (isTerminal(job.state)) {
            FileLogger.w(TAG, "completeJob for already-terminal job id=$id state=${job.state} -- ignoring")
            return
        }

        // For TRIM jobs, read the staging file's real duration before publish() deletes it.
        // This verifies the produced clip length. It does NOT prove that the source start
        // moved: Media3's startsAtKeyFrame flag is only set when that exact start was already
        // verified as a sync sample.
        val actualTrimRangeMs: Pair<Long, Long>? =
            if (job.type == MediaJobType.TRIM && job.requestedStartMs != null) {
                readActualTrimRange(job.outputPath, job.requestedStartMs)
            } else null

        if (job.type == MediaJobType.TRIM && job.requestedStartMs != null && job.requestedEndMs != null) {
            val requestedDurationMs = (job.requestedEndMs - job.requestedStartMs).coerceAtLeast(0L)
            val actualDurationMs = actualTrimRangeMs?.let { (actualStart, actualEnd) ->
                (actualEnd - actualStart).coerceAtLeast(0L)
            }

            // A successful trim should be close to the selected duration. Keep a generous
            // container/export tolerance, but never publish a full-length/unclipped copy as
            // "trimmed"; that is the user-visible bug this guard prevents.
            val maxExpectedDurationMs = requestedDurationMs + 5_000L
            if (actualDurationMs == null || actualDurationMs <= 0L || actualDurationMs > maxExpectedDurationMs) {
                failCleanup(id)
                setStateIfNotTerminal(
                    id,
                    MediaJobState.Failed(
                        "Trim export did not produce the selected range. Nothing was saved; " +
                            "please try a shorter range or a different video file.",
                        MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                    )
                )
                FileLogger.e(
                    TAG,
                    "trim rejected id=$id requested=${job.requestedStartMs}-${job.requestedEndMs} " +
                        "requestedDurationMs=$requestedDurationMs actualDurationMs=$actualDurationMs"
                )
                return
            }
        }

        val outputSizeBytes = if (job.type == MediaJobType.COMPRESS) File(job.outputPath).length() else null
        val transformEvidence = exportResult?.let(MediaTransformEvidence::from)
        val displayName = File(job.outputPath).name
        phase0Hooks.onPublicationStarted(id)
        val publishedUri = try {
            outputFileStore.publish(job.type, job.outputPath, displayName).also { uri ->
                phase0Hooks.onPublicationFinished(id, uri != null)
            }
        } catch (validation: MediaOutputValidationException) {
            phase0Hooks.onPublicationFinished(id, false)
            failCleanup(id)
            setStateIfNotTerminal(
                id,
                MediaJobState.Failed(
                    validation.message ?: "Output validation failed",
                    MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                ),
            )
            FileLogger.e(TAG, "output validation failed before publication id=$id", validation)
            return
        } catch (failure: Exception) {
            phase0Hooks.onPublicationFinished(id, false)
            failCleanup(id)
            val category = if (failure is SecurityException) {
                MediaFailureCategory.PERMISSION_DENIED
            } else {
                MediaFailureCategory.OUTPUT_PUBLISH_FAILED
            }
            setStateIfNotTerminal(
                id,
                MediaJobState.Failed(
                    failure.message ?: "Output publication failed",
                    category,
                ),
            )
            FileLogger.e(TAG, "output publication threw id=$id", failure)
            return
        }
        if (publishedUri != null) {
            val awaitingDecision = job.type == MediaJobType.TRIM || job.type == MediaJobType.COMPRESS
            beforeTerminalCompletionCommit()
            // Re-checked after the (slow) publish: a cancel that arrived while the file was
            // being copied must not be overwritten with Completed.
            val applied = setStateIfNotTerminal(
                id,
                MediaJobState.Completed(
                    publishedUri.toString(),
                    awaitingDecision,
                    actualTrimRangeMs,
                    outputSizeBytes,
                    transformEvidence,
                )
            )
            if (applied) {
                FileLogger.i(TAG, "job completed id=$id uri=$publishedUri awaitingDecision=$awaitingDecision actualTrimRangeMs=$actualTrimRangeMs conversion=${transformEvidence?.classification}")
            } else {
                outputFileStore.rollbackPublished(publishedUri)
            }
        } else {
            // publish() deliberately leaves the staging file behind on failure, so the
            // failure path is the one that removes it (same as every other failed job).
            failCleanup(id)
            setStateIfNotTerminal(
                id,
                MediaJobState.Failed(
                    "Job finished but publishing the output file failed",
                    MediaFailureCategory.OUTPUT_PUBLISH_FAILED,
                ),
            )
            FileLogger.e(TAG, "publish failed after job completed id=$id")
        }
    }

    private fun isTerminal(state: MediaJobState): Boolean =
        state is MediaJobState.Completed || state is MediaJobState.Failed || state is MediaJobState.Cancelled

    /**
     * [setState], but refuses to overwrite a job that already reached a terminal state.
     * Work that moved off the main thread (see [finishJob]) can finish after the user
     * cancelled the job, and the user's cancellation must win over a late "completed".
     * Returns true when [state] was actually applied.
     */
    @Synchronized
    private fun setStateIfNotTerminal(id: String, state: MediaJobState): Boolean {
        val current = _jobs.value.firstOrNull { it.id == id }?.state
        if (current == null || isTerminal(current)) {
            FileLogger.w(TAG, "job id=$id already terminal ($current) -- not overwriting with $state")
            return false
        }
        setState(id, state)
        return true
    }

    /**
     * Reads the trimmed staging file's real duration via MediaMetadataRetriever (same
     * confirmed-real API used in VideoCompressor for source-resolution detection) and
     * derives (actualStartMs, actualEndMs). The output file's own timeline always starts at
     * 0, so we can't independently recover "which source timestamp became output time 0"
     * from the file alone. We therefore retain the requested source start and report
     * actualEndMs = requestedStartMs + realDurationMs. If that assumption turns out wrong in
     * practice, this is the one place to revisit.
     */
    private fun readActualTrimRange(stagingPath: String, requestedStartMs: Long): Pair<Long, Long>? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(stagingPath)
            val durationMs = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()
            if (durationMs == null) {
                FileLogger.e(TAG, "could not read output duration for $stagingPath")
                null
            } else {
                requestedStartMs to (requestedStartMs + durationMs)
            }
        } catch (e: Exception) {
            FileLogger.e(TAG, "readActualTrimRange failed for $stagingPath", e)
            null
        } finally {
            retriever.release()
        }
    }

    /**
     * Called once the user answers the "keep or delete the original?" prompt shown for a
     * completed TRIM/COMPRESS job (see [MediaJobState.Completed.awaitingOriginalFileDecision]).
     * If [deleteOriginal] is true, deletes [MediaJob.inputUri] via MediaStore.
     *
     * On API 29+, a direct [android.content.ContentResolver.delete] on a MediaStore item this
     * app didn't itself insert (the normal case here — these are pre-existing library videos,
     * not media-tools output) would throw RecoverableSecurityException. That path is what
     * [com.watermelon.mediatools.output.OriginalFileDeleter] exists for: it drives the real
     * MediaStore.createDeleteRequest -> system consent dialog flow and calls this method
     * itself once the user answers. TrimScreen/CompressScreen route "Delete Original" through
     * OriginalFileDeleter on API 29+ and call this method directly only on API < 29 (see
     * those screens for the actual UI wiring).
     */
    fun resolveOriginalFileDecision(id: String, deleteOriginal: Boolean, contentResolver: android.content.ContentResolver) {
        val job = _jobs.value.find { it.id == id }
        val completed = job?.state as? MediaJobState.Completed
        if (completed == null || !completed.awaitingOriginalFileDecision) {
            FileLogger.e(TAG, "resolveOriginalFileDecision called for job not awaiting a decision, id=$id")
            return
        }

        if (deleteOriginal) {
            runCatching {
                contentResolver.delete(android.net.Uri.parse(job.inputUri), null, null)
            }.onFailure { e ->
                FileLogger.e(TAG, "failed to delete original for job id=$id", e)
            }.onSuccess {
                FileLogger.i(TAG, "deleted original inputUri=${job.inputUri} for job id=$id")
            }
        } else {
            FileLogger.i(TAG, "user chose to keep original for job id=$id")
        }

        setState(id, completed.copy(awaitingOriginalFileDecision = false))
    }

    private fun failCleanup(id: String) {
        _jobs.value.find { it.id == id }?.let { outputFileStore.deleteStaging(it.outputPath) }
    }

    fun onCompleted(id: String, exportResult: ExportResult) {
        stopPolling(id)
        phase0Hooks.onProcessingFinished(id)
        FileLogger.i(TAG, "transformer job export done id=$id sizeBytes=${exportResult.fileSizeBytes}")

        val job = _jobs.value.find { it.id == id }
        if (job?.type == MediaJobType.COMPRESS) {
            // Media3 explicitly allows ExportResult.fileSizeBytes == C.LENGTH_UNSET. The
            // staging file is local and complete at this callback boundary, so use its real
            // length for correctness gates instead of treating an unset metric as a valid size.
            val actualOutputSizeBytes = File(job.outputPath)
                .takeIf { it.isFile }
                ?.length()
                ?: 0L
            when (
                compressionOutputSizeDecision(
                    actualBytes = actualOutputSizeBytes,
                    sourceBytes = job.sourceSizeBytes,
                    targetBytes = job.targetSizeBytes,
                )
            ) {
                CompressionOutputSizeDecision.INVALID_OUTPUT_SIZE -> {
                    failCleanup(id)
                    setStateIfNotTerminal(
                        id,
                        MediaJobState.Failed(
                            "Compression did not produce a non-empty output file.",
                            MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                        )
                    )
                    FileLogger.e(
                        TAG,
                        "job id=$id rejected: invalid compressed staging size=$actualOutputSizeBytes " +
                            "exportResult.fileSizeBytes=${exportResult.fileSizeBytes}"
                    )
                    transformers.remove(id)
                    return
                }

                CompressionOutputSizeDecision.NOT_SMALLER_THAN_SOURCE -> {
                    failCleanup(id)
                    setStateIfNotTerminal(
                        id,
                        MediaJobState.Failed(
                            "Compression produced a file ($actualOutputSizeBytes bytes) that " +
                                "isn't smaller than the original (${job.sourceSizeBytes} bytes). Try a more " +
                                "aggressive preset.",
                            MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                        )
                    )
                    FileLogger.e(
                        TAG,
                        "job id=$id rejected: compressed size=$actualOutputSizeBytes >= source size=${job.sourceSizeBytes}"
                    )
                    transformers.remove(id)
                    return
                }

                CompressionOutputSizeDecision.ABOVE_TARGET_TOLERANCE -> {
                    failCleanup(id)
                    setStateIfNotTerminal(
                        id,
                        MediaJobState.Failed(
                            "Compression finished above the requested target size. Try a smaller " +
                                "target only if lower quality is acceptable.",
                            MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                        )
                    )
                    FileLogger.e(
                        TAG,
                        "job id=$id rejected: compressed size=$actualOutputSizeBytes > target=${job.targetSizeBytes}"
                    )
                    transformers.remove(id)
                    return
                }

                CompressionOutputSizeDecision.ACCEPT -> Unit
            }
        }

        completeJob(id, exportResult)
        transformers.remove(id)
    }

    /**
     * Transformer.start can fail synchronously (invalid input, inaccessible destination,
     * unsupported configuration). Convert that failure to a durable job outcome rather
     * than letting it crash the Compose button handler and leave a stuck Running job.
     */
    fun onStartFailure(id: String, failure: Exception) {
        stopPolling(id)
        // start() threw before a running export existed; cancel() may itself reject that state.
        transformers.remove(id)
        failCleanup(id)
        setStateIfNotTerminal(
            id,
            MediaJobState.Failed(
                failure.message ?: "Could not start media processing",
                MediaFailureCategory.TRANSFORM_FAILED,
            ),
        )
        FileLogger.e(TAG, "transformer failed to start id=$id", failure)
    }

    fun onError(id: String, exportException: ExportException) {
        stopPolling(id)
        failCleanup(id)
        setStateIfNotTerminal(
            id,
            MediaJobState.Failed(
                exportException.message ?: "Unknown export error",
                classifyTransformerFailure(exportException.errorCode),
            ),
        )
        FileLogger.e(TAG, "job failed id=$id", exportException)
        transformers.remove(id)
    }

    /**
     * Records Media3 fallback requests without guessing the resulting conversion path.
     * The authoritative per-track outcome is captured from ExportResult on completion in
     * [MediaTransformEvidence].
     */
    fun onFallbackApplied(
        id: String,
        originalRequest: TransformationRequest,
        fallbackRequest: TransformationRequest,
    ) {
        FileLogger.w(TAG, "job id=$id fell back: $originalRequest -> $fallbackRequest")
    }

    /**
     * Removes a terminal job after its outcome has been reviewed or dismissed. Also drops the
     * job's durable history record, so the Jobs destination's Recent section and the in-memory
     * list can never disagree; a job id that only exists in history (after a restart) is
     * removed there too.
     */
    fun dismiss(id: String) {
        val job = _jobs.value.find { it.id == id }
        if (job != null && (job.state is MediaJobState.Queued || job.state is MediaJobState.Running)) {
            FileLogger.w(TAG, "refused to dismiss active job id=$id")
            return
        }
        if (job != null) {
            _jobs.update { list -> list.filterNot { it.id == id } }
        }
        jobHistory.remove(id)
        FileLogger.i(TAG, "terminal job dismissed id=$id")
    }

    /** Clears the bounded durable history ("Clear history" in the Jobs destination). */
    fun clearHistory() {
        jobHistory.clear()
        FileLogger.i(TAG, "job history cleared")
    }

    fun cancel(id: String) {
        if (!setStateIfNotTerminal(id, MediaJobState.Cancelled)) return
        transformers[id]?.cancel()
        transformers.remove(id)
        progressPollers.remove(id)?.cancel() // for coroutine jobs, this cancels `work` itself
        _jobs.value.find { it.id == id }?.let { outputFileStore.deleteStaging(it.outputPath) }
        FileLogger.i(TAG, "job cancelled id=$id")
    }

    /**
     * Convenience entry point for "Extract Audio": stages an .mp3 output path via
     * [outputFileStore], then runs [AudioExtractor] as a coroutine job. This is what the
     * video-list/player overflow action (blueprint §3 UI) should call.
     */
    fun extractAudio(
        extractor: com.watermelon.mediatools.engine.AudioExtractor,
        inputPath: String,
        originalDisplayName: String,
        bitrateKbps: Int = com.watermelon.mediatools.engine.AudioExtractor.BitratePreset.STANDARD.kbps,
    ): String {
        val outputName = OutputNaming.extractedAudioName(originalDisplayName)
        val stagingPath = outputFileStore.stagingPathFor(MediaJobType.EXTRACT_AUDIO, outputName)
        return registerCoroutineJob(MediaJobType.EXTRACT_AUDIO, inputPath, stagingPath) { onProgress ->
            extractor.extractSuspending(inputPath, stagingPath, bitrateKbps, onProgress = onProgress)
        }
    }

    private fun pollProgress(id: String, transformer: Transformer) {
        progressPollers[id] = scope.launch {
            val holder = ProgressHolder()
            while (isActive) {
                val progressState = transformer.getProgress(holder)
                // The poller is installed before transformer.start(), so NOT_STARTED is
                // expected briefly. Breaking here permanently froze progress at zero.
                if (progressState == Transformer.PROGRESS_STATE_NOT_STARTED) {
                    delay(PROGRESS_POLL_MS)
                    continue
                }
                _jobs.update { list ->
                    list.map { if (it.id == id) it.copy(progressPercent = holder.progress) else it }
                }
                delay(PROGRESS_POLL_MS)
            }
        }
    }

    private fun stopPolling(id: String) {
        progressPollers.remove(id)?.cancel()
    }

    /**
     * Starts MediaJobService so it can show its progress/cancel notification and hold a
     * foreground-process lifetime while this job runs. Safe to call on every job start --
     * MediaJobService's onStartCommand only sets up its jobs-observer once
     * (observerJob == null check), so redundant starts are harmless.
     *
     * If [appContext] wasn't supplied, this silently does nothing -- jobs still complete
     * correctly, just without the notification/foreground protection. That's a real
     * degradation (the process could be killed if backgrounded mid-job), not a cosmetic one,
     * so callers should supply appContext in production; this fallback exists only so
     * MediaJobManager stays constructible without Android context (e.g. tests).
     */
    private fun startJobServiceIfNeeded() {
        val context = appContext ?: run {
            FileLogger.e(TAG, "no appContext supplied to MediaJobManager -- MediaJobService will not start; job will run without foreground protection")
            return
        }
        val intent = android.content.Intent(context, com.watermelon.mediatools.service.MediaJobService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    @Synchronized
    private fun setState(id: String, state: MediaJobState) {
        _jobs.update { list -> list.map { if (it.id == id) it.copy(state = state) else it } }
        // Single ingest point for durable history: active states are ignored by the history,
        // terminal transitions are recorded once, and later updates to an already-recorded
        // job (the original-file decision being resolved) are merged into that record.
        _jobs.value.firstOrNull { it.id == id }?.let { job ->
            val stage = when (state) {
                MediaJobState.Queued -> "queued"
                MediaJobState.Running -> "running"
                is MediaJobState.Completed -> "completed"
                is MediaJobState.Failed -> "failed"
                MediaJobState.Cancelled -> "cancelled"
            }
            FileLogger.diagnostic(TAG, "job_${job.type.name}_$stage")
            jobHistory.onJobUpdated(job)
        }
    }
}
