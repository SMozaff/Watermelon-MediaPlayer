package com.watermelon.mediatools.engine

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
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
 * - Video compression (Phase 5, experimental): NDK MediaCodec H.264/AAC transcode -> staging.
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
        val probe = probeNativeAvailability()
        if (probe != null) return probe
        return when (request.operation) {
            MediaOperation.EXTRACT_MP3 -> evaluateMp3(request)
            MediaOperation.TRIM -> evaluateTrim(request)
            MediaOperation.COMPRESS -> evaluateCompress(request)
        }
    }

    fun probeNativeAvailability(): EngineCapability? {
        return try {
            bridge.abiVersionChecked()
            null
        } catch (e: UnsatisfiedLinkError) {
            EngineCapability.unsupported(EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED, "native library unavailable: ${e.message}")
        } catch (e: LinkageError) {
            EngineCapability.unsupported(EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED, "native library incompatible: ${e.message}")
        } catch (e: IllegalStateException) {
            EngineCapability.unsupported(EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED, "native ABI incompatible: ${e.message}")
        } catch (e: Throwable) {
            EngineCapability.unsupported(EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED, "native engine unavailable: ${e.message}")
        }
    }

    private fun evaluateMp3(request: MediaWorkRequest): EngineCapability {
        val params = request.parameters as? MediaOperationParameters.ExtractMp3
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS, "EXTRACT_MP3 params required",
            )
        if (params.bitrateKbps !in 32..320) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS, "bitrate must be 32..320",
            )
        }
        val uri = runCatching { Uri.parse(request.source.uri) }.getOrNull()
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE, "invalid source uri",
            )
        val scheme = uri.scheme
        val supportedScheme = scheme == null || scheme == "file" || scheme == "content" || scheme == "android.resource"
        if (!supportedScheme) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE, "unsupported uri scheme",
            )
        }
        return EngineCapability.supported(
            "engine=rust_native",
            "format=mp3",
            "encoder=shine-vendored",
        )
    }

    private fun evaluateTrim(request: MediaWorkRequest): EngineCapability {
        val params = request.parameters as? MediaOperationParameters.Trim
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS, "TRIM params required",
            )
        if (params.startMs < 0 || params.endMs <= params.startMs) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS, "invalid trim range",
            )
        }
        val uri = runCatching { Uri.parse(request.source.uri) }.getOrNull()
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE, "invalid source uri",
            )
        val scheme = uri.scheme
        val supportedScheme = scheme == null || scheme == "file" || scheme == "content" || scheme == "android.resource"
        if (!supportedScheme) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE, "unsupported uri scheme",
            )
        }
        // Conservative: claim support only for MP4 stream-copy path (H.264+AAC). Actual codec
        // validation happens in native code; unsupported cases return structured errors.
        val name = (request.source.displayName ?: request.source.uri).lowercase()
        val looksMp4 = name.endsWith(".mp4") || name.endsWith(".m4v") || name.contains("mp4")
        return if (looksMp4) {
            EngineCapability.supported(
                "engine=rust_native",
                "operation=trim",
                "mode=stream_copy",
                "container=mp4",
                "video=h264",
                "audio=aac",
            )
        } else {
            EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_CONTAINER_UNSUPPORTED, "Phase 4 native trim currently supports MP4 (H.264/AAC) stream copy only",
            )
        }
    }

    override suspend fun execute(request: MediaWorkRequest, events: MediaEngineEventSink): MediaEngineResult = withContext(Dispatchers.IO) {
        when (request.operation) {
            MediaOperation.EXTRACT_MP3 -> executeMp3(request, events)
            MediaOperation.TRIM -> executeTrim(request, events)
            MediaOperation.COMPRESS -> executeCompress(request, events)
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
        return try {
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
                is BridgeOutcome.CompressDone -> throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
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
        return try {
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
                is BridgeOutcome.CompressDone -> throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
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

    private data class NativeSourceInfo(
        val shortSidePx: Int?,
        val rotationDegrees: Int,
        val durationMs: Long?,
    )

    private data class NativeCompressionPlan(
        val mode: Int,
        val targetShortSidePx: Int,
        val videoBitrateBps: Int,
        val audioBitrateBps: Int,
        val targetSizeMb: Int,
        val sourceDurationMs: Long,
        val sourceSizeBytes: Long,
        val rotationDegrees: Int,
    )

    private fun readNativeSourceInfo(uri: Uri): NativeSourceInfo {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            NativeSourceInfo(
                shortSidePx = if (width != null && height != null && width > 0 && height > 0) minOf(width, height) else null,
                rotationDegrees = rotation,
                durationMs = duration?.takeIf { it > 0 },
            )
        } catch (e: Exception) {
            NativeSourceInfo(shortSidePx = null, rotationDegrees = -1, durationMs = null)
        } finally {
            retriever.release()
        }
    }

    private fun compressionPlan(
        params: MediaOperationParameters.Compress,
        request: MediaWorkRequest,
        info: NativeSourceInfo,
    ): NativeCompressionPlan? {
        val (mode, targetShortSide, videoBitrate, audioBitrate, targetSizeMb) = when (params) {
            is MediaOperationParameters.Compress.Preset -> {
                val preset = params.preset
                listOf(0, preset.targetShortSidePx, preset.videoBitrateBps, preset.audioBitrateBps, 0)
            }
            is MediaOperationParameters.Compress.TargetSize -> {
                if (params.targetSizeMb <= 0) return null
                val plan = buildTargetSizePlan(params.targetSizeMb, info.durationMs)
                listOf(1, plan.targetShortSidePx, plan.videoBitrateBps, plan.audioBitrateBps, params.targetSizeMb)
            }
        }
        // This native path preserves source geometry. Reject requests that require a real
        // downscale instead of silently ignoring the requested resolution policy.
        val shortSide = info.shortSidePx ?: return null
        if (shortSide > targetShortSide) return null
        if (info.rotationDegrees !in setOf(0, 90, 180, 270)) return null
        return NativeCompressionPlan(
            mode = mode,
            targetShortSidePx = targetShortSide,
            videoBitrateBps = videoBitrate,
            audioBitrateBps = audioBitrate,
            targetSizeMb = targetSizeMb,
            sourceDurationMs = info.durationMs ?: request.source.durationMs ?: 0L,
            sourceSizeBytes = request.source.sizeBytes ?: 0L,
            rotationDegrees = info.rotationDegrees,
        )
    }

    private fun evaluateCompress(request: MediaWorkRequest): EngineCapability {
        val params = request.parameters as? MediaOperationParameters.Compress
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS,
                "COMPRESS params required",
            )
        // The NDK codec introspection APIs this path needs were added in API 28.
        // The app still supports API 24 for all other operations; this one fails closed.
        if (Build.VERSION.SDK_INT < 28) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.ENCODER_UNAVAILABLE,
                "Phase 5 native compression requires API 28 or later",
            )
        }
        if (params is MediaOperationParameters.Compress.TargetSize && params.targetSizeMb <= 0) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.INVALID_PARAMETERS,
                "targetSizeMb must be positive",
            )
        }
        val uri = runCatching { Uri.parse(request.source.uri) }.getOrNull()
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE,
                "invalid source uri",
            )
        val scheme = uri.scheme
        if (scheme != null && scheme != "file" && scheme != "content" && scheme != "android.resource") {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE,
                "unsupported uri scheme",
            )
        }
        val name = (request.source.displayName ?: request.source.uri).lowercase()
        if (!(name.endsWith(".mp4") || name.endsWith(".m4v") || name.contains("mp4"))) {
            return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_CONTAINER_UNSUPPORTED,
                "Phase 5 native compression supports MP4 (H.264/AAC) only",
            )
        }
        val info = readNativeSourceInfo(uri)
        val plan = compressionPlan(params, request, info)
            ?: return EngineCapability.unsupported(
                EngineCapabilityReasonCode.SOURCE_UNREADABLE,
                "dimensions/orientation unavailable or requested resolution requires scaling",
            )
        return EngineCapability.supported(
            "engine=rust_native",
            "operation=compress",
            "path=ndk_mediacodec",
            "container=mp4",
            "video=h264",
            "audio=aac",
            "mode=bitrate_only",
            "target_short_side=${plan.targetShortSidePx}",
            "video_bitrate_bps=${plan.videoBitrateBps}",
            "audio_bitrate_bps=${plan.audioBitrateBps}",
        )
    }

    private suspend fun executeCompress(
        request: MediaWorkRequest,
        events: MediaEngineEventSink,
    ): MediaEngineResult {
        val params = request.parameters as? MediaOperationParameters.Compress
            ?: throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "COMPRESS parameters required")
        if (Build.VERSION.SDK_INT < 28) {
            throw MediaProcessingException(
                MediaFailureCategory.CODEC_UNAVAILABLE,
                "Phase 5 native compression requires API 28 or later",
            )
        }
        val uri = runCatching { Uri.parse(request.source.uri) }.getOrNull()
            ?: throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "invalid source uri")
        val info = readNativeSourceInfo(uri)
        val plan = compressionPlan(params, request, info)
            ?: throw MediaProcessingException(
                MediaFailureCategory.SOURCE_UNSUPPORTED,
                "native compression cannot honor dimensions/orientation/resolution policy",
            )
        val staging = File(request.stagingDestination)
        staging.parentFile?.mkdirs()

        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING, null))
        val session = bridge.createSession()
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) { runCatching { bridge.cancel(session) } }
        }
        return try {
            coroutineContext.ensureActive()
            val outcome = if (uri.scheme == "file" || uri.scheme == null) {
                val path = uri.path ?: request.source.uri
                bridge.runCompress(
                    session = session,
                    input = path,
                    fd = -1,
                    staging = staging.absolutePath,
                    mode = plan.mode,
                    videoBitrateBps = plan.videoBitrateBps,
                    audioBitrateBps = plan.audioBitrateBps,
                    targetSizeMb = plan.targetSizeMb,
                    sourceDurationMs = plan.sourceDurationMs,
                    sourceSizeBytes = plan.sourceSizeBytes,
                    rotationDegrees = plan.rotationDegrees,
                )
            } else {
                AndroidContentSourceBridge(context.contentResolver, bridge).runCompress(
                    session = session,
                    source = uri,
                    staging = staging,
                    mode = plan.mode,
                    videoBitrateBps = plan.videoBitrateBps,
                    audioBitrateBps = plan.audioBitrateBps,
                    targetSizeMb = plan.targetSizeMb,
                    sourceDurationMs = plan.sourceDurationMs,
                    sourceSizeBytes = plan.sourceSizeBytes,
                    rotationDegrees = plan.rotationDegrees,
                )
            }
            coroutineContext.ensureActive()
            when (outcome) {
                is BridgeOutcome.CompressDone -> {
                    if (outcome.cancelled) throw CancellationException("Rust compression cancelled")
                    if (outcome.outputBytes <= 0L || !staging.exists()) {
                        throw MediaProcessingException(
                            MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                            "native engine produced no output",
                        )
                    }
                    events.emit(MediaEngineEvent.Progress(MediaEnginePhase.FINALIZING, 100))
                    MediaEngineResult(
                        engineId = id,
                        operation = request.operation,
                        stagingOutput = MediaStagingOutput(
                            path = staging.absolutePath,
                            sizeBytes = staging.length(),
                            durationMs = outcome.durationMs,
                        ),
                        processingPath = if (outcome.usedHardware) {
                            MediaProcessingPath.HARDWARE
                        } else {
                            MediaProcessingPath.SOFTWARE
                        },
                        codecInfo = MediaCodecInfo(
                            videoMimeType = "video/avc",
                            audioMimeType = "audio/mp4a-latm",
                            videoEncoderName = outcome.videoEncoderName,
                            audioEncoderName = outcome.audioEncoderName,
                        ),
                        sourceSizeBytes = request.source.sizeBytes ?: outcome.inputBytes.takeIf { it > 0 },
                        warnings = listOf(
                            "native_compress=ndk_mediacodec",
                            "geometry=source_preserved",
                            "codec_path=${if (outcome.usedHardware) "hardware" else "software_or_unknown"}",
                        ),
                    )
                }
                is BridgeOutcome.Mp3Done,
                is BridgeOutcome.TrimDone,
                is BridgeOutcome.OperationDone -> throw MediaProcessingException(
                    MediaFailureCategory.ENGINE_UNAVAILABLE,
                    "unexpected native result type",
                )
                is BridgeOutcome.OperationFailed -> throw MediaProcessingException(
                    mapError(outcome.errorCode),
                    outcome.message.ifBlank { "native compression failed" },
                )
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
            throw MediaProcessingException(MediaFailureCategory.UNKNOWN, t.message ?: "native compression failed", t)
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
        8 -> MediaFailureCategory.MUXER_FAILED
        9 -> MediaFailureCategory.UNKNOWN
        10 -> MediaFailureCategory.ENGINE_UNAVAILABLE
        11 -> MediaFailureCategory.ENGINE_UNAVAILABLE
        12 -> MediaFailureCategory.UNKNOWN
        13 -> MediaFailureCategory.CANCELLED
        else -> MediaFailureCategory.UNKNOWN
    }
}
