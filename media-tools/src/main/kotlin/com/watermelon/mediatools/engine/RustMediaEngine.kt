package com.watermelon.mediatools.engine

import android.content.Context
import android.net.Uri
import com.watermelon.rustnativebridge.AndroidContentSourceBridge
import com.watermelon.rustnativebridge.BridgeOutcome
import com.watermelon.rustnativebridge.JnaRustNativeBridge
import com.watermelon.rustnativebridge.RustNativeBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Phase 3/4 Rust-native engine (experimental, internal gate).
 *
 * Real processing paths:
 * - MP3 extraction (Phase 3): demux/decode -> PCM16 -> Shine MP3 encode -> staging.
 * - Video trim (Phase 4): MP4 stream-copy demux/remux (H.264/AVC + AAC) -> staging.
 *
 * Kotlin opens source via ContentResolver and transfers a duplicated descriptor to Rust.
 * Rust writes only to the manager-owned staging path. No MediaStore publication, no source mutation.
 */
class RustMediaEngine @JvmOverloads constructor(
    private val context: Context,
    private val bridge: RustNativeBridge = RustNativeBridge(JnaRustNativeBridge()),
) : MediaEngine {

    override val id: MediaEngineId = MediaEngineId.RUST_NATIVE

    // Availability is reported as AVAILABLE; selection is still gated by registry composition
    // and explicit/Auto policy (engine remains out of default production registration).
    override val availability: MediaEngineAvailability = MediaEngineAvailability.AVAILABLE

    override suspend fun evaluate(request: MediaWorkRequest): EngineCapability {
        return when (request.operation) {
            MediaOperation.EXTRACT_MP3 -> evaluateMp3(request)
            MediaOperation.TRIM -> evaluateTrim(request)
            MediaOperation.COMPRESS -> EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.OPERATION_NOT_SUPPORTED, request.operation.name),
            )
        }
    }

    private fun evaluateMp3(request: MediaWorkRequest): EngineCapability {
        val params = request.parameters as? MediaOperationParameters.ExtractMp3
            ?: return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.INVALID_PARAMETERS, "EXTRACT_MP3 params required"),
            )
        if (params.bitrateKbps !in 32..320) {
            return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.INVALID_PARAMETERS, "bitrate must be 32..320"),
            )
        }
        val uri = runCatching { Uri.parse(request.source.uri) }.getOrNull()
            ?: return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.SOURCE_UNREADABLE, "invalid source uri"),
            )
        val scheme = uri.scheme
        val supportedScheme = scheme == null || scheme == "file" || scheme == "content" || scheme == "android.resource"
        if (!supportedScheme) {
            return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.SOURCE_UNSUPPORTED, "unsupported uri scheme"),
            )
        }
        return EngineCapability.supported(
            facts = mapOf("engine" to "rust_native", "format" to "mp3", "encoder" to "shine-vendored"),
        )
    }

    private fun evaluateTrim(request: MediaWorkRequest): EngineCapability {
        val params = request.parameters as? MediaOperationParameters.Trim
            ?: return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.INVALID_PARAMETERS, "TRIM params required"),
            )
        if (params.startMs < 0 || params.endMs <= params.startMs) {
            return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.INVALID_PARAMETERS, "invalid trim range"),
            )
        }
        val uri = runCatching { Uri.parse(request.source.uri) }.getOrNull()
            ?: return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.SOURCE_UNREADABLE, "invalid source uri"),
            )
        val scheme = uri.scheme
        val supportedScheme = scheme == null || scheme == "file" || scheme == "content" || scheme == "android.resource"
        if (!supportedScheme) {
            return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.SOURCE_UNSUPPORTED, "unsupported uri scheme"),
            )
        }
        // Conservative: claim support only for MP4 stream-copy path (H.264+AAC). Actual codec
        // validation happens in native code; unsupported cases return structured errors.
        val name = (request.source.displayName ?: request.source.uri).lowercase()
        val looksMp4 = name.endsWith(".mp4") || name.endsWith(".m4v") || name.contains("mp4")
        return if (looksMp4) {
            EngineCapability.supported(
                facts = mapOf(
                    "engine" to "rust_native",
                    "operation" to "trim",
                    "mode" to "stream_copy",
                    "container" to "mp4",
                    "video" to "h264",
                    "audio" to "aac",
                ),
            )
        } else {
            EngineCapability.unsupported(
                EngineCapabilityReason(
                    EngineCapabilityReasonCode.SOURCE_CONTAINER_UNSUPPORTED,
                    "Phase 4 native trim currently supports MP4 (H.264/AAC) stream copy only",
                ),
            )
        }
    }

    override suspend fun execute(request: MediaWorkRequest, events: MediaEngineEventSink): MediaEngineResult = withContext(Dispatchers.IO) {
        when (request.operation) {
            MediaOperation.EXTRACT_MP3 -> executeMp3(request, events)
            MediaOperation.TRIM -> executeTrim(request, events)
            MediaOperation.COMPRESS -> throw MediaEngineException(MediaFailureCategory.INVALID_REQUEST, "Rust engine does not support compression")
        }
    }

    private suspend fun executeMp3(request: MediaWorkRequest, events: MediaEngineEventSink): MediaEngineResult {
        val params = request.parameters as? MediaOperationParameters.ExtractMp3
            ?: throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "EXTRACT_MP3 parameters required")
        if (params.bitrateKbps !in 32..320) {
            throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "bitrate must be 32..320 kbps")
        }
        val sourceUri = Uri.parse(request.source.uri)
        val staging = File(request.stagingDestination)
        staging.parentFile?.mkdirs()

        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING, null))
        val session = bridge.createSession()
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) { runCatching { bridge.cancel(session) } }
        }
        try {
            coroutineContext.ensureActive()
            val outcome = if (sourceUri.scheme == "file" || sourceUri.scheme == null) {
                val path = sourceUri.path ?: request.source.uri
                bridge.runMp3Extract(session = session, input = path, fd = -1, staging = staging.absolutePath, bitrateKbps = params.bitrateKbps)
            } else {
                AndroidContentSourceBridge(context.contentResolver, bridge).runMp3(
                    session = session, source = sourceUri, staging = staging, bitrateKbps = params.bitrateKbps,
                )
            }
            coroutineContext.ensureActive()
            when (outcome) {
                is BridgeOutcome.Mp3Done -> {
                    if (outcome.cancelled) throw CancellationException("Rust MP3 extraction cancelled")
                    if (outcome.outputBytes <= 0L || !staging.exists()) {
                        throw MediaProcessingException(MediaFailureCategory.OUTPUT_VALIDATION_FAILED, "native engine produced no output")
                    }
                    events.emit(MediaEngineEvent.Progress(MediaEnginePhase.FINALIZING, 100))
                    MediaEngineResult(
                        engineId = id,
                        operation = request.operation,
                        stagingOutput = MediaStagingOutput(path = staging.absolutePath, sizeBytes = staging.length(), durationMs = outcome.durationMs),
                        processingPath = MediaProcessingPath.SOFTWARE,
                        codecInfo = MediaCodecInfo(audioMimeType = "audio/mpeg", audioEncoderName = "shine-vendored-lgpl2.1-or-later", audioDecoderName = "symphonia"),
                        sourceSizeBytes = request.source.sizeBytes ?: outcome.inputBytes.takeIf { it > 0 },
                        warnings = emptyList(),
                    )
                }
                is BridgeOutcome.OperationDone -> throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
                is BridgeOutcome.TrimDone -> throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
                is BridgeOutcome.OperationFailed -> throw MediaProcessingException(mapError(outcome.errorCode), outcome.message.ifBlank { "native mp3 extraction failed" })
            }
        } catch (ce: CancellationException) {
            runCatching { bridge.cancel(session) }
            runCatching { if (staging.exists()) staging.delete() }
            throw ce
        } catch (e: MediaProcessingException) {
            runCatching { if (staging.exists()) staging.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { if (staging.exists()) staging.delete() }
            throw MediaProcessingException(MediaFailureCategory.UNKNOWN, t.message ?: "native mp3 extraction failed", t)
        } finally {
            cancelHandle?.dispose()
            runCatching { bridge.close(session) }
        }
    }

    private suspend fun executeTrim(request: MediaWorkRequest, events: MediaEngineEventSink): MediaEngineResult {
        val params = request.parameters as? MediaOperationParameters.Trim
            ?: throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "TRIM parameters required")
        if (params.startMs < 0 || params.endMs <= params.startMs) {
            throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "invalid trim range")
        }
        val sourceUri = Uri.parse(request.source.uri)
        val staging = File(request.stagingDestination)
        staging.parentFile?.mkdirs()

        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING, null))
        val session = bridge.createSession()
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) { runCatching { bridge.cancel(session) } }
        }
        try {
            coroutineContext.ensureActive()
            val outcome = if (sourceUri.scheme == "file" || sourceUri.scheme == null) {
                val path = sourceUri.path ?: request.source.uri
                bridge.runTrim(session = session, input = path, fd = -1, staging = staging.absolutePath, startMs = params.startMs, endMs = params.endMs, startIsVerifiedKeyframe = params.startIsVerifiedKeyframe)
            } else {
                AndroidContentSourceBridge(context.contentResolver, bridge).runTrim(
                    session = session, source = sourceUri, staging = staging,
                    startMs = params.startMs, endMs = params.endMs, startIsVerifiedKeyframe = params.startIsVerifiedKeyframe,
                )
            }
            coroutineContext.ensureActive()
            when (outcome) {
                is BridgeOutcome.TrimDone -> {
                    if (outcome.cancelled) throw CancellationException("Rust trim cancelled")
                    if (outcome.outputBytes <= 0L || !staging.exists()) {
                        throw MediaProcessingException(MediaFailureCategory.OUTPUT_VALIDATION_FAILED, "native engine produced no output")
                    }
                    events.emit(MediaEngineEvent.Progress(MediaEnginePhase.FINALIZING, 100))
                    MediaEngineResult(
                        engineId = id,
                        operation = request.operation,
                        stagingOutput = MediaStagingOutput(
                            path = staging.absolutePath,
                            sizeBytes = staging.length(),
                            durationMs = (outcome.actualEndMs - outcome.actualStartMs).takeIf { it > 0 },
                        ),
                        processingPath = MediaProcessingPath.STREAM_COPY,
                        codecInfo = MediaCodecInfo(videoMimeType = "video/avc", audioMimeType = "audio/mp4a-latm"),
                        sourceSizeBytes = request.source.sizeBytes ?: outcome.inputBytes.takeIf { it > 0 },
                        actualTrimStartMs = outcome.actualStartMs,
                        actualTrimEndMs = outcome.actualEndMs,
                        warnings = listOf("native_trim=stream_copy;requested=${outcome.requestedStartMs}-${outcome.requestedEndMs};actual=${outcome.actualStartMs}-${outcome.actualEndMs}"),
                    )
                }
                is BridgeOutcome.Mp3Done -> throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
                is BridgeOutcome.OperationDone -> throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
                is BridgeOutcome.OperationFailed -> throw MediaProcessingException(mapError(outcome.errorCode), outcome.message.ifBlank { "native trim failed" })
            }
        } catch (ce: CancellationException) {
            runCatching { bridge.cancel(session) }
            runCatching { if (staging.exists()) staging.delete() }
            throw ce
        } catch (e: MediaProcessingException) {
            runCatching { if (staging.exists()) staging.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { if (staging.exists()) staging.delete() }
            throw MediaProcessingException(MediaFailureCategory.UNKNOWN, t.message ?: "native trim failed", t)
        } finally {
            cancelHandle?.dispose()
            runCatching { bridge.close(session) }
        }
    }

    private fun mapError(code: Int): MediaFailureCategory = when (code) {
        1 -> MediaFailureCategory.INVALID_REQUEST
        2 -> MediaFailureCategory.INVALID_REQUEST
        3 -> MediaFailureCategory.INVALID_REQUEST
        4 -> MediaFailureCategory.SOURCE_UNREADABLE
        5 -> MediaFailureCategory.PERMISSION_DENIED
        6 -> MediaFailureCategory.SOURCE_UNSUPPORTED
        7 -> MediaFailureCategory.SOURCE_UNREADABLE
        8 -> MediaFailureCategory.OUTPUT_IO
        9 -> MediaFailureCategory.UNKNOWN
        10 -> MediaFailureCategory.ENGINE_UNAVAILABLE
        11 -> MediaFailureCategory.ENGINE_UNAVAILABLE
        12 -> MediaFailureCategory.UNKNOWN
        13 -> MediaFailureCategory.CANCELLED
        else -> MediaFailureCategory.UNKNOWN
    }
}
