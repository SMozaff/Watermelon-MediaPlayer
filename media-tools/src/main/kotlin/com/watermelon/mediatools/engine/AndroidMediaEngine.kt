package com.watermelon.mediatools.engine

import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import com.watermelon.common.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "AndroidMediaEngine"
private const val PROGRESS_POLL_MS = 250L

/**
 * Maps pinned Media3 export error codes onto the shared failure taxonomy.
 * Deliberately conservative: a codec/export error is not automatically "retryable" and the
 * unknown case keeps a useful message instead of inventing a specific cause.
 */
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

/**
 * Production Android backend. It delegates to the verified Phase 0 implementations
 * ([AudioExtractor] + Java LAME, [VideoTrimmer], [VideoCompressor]) without changing their
 * algorithms, defaults or output semantics.
 *
 * What this adapter conceals from the shared contract:
 * - MediaExtractor/MediaCodec and ContentResolver details;
 * - Media3 Transformer construction, looper confinement, progress polling and cancellation;
 * - the concrete staging file layout.
 *
 * Threading: Media3's Transformer must be built, started, polled and cancelled on the thread
 * that owns the application looper. The adapter posts all Transformer work to the main looper
 * regardless of which dispatcher called [execute]. The MP3 path runs its blocking decode loop
 * on [ioDispatcher] and relies on cooperative coroutine cancellation.
 *
 * [hooks] are Phase 0 observation seams (benchmarks/instrumentation). Production uses no-ops.
 */
@OptIn(UnstableApi::class)
class AndroidMediaEngine(
    private val context: Context,
    private val videoTrimmer: VideoTrimmer = VideoTrimmer(context),
    private val videoCompressor: VideoCompressor = VideoCompressor(context),
    private val sourceProbe: MediaSourceProbe = AndroidMediaSourceProbe(context),
    private val hooks: Hooks = Hooks(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : MediaEngine {

    class Hooks(
        val afterTransformerStart: (jobId: String) -> Unit = {},
        val onAudioDecoderCreated: (codecName: String) -> Unit = {},
        val onAudioPipelineInitialized: () -> Unit = {},
    )

    override val id: MediaEngineId = MediaEngineId.ANDROID_SYSTEM

    override val availability: MediaEngineAvailability = MediaEngineAvailability.AVAILABLE

    override suspend fun evaluate(request: MediaWorkRequest): EngineCapability {
        val validation = request.validate()
        if (validation is MediaRequestValidation.Invalid) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS,
                validation.reason,
            )
        }

        return withContext(ioDispatcher) {
            currentCoroutineContext().ensureActive()
            val probe = try {
                sourceProbe.probe(request.source.uri)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                return@withContext EngineCapability.unknown(failure.message)
            }
            currentCoroutineContext().ensureActive()

            when (probe) {
                is MediaSourceProbeResult.Unreadable -> EngineCapability.unsupported(
                    when (probe.category) {
                        MediaFailureCategory.SOURCE_NOT_FOUND -> EngineCapabilityReasonCode.SOURCE_NOT_FOUND
                        MediaFailureCategory.PERMISSION_DENIED -> EngineCapabilityReasonCode.SOURCE_UNREADABLE
                        else -> EngineCapabilityReasonCode.SOURCE_UNREADABLE
                    },
                    probe.reason,
                )

                is MediaSourceProbeResult.Probed -> evaluateProbed(request, probe)
            }
        }
    }

    private fun evaluateProbed(
        request: MediaWorkRequest,
        probe: MediaSourceProbeResult.Probed,
    ): EngineCapability {
        val facts = buildList {
            add("audio-tracks=${probe.audioTracks.size}")
            add("video-tracks=${probe.videoMimeTypes.size}")
            probe.durationMs?.let { add("duration-ms=$it") }
        }

        if (probe.audioTracks.isEmpty() && probe.videoMimeTypes.isEmpty()) {
            return EngineCapability(
                status = EngineCapabilityStatus.UNSUPPORTED,
                reasons = listOf(
                    EngineCapabilityReason(
                        EngineCapabilityReasonCode.SOURCE_CONTAINER_UNSUPPORTED,
                        "The source exposes no audio or video tracks",
                    ),
                ),
                facts = facts,
            )
        }

        return when (request.operation) {
            MediaOperation.EXTRACT_MP3 -> evaluateMp3(probe, facts)
            MediaOperation.TRIM -> {
                // Trim may transmux (no encoder required) or transcode. Missing decoder
                // inventory is therefore not a rejection: Media3 still gets the attempt.
                EngineCapability.supported(*facts.toTypedArray())
            }
            MediaOperation.COMPRESS -> evaluateCompression(probe, facts)
        }
    }

    private fun evaluateMp3(
        probe: MediaSourceProbeResult.Probed,
        facts: List<String>,
    ): EngineCapability {
        val audio = probe.audioTracks.firstOrNull()
            ?: return EngineCapability(
                status = EngineCapabilityStatus.UNSUPPORTED,
                reasons = listOf(
                    EngineCapabilityReason(
                        EngineCapabilityReasonCode.NO_AUDIO_TRACK,
                        "The source has no audio track",
                    ),
                ),
                facts = facts,
            )

        val channels = audio.channelCount
        if (channels != null && channels !in 1..2) {
            return EngineCapability(
                status = EngineCapabilityStatus.UNSUPPORTED,
                reasons = listOf(
                    EngineCapabilityReason(
                        EngineCapabilityReasonCode.AUDIO_LAYOUT_UNSUPPORTED,
                        "MP3 export supports mono/stereo, source has $channels channels",
                    ),
                ),
                facts = facts,
            )
        }

        val mime = audio.mimeType
        if (mime != null && !hasDecoder(mime)) {
            return EngineCapability(
                status = EngineCapabilityStatus.UNSUPPORTED,
                reasons = listOf(
                    EngineCapabilityReason(
                        EngineCapabilityReasonCode.SOURCE_CODEC_UNSUPPORTED,
                        "No decoder is advertised for $mime",
                    ),
                ),
                facts = facts,
            )
        }

        return EngineCapability.supported(*facts.toTypedArray())
    }

    private fun evaluateCompression(
        probe: MediaSourceProbeResult.Probed,
        facts: List<String>,
    ): EngineCapability {
        // Compression explicitly requests H.264 video and AAC audio with encoder fallback
        // disabled, so a definitively missing encoder is a real rejection. Decoder inventory
        // is only used to reject sources with no matching decoder at all.
        if (probe.videoMimeTypes.isNotEmpty() && !hasEncoder("video/avc")) {
            return EngineCapability(
                status = EngineCapabilityStatus.UNSUPPORTED,
                reasons = listOf(
                    EngineCapabilityReason(
                        EngineCapabilityReasonCode.ENCODER_UNAVAILABLE,
                        "No H.264 encoder is advertised on this device",
                    ),
                ),
                facts = facts,
            )
        }
        if (probe.audioTracks.isNotEmpty() && !hasEncoder("audio/mp4a-latm")) {
            return EngineCapability(
                status = EngineCapabilityStatus.UNSUPPORTED,
                reasons = listOf(
                    EngineCapabilityReason(
                        EngineCapabilityReasonCode.ENCODER_UNAVAILABLE,
                        "No AAC encoder is advertised on this device",
                    ),
                ),
                facts = facts,
            )
        }
        return EngineCapability.supported(*facts.toTypedArray())
    }

    private fun hasDecoder(mime: String): Boolean = codecInventory().any { info ->
        !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
    }

    private fun hasEncoder(mime: String): Boolean = codecInventory().any { info ->
        info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
    }

    private fun codecInventory(): Array<android.media.MediaCodecInfo> =
        runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }
            .getOrElse {
                FileLogger.e(TAG, "codec inventory unavailable", it)
                emptyArray<android.media.MediaCodecInfo>()
            }

    override suspend fun execute(
        request: MediaWorkRequest,
        events: MediaEngineEventSink,
    ): MediaEngineResult {
        val validation = request.validate()
        if (validation is MediaRequestValidation.Invalid) {
            throw MediaEngineException(MediaFailureCategory.INVALID_REQUEST, validation.reason)
        }
        return when (request.operation) {
            MediaOperation.EXTRACT_MP3 -> executeMp3(request, events)
            MediaOperation.TRIM,
            MediaOperation.COMPRESS -> executeTransformer(request, events)
        }
    }

    private suspend fun executeMp3(
        request: MediaWorkRequest,
        events: MediaEngineEventSink,
    ): MediaEngineResult {
        val parameters = request.parameters as? MediaOperationParameters.ExtractMp3
            ?: throw MediaEngineException(
                MediaFailureCategory.INVALID_REQUEST,
                "EXTRACT_MP3 requires ExtractMp3 parameters",
            )

        val startedAt = SystemClock.elapsedRealtime()
        var decoderName: String? = null
        val extractor = AudioExtractor(
            context,
            AudioExtractor.Phase0Hooks(
                onDecoderCreated = { name ->
                    decoderName = name
                    hooks.onAudioDecoderCreated(name)
                },
                onPipelineInitialized = { hooks.onAudioPipelineInitialized() },
            ),
        )

        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING))
        val result = withContext(ioDispatcher) {
            extractor.extractSuspending(
                inputPath = request.source.uri,
                outputPath = request.stagingDestination,
                bitrateKbps = parameters.bitrateKbps,
                onProgress = { percent ->
                    events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PROCESSING, percent))
                },
            )
        }
        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.FINALIZING))

        val staging = File(request.stagingDestination)
        return MediaEngineResult(
            engineId = id,
            operation = request.operation,
            stagingOutput = MediaStagingOutput(
                path = staging.absolutePath,
                sizeBytes = if (staging.isFile) staging.length() else 0L,
                durationMs = (result.durationUs / 1_000L).takeIf { it > 0L },
            ),
            processingPath = MediaProcessingPath.SOFTWARE,
            codecInfo = MediaCodecInfo(
                audioMimeType = "audio/mpeg",
                audioDecoderName = decoderName,
                // java-lame is the verified Phase 0 software MP3 encoder; this is a fact about
                // the selected implementation, not an inference from "Android".
                audioEncoderName = "java-lame-v3.98.4",
            ),
            sourceSizeBytes = request.source.sizeBytes ?: sourceProbe.sizeBytes(request.source.uri),
            timing = MediaProcessingTiming(SystemClock.elapsedRealtime() - startedAt),
        )
    }

    private suspend fun executeTransformer(
        request: MediaWorkRequest,
        events: MediaEngineEventSink,
    ): MediaEngineResult {
        val callerContext = currentCoroutineContext()
        val mainHandler = Handler(Looper.getMainLooper())
        val completed = AtomicBoolean(false)
        val outcome = CompletableDeferred<MediaEngineResult>()
        val startedAt = AtomicLong(SystemClock.elapsedRealtime())
        val progressHolder = ProgressHolder()

        var transformer: Transformer? = null
        var poller: Runnable? = null

        fun stopPoller() {
            poller?.let { mainHandler.removeCallbacks(it) }
            poller = null
        }

        fun settleOnce(result: Result<MediaEngineResult>) {
            if (!completed.compareAndSet(false, true)) return
            stopPoller()
            // CompletableDeferred's terminal transition is atomic and idempotent: a late
            // Media3 callback that loses the race against cancellation is silently dropped
            // instead of throwing "Already resumed" on the application looper.
            result.fold(
                onSuccess = { value -> outcome.complete(value) },
                onFailure = { failure -> outcome.completeExceptionally(failure) },
            )
        }

        fun resultFor(exportResult: ExportResult): MediaEngineResult {
            val evidence = MediaTransformEvidence.from(exportResult)
            val staging = File(request.stagingDestination)
            return MediaEngineResult(
                engineId = id,
                operation = request.operation,
                stagingOutput = MediaStagingOutput(
                    path = staging.absolutePath,
                    sizeBytes = if (staging.isFile) staging.length() else 0L,
                ),
                processingPath = processingPathFor(evidence.classification),
                codecInfo = MediaCodecInfo(
                    audioMimeType = evidence.audioMimeType,
                    videoMimeType = evidence.videoMimeType,
                    audioEncoderName = evidence.audioEncoderName,
                    videoEncoderName = evidence.videoEncoderName,
                ),
                transformEvidence = evidence,
                sourceSizeBytes = request.source.sizeBytes ?: sourceProbe.sizeBytes(request.source.uri),
                timing = MediaProcessingTiming(SystemClock.elapsedRealtime() - startedAt.get()),
            )
        }

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                settleOnce(Result.success(resultFor(exportResult)))
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException,
            ) {
                settleOnce(
                    Result.failure<MediaEngineResult>(
                        MediaEngineException(
                            classifyTransformerFailure(exportException.errorCode),
                            exportException.message ?: "Media export failed",
                            exportException,
                        ),
                    ),
                )
            }

            override fun onFallbackApplied(
                composition: Composition,
                originalRequest: TransformationRequest,
                fallbackRequest: TransformationRequest,
            ) {
                // Fallback is not failure. The completion evidence records the real per-track
                // conversion outcome; Phase 1 does not infer stream copy from it.
                FileLogger.w(TAG, "job ${request.jobId} fell back: $originalRequest -> $fallbackRequest")
            }
        }

        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING))

        // Job.invokeOnCompletion is the public cancellation hook; CancellableContinuation's
        // invokeOnCancellation/tryResume pair is internal in kotlinx.coroutines 1.11.0. Register
        // before posting so cancellation is observable even if the start block has not run yet.
        val callerCompletion = callerContext.job.invokeOnCompletion { cause ->
            if (cause == null) return@invokeOnCompletion
            mainHandler.post {
                stopPoller()
                runCatching { transformer?.cancel() }
                    .onFailure { FileLogger.e(TAG, "Transformer cancel failed", it) }
            }
        }

        mainHandler.post {
            if (completed.get() || !callerContext.isActive) return@post
            try {
                startedAt.set(SystemClock.elapsedRealtime())
                val started = when (request.operation) {
                    MediaOperation.TRIM -> {
                        val parameters = request.parameters as MediaOperationParameters.Trim
                        videoTrimmer.start(
                            inputUri = Uri.parse(request.source.uri),
                            outputPath = request.stagingDestination,
                            startMs = parameters.startMs,
                            endMs = parameters.endMs,
                            startIsVerifiedKeyframe = parameters.startIsVerifiedKeyframe,
                            listener = listener,
                        )
                    }

                    MediaOperation.COMPRESS -> when (val parameters = request.parameters) {
                        is MediaOperationParameters.Compress.Preset -> videoCompressor.start(
                            inputUri = Uri.parse(request.source.uri),
                            outputPath = request.stagingDestination,
                            preset = parameters.preset,
                            listener = listener,
                        )

                        is MediaOperationParameters.Compress.TargetSize -> videoCompressor.startTargetSize(
                            inputUri = Uri.parse(request.source.uri),
                            outputPath = request.stagingDestination,
                            targetSizeMb = parameters.targetSizeMb,
                            listener = listener,
                        )

                        else -> throw MediaEngineException(
                            MediaFailureCategory.INVALID_REQUEST,
                            "COMPRESS requires compression parameters",
                        )
                    }

                    MediaOperation.EXTRACT_MP3 -> throw MediaEngineException(
                        MediaFailureCategory.INVALID_REQUEST,
                        "MP3 extraction does not use Transformer",
                    )
                }
                transformer = started
                hooks.afterTransformerStart(request.jobId)

                val runnable = object : Runnable {
                    override fun run() {
                        if (completed.get() || !callerContext.isActive) return
                        val current = transformer ?: return
                        when (current.getProgress(progressHolder)) {
                            Transformer.PROGRESS_STATE_AVAILABLE ->
                                events.emit(
                                    MediaEngineEvent.Progress(
                                        MediaEnginePhase.PROCESSING,
                                        progressHolder.progress,
                                    ),
                                )
                            Transformer.PROGRESS_STATE_NOT_STARTED ->
                                events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING))
                            else ->
                                events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PROCESSING))
                        }
                        mainHandler.postDelayed(this, PROGRESS_POLL_MS)
                    }
                }
                poller = runnable
                mainHandler.postDelayed(runnable, PROGRESS_POLL_MS)

            } catch (cancellation: CancellationException) {
                settleOnce(Result.failure(cancellation))
            } catch (failure: Exception) {
                settleOnce(
                    Result.failure<MediaEngineResult>(
                        MediaEngineException(
                            MediaFailureCategory.TRANSFORM_FAILED,
                            failure.message ?: "Could not start media processing",
                            failure,
                        ),
                    ),
                )
            }
        }
        return try {
            outcome.await()
        } finally {
            callerCompletion.dispose()
        }
    }

    /**
     * Media3 reports transmux/transcode, not packet-level stream copy nor accelerator identity.
     * STREAM_COPY stays reserved for stronger evidence; TRANSCODE cannot be honestly labelled
     * hardware or software from the pinned API, so it remains UNKNOWN.
     */
    @OptIn(UnstableApi::class)
    private fun processingPathFor(
        classification: MediaConversionClassification,
    ): MediaProcessingPath = when (classification) {
        MediaConversionClassification.STREAM_COPY -> MediaProcessingPath.STREAM_COPY
        MediaConversionClassification.MIXED -> MediaProcessingPath.MIXED
        MediaConversionClassification.TRANSMUX,
        MediaConversionClassification.TRANSCODE,
        MediaConversionClassification.UNKNOWN -> MediaProcessingPath.UNKNOWN
    }
}
