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
 * Phase 3 Rust-native MP3 extraction engine.
 *
 * Real processing path: Kotlin opens the source via ContentResolver and transfers a duplicated
 * descriptor to Rust. Rust demuxes/decodes audio (Symphonia), converts/resamples as needed to
 * PCM16 mono/stereo, encodes MP3 (vendored Shine), and writes only to the manager-owned staging
 * path. No MediaStore publication, no source mutation.
 *
 * Scope: MP3 extraction only. Trim/compress remain Android-engine responsibilities.
 */
class RustMediaEngine @JvmOverloads constructor(
    private val context: Context,
    private val bridge: RustNativeBridge = RustNativeBridge(JnaRustNativeBridge()),
) : MediaEngine {

    override val id: MediaEngineId = MediaEngineId.RUST_NATIVE

    // Availability is reported as AVAILABLE; selection is still gated by registry composition
    // and explicit/Auto policy (Phase 3 keeps this engine out of default production registration).
    override val availability: MediaEngineAvailability = MediaEngineAvailability.AVAILABLE

    override suspend fun evaluate(request: MediaWorkRequest): EngineCapability {
        if (request.operation != MediaOperation.EXTRACT_MP3) {
            return EngineCapability.unsupported(
                EngineCapabilityReason(EngineCapabilityReasonCode.OPERATION_NOT_SUPPORTED, request.operation.name),
            )
        }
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
            facts = mapOf(
                "engine" to "rust_native",
                "format" to "mp3",
                "encoder" to "shine-vendored",
            ),
        )
    }

    override suspend fun execute(request: MediaWorkRequest, events: MediaEngineEventSink): MediaEngineResult = withContext(Dispatchers.IO) {
        if (request.operation != MediaOperation.EXTRACT_MP3) {
            throw MediaEngineException(request.operation.toFailureUnsupported(), "Rust engine supports MP3 extraction only")
        }
        val params = request.parameters as? MediaOperationParameters.ExtractMp3
            ?: throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "EXTRACT_MP3 parameters required")
        if (params.bitrateKbps !in 32..320) {
            throw MediaProcessingException(MediaFailureCategory.INVALID_REQUEST, "bitrate must be 32..320 kbps")
        }
        val sourceUri = Uri.parse(request.source.uri)
        val staging = File(request.stagingDestination)
        staging.parentFile?.mkdirs()
        if (staging.exists()) {
            // Manager owns staging lifecycle; do not remove arbitrary paths outside manager flow.
            // Overwrite by truncation happens in Rust only after alias validation.
        }

        events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PREPARING, null))
        val session = bridge.createSession()
        // If the manager cancels the coroutine while the native call is blocking, propagate
        // cancellation to the native session so Rust can stop at the next checkpoint.
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { bridge.cancel(session) }
            }
        }
        try {
            coroutineContext.ensureActive()
            val outcome = if (sourceUri.scheme == "file" || sourceUri.scheme == null) {
                val path = sourceUri.path ?: request.source.uri
                bridge.runMp3Extract(session = session, input = path, fd = -1, staging = staging.absolutePath, bitrateKbps = params.bitrateKbps)
            } else {
                AndroidContentSourceBridge(context.contentResolver, bridge).runMp3(
                    session = session,
                    source = sourceUri,
                    staging = staging,
                    bitrateKbps = params.bitrateKbps,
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
                        stagingOutput = MediaStagingOutput(
                            path = staging.absolutePath,
                            sizeBytes = staging.length(),
                            durationMs = outcome.durationMs,
                        ),
                        processingPath = MediaProcessingPath.SOFTWARE,
                        codecInfo = MediaCodecInfo(
                            audioMimeType = "audio/mpeg",
                            audioEncoderName = "shine-vendored-lgpl2.1-or-later",
                            audioDecoderName = "symphonia",
                        ),
                        sourceSizeBytes = request.source.sizeBytes ?: outcome.inputBytes.takeIf { it > 0 },
                        warnings = emptyList(),
                    )
                }
                is BridgeOutcome.OperationDone -> {
                    throw MediaProcessingException(MediaFailureCategory.ENGINE_UNAVAILABLE, "unexpected native result type")
                }
                is BridgeOutcome.OperationFailed -> {
                    throw MediaProcessingException(mapError(outcome.errorCode), outcome.message.ifBlank { "native mp3 extraction failed" })
                }
            }
        } catch (ce: CancellationException) {
            runCatching { bridge.cancel(session) }
            // Manager owns staging lifecycle; best-effort cleanup only for this engine-owned temp on cancel.
            runCatching { if (staging.exists()) staging.delete() }
            throw ce
        } catch (e: MediaProcessingException) {
            // Manager owns staging lifecycle; remove incomplete staging on engine failure.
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

    private fun MediaOperation.toFailureUnsupported(): MediaFailureCategory = when (this) {
        MediaOperation.EXTRACT_MP3 -> MediaFailureCategory.UNSUPPORTED_OUTPUT_FORMAT
        MediaOperation.TRIM, MediaOperation.COMPRESS -> MediaFailureCategory.INVALID_REQUEST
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
