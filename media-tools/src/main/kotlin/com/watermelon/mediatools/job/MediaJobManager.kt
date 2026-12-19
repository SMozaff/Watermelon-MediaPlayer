package com.watermelon.mediatools.job

import com.watermelon.common.util.FileLogger
import com.watermelon.mediatools.engine.CompressionPreset
import com.watermelon.mediatools.engine.EngineAvailabilityInfo
import com.watermelon.mediatools.engine.EngineAvailabilityProvider
import com.watermelon.mediatools.engine.EngineCapabilityStatus
import com.watermelon.mediatools.engine.EngineHealthStore
import com.watermelon.mediatools.engine.EnginePreferenceResolver
import com.watermelon.mediatools.engine.EngineRoutingPolicy
import com.watermelon.mediatools.engine.EngineSelectionReason
import com.watermelon.mediatools.engine.InMemoryEngineHealthStore
import com.watermelon.mediatools.engine.MediaEngine
import com.watermelon.mediatools.engine.MediaEngineAvailability
import com.watermelon.mediatools.engine.MediaEngineEvent
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEnginePreference
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineResult
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.engine.MediaEngineSelection
import com.watermelon.mediatools.engine.MediaFailureCategory
import com.watermelon.mediatools.engine.MediaOperation
import com.watermelon.mediatools.engine.MediaOperationParameters
import com.watermelon.mediatools.engine.MediaProcessingException
import com.watermelon.mediatools.engine.MediaRequestValidation
import com.watermelon.mediatools.engine.MediaWorkRequest
import com.watermelon.mediatools.engine.MediaWorkSource
import com.watermelon.mediatools.engine.PreferenceResolutionSource
import com.watermelon.mediatools.engine.validate
import com.watermelon.mediatools.output.MediaJobOutputStore
import com.watermelon.mediatools.output.MediaOutputValidationException
import com.watermelon.mediatools.output.OutputNaming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val TAG = "MediaJobManager"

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
 * Phase 1: this class no longer knows which decoder/encoder/Transformer performs a job. A
 * validated [MediaWorkRequest] is routed through [MediaEngineSelector] to a registered
 * [MediaEngine], and the manager keeps the authoritative lifecycle:
 *
 * ```
 * validate request -> select engine -> execute engine -> validate output -> publish -> one terminal state
 * ```
 *
 * Engines report *processing* completion only. A job becomes [MediaJobState.Completed] solely
 * after the output was validated and published through [MediaJobOutputStore]. Cancellation is
 * cooperative: cancelling a job cancels its execution coroutine, which makes the engine
 * release platform/native resources before [CancellationException] escapes.
 */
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
    /**
     * Immutable engine registry built by the composition root. The default is empty so the
     * manager degrades to a structured `ENGINE_UNAVAILABLE` failure instead of crashing;
     * production always supplies the Android engine.
     */
    private val engineRegistry: MediaEngineRegistry = MediaEngineRegistry(emptyList()),
    private val engineSelector: MediaEngineSelector = MediaEngineSelector(engineRegistry),
    /** Output duration probe used by trim validation; injectable for deterministic tests. */
    private val outputDurationReader: MediaOutputDurationReader = AndroidMediaOutputDurationReader(),
    private val engineAvailabilityProvider: EngineAvailabilityProvider? = null,
    private val engineHealthStore: EngineHealthStore = InMemoryEngineHealthStore(),
    private val routingPolicyProvider: () -> EngineRoutingPolicy = { EngineRoutingPolicy.ProductionDefault },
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

    /** One execution coroutine per in-flight job; cancelling it is the cancellation signal. */
    private val executions = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /**
     * Submits a backend-independent request. The job id is returned immediately; the selected
     * engine runs on [scope].
     *
     * Invalid requests become a terminal [MediaJobState.Failed] with
     * [MediaFailureCategory.INVALID_REQUEST] without invoking any engine.
     */
    fun submit(
        source: MediaWorkSource,
        parameters: MediaOperationParameters,
        outputDisplayName: String,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
        explicitRequestPreference: MediaEnginePreference? = null,
        routingPolicyOverride: EngineRoutingPolicy? = null,
    ): String {
        val id = UUID.randomUUID().toString()
        val operation = operationFor(parameters)
        val type = operation.toJobType()
        val outputName = outputNameFor(operation, parameters, outputDisplayName)
        val stagingPath = outputFileStore.stagingPathFor(type, outputName)
        val request = MediaWorkRequest(
            jobId = id,
            operation = operation,
            source = source,
            parameters = parameters,
            stagingDestination = stagingPath,
        )
        val policySnapshot = routingPolicyOverride ?: routingPolicyProvider()
        val resolved = EnginePreferenceResolver.resolve(
            operation = operation,
            explicitRequestPreference = explicitRequestPreference,
            policy = policySnapshot.copy(
                globalPreference = if (explicitRequestPreference == null && preference != MediaEnginePreference.AUTO) {
                    // Backward-compatible path: legacy callers passed only `preference`.
                    preference
                } else policySnapshot.globalPreference,
            ),
        )
        val effectivePreference = if (explicitRequestPreference == null && preference != MediaEnginePreference.AUTO && routingPolicyOverride == null) {
            // Preserve legacy behavior for existing callers/tests that pass preference directly.
            preference
        } else {
            resolved.requestedPreference
        }

        val job = MediaJob(
            id = id,
            type = type,
            inputUri = source.uri,
            outputPath = stagingPath,
            state = MediaJobState.Queued,
            requestedStartMs = (parameters as? MediaOperationParameters.Trim)?.startMs,
            requestedEndMs = (parameters as? MediaOperationParameters.Trim)?.endMs,
            sourceSizeBytes = source.sizeBytes,
            targetSizeBytes = (parameters as? MediaOperationParameters.Compress.TargetSize)
                ?.let { it.targetSizeMb * 1024L * 1024L },
            requestedEnginePreference = effectivePreference,
        )
        _jobs.update { it + job }
        FileLogger.i(TAG, "job submitted id=$id type=$type operation=$operation pref=${effectivePreference.storageId} source=${resolved.source}")

        val validation = request.validate()
        if (validation is MediaRequestValidation.Invalid) {
            setState(id, MediaJobState.Failed(validation.reason, MediaFailureCategory.INVALID_REQUEST))
            FileLogger.e(TAG, "job id=$id rejected before engine selection: ${validation.reason}")
            return id
        }

        setState(id, MediaJobState.Running)
        startJobServiceIfNeeded()
        executions[id] = scope.launch { runJob(request, effectivePreference, policySnapshot) }
        return id
    }

    /** Convenience entry point for "Extract Audio" (MP3). */
    fun extractAudio(
        inputUri: String,
        originalDisplayName: String,
        bitrateKbps: Int = 128,
        durationMs: Long? = null,
        sizeBytes: Long? = null,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
        explicitRequestPreference: MediaEnginePreference? = null,
        routingPolicyOverride: EngineRoutingPolicy? = null,
    ): String = submit(
        source = MediaWorkSource(
            uri = inputUri,
            displayName = originalDisplayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
        ),
        parameters = MediaOperationParameters.ExtractMp3(bitrateKbps),
        outputDisplayName = originalDisplayName,
        preference = preference,
        explicitRequestPreference = explicitRequestPreference,
        routingPolicyOverride = routingPolicyOverride,
    )

    /** Convenience entry point for trimming. */
    fun trim(
        inputUri: String,
        originalDisplayName: String,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean = false,
        durationMs: Long? = null,
        sizeBytes: Long? = null,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
        explicitRequestPreference: MediaEnginePreference? = null,
        routingPolicyOverride: EngineRoutingPolicy? = null,
    ): String = submit(
        source = MediaWorkSource(
            uri = inputUri,
            displayName = originalDisplayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
        ),
        parameters = MediaOperationParameters.Trim(startMs, endMs, startIsVerifiedKeyframe),
        outputDisplayName = originalDisplayName,
        preference = preference,
        explicitRequestPreference = explicitRequestPreference,
        routingPolicyOverride = routingPolicyOverride,
    )

    /** Convenience entry point for preset compression. */
    fun compress(
        inputUri: String,
        originalDisplayName: String,
        preset: CompressionPreset,
        durationMs: Long? = null,
        sizeBytes: Long? = null,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
        explicitRequestPreference: MediaEnginePreference? = null,
        routingPolicyOverride: EngineRoutingPolicy? = null,
    ): String = submit(
        source = MediaWorkSource(
            uri = inputUri,
            displayName = originalDisplayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
        ),
        parameters = MediaOperationParameters.Compress.Preset(preset),
        outputDisplayName = originalDisplayName,
        preference = preference,
        explicitRequestPreference = explicitRequestPreference,
        routingPolicyOverride = routingPolicyOverride,
    )

    /** Convenience entry point for target-size compression. */
    fun compressToTargetSize(
        inputUri: String,
        originalDisplayName: String,
        targetSizeMb: Int,
        durationMs: Long? = null,
        sizeBytes: Long? = null,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
        explicitRequestPreference: MediaEnginePreference? = null,
        routingPolicyOverride: EngineRoutingPolicy? = null,
    ): String = submit(
        source = MediaWorkSource(
            uri = inputUri,
            displayName = originalDisplayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
        ),
        parameters = MediaOperationParameters.Compress.TargetSize(targetSizeMb),
        outputDisplayName = originalDisplayName,
        preference = preference,
        explicitRequestPreference = explicitRequestPreference,
        routingPolicyOverride = routingPolicyOverride,
    )

    /**
     * Runs one job to exactly one terminal outcome. Any exception that is not a cancellation
     * is normalized into a structured [MediaJobState.Failed]; `CancellationException` is
     * always rethrown so structured concurrency keeps working.
     */
    private suspend fun runJob(
        request: MediaWorkRequest,
        preference: MediaEnginePreference,
        policy: EngineRoutingPolicy = EngineRoutingPolicy.ProductionDefault,
    ) {
        val id = request.jobId
        val attemptSummaries = mutableListOf<EngineAttemptSummary>()
        var activeRequest = request
        try {
            val initialSelection = engineSelector.select(activeRequest, preference, policy)
            if (initialSelection is MediaEngineSelection.Unavailable) {
                updateJob(id) { it.copy(selectionReason = initialSelection.reason, finalFailureCategory = categoryFor(initialSelection.reason)) }
                failJob(id, categoryFor(initialSelection.reason), initialSelection.message)
                FileLogger.e(TAG, "job id=$id has no engine: ${initialSelection.reason} ${initialSelection.message}")
                return
            }
            initialSelection as MediaEngineSelection.Selected

            var currentSelection: MediaEngineSelection.Selected = initialSelection
            updateJob(id) {
                it.copy(
                    effectiveEngineId = initialSelection.engine.id,
                    initialEngineId = initialSelection.engine.id,
                    selectionReason = initialSelection.reason,
                    attemptCount = 0,
                )
            }

            var attempt = 1
            while (true) {
                val selection = currentSelection
                val engine = selection.engine
                val startedAt = System.currentTimeMillis()
                updateJob(id) {
                    it.copy(
                        effectiveEngineId = engine.id,
                        selectionReason = if (attempt == 1) selection.reason else EngineSelectionReason.FALLBACK_SELECTED,
                        attemptCount = attempt,
                        fallbackReason = if (attempt > 1) attemptSummaries.lastOrNull()?.failureCategory else null,
                        attemptSummaries = attemptSummaries.toList(),
                    )
                }
                phase0Hooks.onCoroutineWorkStarted(id)
                try {
                    val result = engine.execute(activeRequest) { event -> onEngineEvent(id, event) }
                    phase0Hooks.onProcessingFinished(id)
                    val endedAt = System.currentTimeMillis()
                    attemptSummaries += EngineAttemptSummary(
                        engineId = engine.id.storageId,
                        status = "success",
                        startedAtEpochMs = startedAt,
                        endedAtEpochMs = endedAt,
                    )
                    engineHealthStore.recordSuccess(engine.id, activeRequest.operation)
                    if (result.engineId != engine.id) {
                        FileLogger.w(TAG, "engine id mismatch for job id=$id selected=${engine.id} reported=${result.engineId}")
                    }
                    updateJob(id) {
                        it.copy(
                            effectiveEngineId = result.engineId,
                            processingPath = result.processingPath,
                            codecInfo = result.codecInfo,
                            attemptCount = attempt,
                            attemptSummaries = attemptSummaries.toList(),
                            fallbackReason = if (attempt > 1) it.fallbackReason else null,
                        )
                    }
                    finishJob(activeRequest, result)
                    return
                } catch (cancellation: CancellationException) {
                    val endedAt = System.currentTimeMillis()
                    attemptSummaries += EngineAttemptSummary(
                        engineId = engine.id.storageId,
                        status = "cancelled",
                        failureCategory = MediaFailureCategory.CANCELLED.name,
                        startedAtEpochMs = startedAt,
                        endedAtEpochMs = endedAt,
                    )
                    updateJob(id) { it.copy(attemptCount = attempt, attemptSummaries = attemptSummaries.toList()) }
                    failCleanup(id)
                    setStateIfNotTerminal(id, MediaJobState.Cancelled)
                    FileLogger.i(TAG, "job cancelled id=$id")
                    throw cancellation
                } catch (failure: Throwable) {
                    phase0Hooks.onProcessingFinished(id)
                    val endedAt = System.currentTimeMillis()
                    val normalized = normalizeFailure(failure)
                    attemptSummaries += EngineAttemptSummary(
                        engineId = engine.id.storageId,
                        status = "failed",
                        failureCategory = normalized.category.name,
                        failureMessage = normalized.message,
                        startedAtEpochMs = startedAt,
                        endedAtEpochMs = endedAt,
                    )
                    engineHealthStore.recordFailure(engine.id, activeRequest.operation, normalized.category)
                    updateJob(id) {
                        it.copy(
                            attemptCount = attempt,
                            attemptSummaries = attemptSummaries.toList(),
                            finalFailureCategory = normalized.category,
                            fallbackReason = if (attempt > 1) it.fallbackReason else null,
                        )
                    }

                    val canFallback = shouldFallback(
                        attempt = attempt,
                        failureCategory = normalized.category,
                        preference = preference,
                        policy = policy,
                    )
                    if (!canFallback) {
                        failJob(id, normalized.category, normalized.message ?: "Media processing failed")
                        FileLogger.e(TAG, "job failed id=$id category=${normalized.category}", failure)
                        return
                    }

                    // Fallback: confirm job still active, cleanup previous staging, pick alternate.
                    val currentJob = _jobs.value.firstOrNull { it.id == id }
                    if (currentJob == null || isTerminal(currentJob.state)) {
                        outputFileStore.deleteStaging(activeRequest.stagingDestination)
                        return
                    }
                    outputFileStore.deleteStaging(activeRequest.stagingDestination)

                    val alternate = selectFallbackEngine(
                        request = activeRequest,
                        preference = preference,
                        policy = policy,
                        failedEngineId = engine.id,
                    )
                    if (alternate == null) {
                        failJob(id, normalized.category, normalized.message ?: "Media processing failed")
                        FileLogger.e(TAG, "job failed id=$id category=${normalized.category} (no fallback engine)", failure)
                        return
                    }
                    // Fresh unique staging destination for fallback attempt.
                    val fallbackName = File(activeRequest.stagingDestination).nameWithoutExtension + "_fallback" + attempt
                    val fallbackExt = File(activeRequest.stagingDestination).extension
                    val fallbackPath = outputFileStore.stagingPathFor(activeRequest.operation.toJobType(), "$fallbackName.$fallbackExt")
                    activeRequest = activeRequest.copy(stagingDestination = fallbackPath, jobId = id)
                    updateJob(id) {
                        it.copy(
                            outputPath = fallbackPath,
                            fallbackReason = normalized.category.name,
                            selectionReason = EngineSelectionReason.FALLBACK_SELECTED,
                        )
                    }
                    currentSelection = alternate
                    attempt += 1
                    FileLogger.w(TAG, "job id=$id falling back from ${engine.id} to ${alternate.engine.id} after ${normalized.category}")
                    continue
                }
            }
        } catch (cancellation: CancellationException) {
            failCleanup(id)
            setStateIfNotTerminal(id, MediaJobState.Cancelled)
            FileLogger.i(TAG, "job cancelled id=$id")
            throw cancellation
        } finally {
            executions.remove(id)
        }
    }

    private data class NormalizedFailure(val category: MediaFailureCategory, val message: String?)

    private fun normalizeFailure(failure: Throwable): NormalizedFailure = when (failure) {
        is MediaProcessingException -> NormalizedFailure(failure.category, failure.message)
        is LinkageError -> NormalizedFailure(MediaFailureCategory.ENCODER_FAILED, "Media engine is unavailable on this device")
        else -> NormalizedFailure(MediaFailureCategory.UNKNOWN, failure.message ?: "Media processing failed")
    }

    private fun shouldFallback(
        attempt: Int,
        failureCategory: MediaFailureCategory,
        preference: MediaEnginePreference,
        policy: EngineRoutingPolicy,
    ): Boolean {
        if (attempt != 1) return false
        if (!policy.autoFallbackEnabled) return false
        return when (failureCategory) {
            MediaFailureCategory.CODEC_UNAVAILABLE,
            MediaFailureCategory.CODEC_INIT_FAILED,
            MediaFailureCategory.ENGINE_UNAVAILABLE -> true
            MediaFailureCategory.TRANSFORM_FAILED,
            MediaFailureCategory.ENCODER_FAILED,
            MediaFailureCategory.MUXER_FAILED,
            MediaFailureCategory.UNSUPPORTED_AUDIO_FORMAT,
            MediaFailureCategory.UNSUPPORTED_CHANNEL_LAYOUT,
            MediaFailureCategory.UNSUPPORTED_PCM_FORMAT,
            MediaFailureCategory.SOURCE_UNSUPPORTED -> true
            MediaFailureCategory.CANCELLED,
            MediaFailureCategory.PERMISSION_DENIED,
            MediaFailureCategory.STORAGE_FULL,
            MediaFailureCategory.SOURCE_CORRUPT,
            MediaFailureCategory.INVALID_REQUEST,
            MediaFailureCategory.OUTPUT_PUBLISH_FAILED,
            MediaFailureCategory.UNKNOWN -> false
            else -> false
        }
    }

    private suspend fun selectFallbackEngine(
        request: MediaWorkRequest,
        preference: MediaEnginePreference,
        policy: EngineRoutingPolicy,
        failedEngineId: MediaEngineId,
    ): MediaEngineSelection.Selected? {
        // For explicit preference, alternate only when fallback policy is enabled (checked by caller)
        // and alternate is compatible.
        val candidates = engineRegistry.engines.filter { it.id != failedEngineId }
        for (engine in candidates) {
            val availability = engineAvailabilityProvider?.availability(engine.id)
            if (availability != null && availability.availability != MediaEngineAvailability.AVAILABLE) continue
            if (engine.availability != MediaEngineAvailability.AVAILABLE) continue
            if (engine.id == MediaEngineId.RUST_NATIVE && !policy.rustExperimentalEnabled) continue
            val capability = runCatching { engine.evaluate(request) }.getOrNull() ?: continue
            if (capability.status == EngineCapabilityStatus.UNSUPPORTED) continue
            return MediaEngineSelection.Selected(
                engine = engine,
                reason = EngineSelectionReason.FALLBACK_SELECTED,
                capability = capability,
            )
        }
        return null
    }

    /** Marks the job failed and removes its staging output. Safe after cancellation. */
    private fun failJob(id: String, category: MediaFailureCategory, reason: String) {
        updateJob(id) { it.copy(finalFailureCategory = category) }
        failCleanup(id)
        setStateIfNotTerminal(id, MediaJobState.Failed(reason, category))
    }

    private fun categoryFor(reason: EngineSelectionReason): MediaFailureCategory = when (reason) {
        EngineSelectionReason.ENGINE_NOT_REGISTERED,
        EngineSelectionReason.NO_COMPATIBLE_ENGINE,
        -> MediaFailureCategory.ENGINE_UNAVAILABLE

        EngineSelectionReason.REQUEST_INVALID -> MediaFailureCategory.INVALID_REQUEST
        else -> MediaFailureCategory.ENGINE_UNAVAILABLE
    }

    /**
     * Normalizes engine progress into job state. Terminal jobs are never repainted, unknown
     * percentages stay unknown (no fabricated value), and identical values are dropped to
     * avoid flooding the UI flow.
     */
    private fun onEngineEvent(id: String, event: MediaEngineEvent) {
        if (event !is MediaEngineEvent.Progress) return
        val percent = event.percent ?: return
        val coerced = percent.coerceIn(0, 100)
        _jobs.update { list ->
            list.map { job ->
                if (job.id == id && job.state is MediaJobState.Running && job.progressPercent != coerced) {
                    job.copy(progressPercent = coerced)
                } else {
                    job
                }
            }
        }
    }

    /**
     * The disk-touching half of a successful engine execution: validate the staging output,
     * publish exactly once, and commit exactly one terminal outcome.
     */
    private suspend fun finishJob(
        request: MediaWorkRequest,
        result: MediaEngineResult,
    ) = withContext(ioDispatcher) {
        val id = request.jobId
        val job = _jobs.value.find { it.id == id } ?: run {
            FileLogger.e(TAG, "finishJob for unknown job id=$id")
            outputFileStore.deleteStaging(result.stagingOutput.path)
            return@withContext
        }
        if (isTerminal(job.state)) {
            // Cancellation (or an earlier failure) already won. Nothing may be published, and
            // any staging bytes the engine produced after that decision are removed.
            FileLogger.w(TAG, "finishJob for already-terminal job id=$id state=${job.state} -- ignoring")
            outputFileStore.deleteStaging(result.stagingOutput.path)
            return@withContext
        }

        val stagingPath = result.stagingOutput.path

        if (result.stagingOutput.sizeBytes <= 0L || !File(stagingPath).isFile) {
            failJob(id, MediaFailureCategory.OUTPUT_VALIDATION_FAILED, "Processing did not produce an output file.")
            FileLogger.e(TAG, "job id=$id rejected: zero/absent staging output at $stagingPath")
            return@withContext
        }

        // For TRIM jobs, determine the actual resulting range. Prefer engine-reported actual
        // start/end (required for native keyframe-aligned stream copy); fall back to the
        // requested start + measured output duration for legacy/Media3 paths that do not report it.
        var actualTrimRangeMs: Pair<Long, Long>? = null
        val trimParameters = request.parameters as? MediaOperationParameters.Trim
        if (request.operation == MediaOperation.TRIM && trimParameters != null) {
            val reportedStart = result.actualTrimStartMs
            val reportedEnd = result.actualTrimEndMs
            val measuredDurationMs = outputDurationReader.readDurationMs(stagingPath)
            actualTrimRangeMs = if (reportedStart != null && reportedEnd != null && reportedEnd > reportedStart) {
                reportedStart to reportedEnd
            } else {
                measuredDurationMs?.let { durationMs -> trimParameters.startMs to (trimParameters.startMs + durationMs) }
            }

            val requestedDurationMs = (trimParameters.endMs - trimParameters.startMs).coerceAtLeast(0L)
            val actualDurationMs = when {
                reportedStart != null && reportedEnd != null && reportedEnd > reportedStart -> (reportedEnd - reportedStart)
                measuredDurationMs != null -> measuredDurationMs
                else -> null
            }
            // A successful trim should be close to the selected duration. Keep a generous
            // container/export tolerance, but never publish a full-length/unclipped copy as
            // "trimmed"; that is the user-visible bug this guard prevents.
            // Native keyframe-aligned copy may expand slightly to valid boundaries.
            val alignmentToleranceMs = if (reportedStart != null && reportedEnd != null) 15_000L else 5_000L
            val maxExpectedDurationMs = requestedDurationMs + alignmentToleranceMs
            if (actualDurationMs == null || actualDurationMs <= 0L || actualDurationMs > maxExpectedDurationMs) {
                failJob(
                    id,
                    MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                    "Trim export did not produce the selected range. Nothing was saved; " +
                        "please try a shorter range or a different video file.",
                )
                FileLogger.e(
                    TAG,
                    "trim rejected id=$id requested=${trimParameters.startMs}-${trimParameters.endMs} " +
                        "requestedDurationMs=$requestedDurationMs actualDurationMs=$actualDurationMs actualRange=$actualTrimRangeMs",
                )
                return@withContext
            }
        }

        val actualOutputBytes = File(stagingPath).length()
        val outputSizeBytes = if (job.type == MediaJobType.COMPRESS) actualOutputBytes else null

        if (job.type == MediaJobType.COMPRESS) {
            // Media3 explicitly allows ExportResult.fileSizeBytes == C.LENGTH_UNSET; use the
            // real staged file length instead of treating an unset metric as a valid size.
            val sourceBytes = result.sourceSizeBytes ?: job.sourceSizeBytes
            when (
                compressionOutputSizeDecision(
                    actualBytes = actualOutputBytes,
                    sourceBytes = sourceBytes,
                    targetBytes = job.targetSizeBytes,
                )
            ) {
                CompressionOutputSizeDecision.INVALID_OUTPUT_SIZE -> {
                    failJob(
                        id,
                        MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                        "Compression did not produce a non-empty output file.",
                    )
                    FileLogger.e(TAG, "job id=$id rejected: invalid compressed staging size=$actualOutputBytes")
                    return@withContext
                }

                CompressionOutputSizeDecision.NOT_SMALLER_THAN_SOURCE -> {
                    failJob(
                        id,
                        MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                        "Compression produced a file ($actualOutputBytes bytes) that " +
                            "isn't smaller than the original ($sourceBytes bytes). Try a more " +
                            "aggressive preset.",
                    )
                    FileLogger.e(
                        TAG,
                        "job id=$id rejected: compressed size=$actualOutputBytes >= source size=$sourceBytes",
                    )
                    return@withContext
                }

                CompressionOutputSizeDecision.ABOVE_TARGET_TOLERANCE -> {
                    failJob(
                        id,
                        MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                        "Compression finished above the requested target size. Try a smaller " +
                            "target only if lower quality is acceptable.",
                    )
                    FileLogger.e(
                        TAG,
                        "job id=$id rejected: compressed size=$actualOutputBytes > target=${job.targetSizeBytes}",
                    )
                    return@withContext
                }

                CompressionOutputSizeDecision.ACCEPT -> Unit
            }
        }

        val displayName = File(stagingPath).name
        phase0Hooks.onPublicationStarted(id)
        val publishedUri = try {
            outputFileStore.publish(job.type, stagingPath, displayName).also { uri ->
                phase0Hooks.onPublicationFinished(id, uri != null)
            }
        } catch (validation: MediaOutputValidationException) {
            phase0Hooks.onPublicationFinished(id, false)
            failJob(
                id,
                MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                validation.message ?: "Output validation failed",
            )
            FileLogger.e(TAG, "output validation failed before publication id=$id", validation)
            return@withContext
        } catch (failure: Exception) {
            phase0Hooks.onPublicationFinished(id, false)
            val category = if (failure is SecurityException) {
                MediaFailureCategory.PERMISSION_DENIED
            } else {
                MediaFailureCategory.OUTPUT_PUBLISH_FAILED
            }
            failJob(id, category, failure.message ?: "Output publication failed")
            FileLogger.e(TAG, "output publication threw id=$id", failure)
            return@withContext
        }

        if (publishedUri == null) {
            // publish() deliberately leaves the staging file behind on failure, so the
            // failure path is the one that removes it (same as every other failed job).
            failJob(
                id,
                MediaFailureCategory.OUTPUT_PUBLISH_FAILED,
                "Job finished but publishing the output file failed",
            )
            FileLogger.e(TAG, "publish failed after job completed id=$id")
            return@withContext
        }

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
                result.transformEvidence,
            ),
        )
        if (applied) {
            FileLogger.i(
                TAG,
                "job completed id=$id uri=$publishedUri awaitingDecision=$awaitingDecision " +
                    "actualTrimRangeMs=$actualTrimRangeMs conversion=${result.transformEvidence?.classification}",
            )
        } else {
            outputFileStore.rollbackPublished(publishedUri)
            FileLogger.w(TAG, "job id=$id became terminal during publication -- rolled back $publishedUri")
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

    /** Applies [transform] when the job still exists and is not terminal. */
    private fun updateJob(id: String, transform: (MediaJob) -> MediaJob) {
        _jobs.update { list ->
            list.map { job ->
                if (job.id == id && !isTerminal(job.state)) transform(job) else job
            }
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

    /**
     * Cancels a live job. Cancellation wins over any late engine completion, cleans staging,
     * and cancels the execution coroutine so the engine can release resources.
     */
    fun cancel(id: String) {
        if (!setStateIfNotTerminal(id, MediaJobState.Cancelled)) return
        executions.remove(id)?.cancel()
        _jobs.value.find { it.id == id }?.let { outputFileStore.deleteStaging(it.outputPath) }
        FileLogger.i(TAG, "job cancelled id=$id")
    }

    private fun operationFor(parameters: MediaOperationParameters): MediaOperation = when (parameters) {
        is MediaOperationParameters.ExtractMp3 -> MediaOperation.EXTRACT_MP3
        is MediaOperationParameters.Trim -> MediaOperation.TRIM
        is MediaOperationParameters.Compress -> MediaOperation.COMPRESS
    }

    private fun outputNameFor(
        operation: MediaOperation,
        parameters: MediaOperationParameters,
        originalDisplayName: String,
    ): String = when (operation) {
        MediaOperation.EXTRACT_MP3 -> OutputNaming.extractedAudioName(originalDisplayName)
        MediaOperation.TRIM -> {
            val trim = parameters as MediaOperationParameters.Trim
            OutputNaming.trimmedName(originalDisplayName, trim.startMs, trim.endMs)
        }
        MediaOperation.COMPRESS -> OutputNaming.compressedName(originalDisplayName)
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

private fun MediaOperation.toJobType(): MediaJobType = when (this) {
    MediaOperation.EXTRACT_MP3 -> MediaJobType.EXTRACT_AUDIO
    MediaOperation.TRIM -> MediaJobType.TRIM
    MediaOperation.COMPRESS -> MediaJobType.COMPRESS
}

/** Supplies the measured duration of a staging output for trim validation. */
fun interface MediaOutputDurationReader {
    fun readDurationMs(path: String): Long?
}

/**
 * Android implementation, preserving the Phase 0 measurement approach. The output file's own
 * timeline always starts at 0, so the manager cannot independently recover which source
 * timestamp became output time 0; it combines the requested start with this duration.
 */
class AndroidMediaOutputDurationReader : MediaOutputDurationReader {
    override fun readDurationMs(path: String): Long? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION,
            )?.toLongOrNull()
        } catch (failure: Exception) {
            FileLogger.e(TAG, "could not read output duration for $path", failure)
            null
        } finally {
            retriever.release()
        }
    }
}
