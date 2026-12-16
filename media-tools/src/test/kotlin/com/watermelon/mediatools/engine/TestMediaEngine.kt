package com.watermelon.mediatools.engine

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/**
 * Deterministic, test-only [MediaEngine].
 *
 * It proves the engine seam without Media3, MediaCodec or real media I/O, so routing,
 * lifecycle and cancellation tests stay fast and reproducible. It is deliberately not part of
 * the release source set: production must only ever register [AndroidMediaEngine].
 */
class TestMediaEngine(
    override val id: MediaEngineId,
    private val declaredCapability: EngineCapability = EngineCapability.supported(),
    private val declaredAvailability: MediaEngineAvailability = MediaEngineAvailability.AVAILABLE,
    private val executeBlock: suspend (MediaWorkRequest, MediaEngineEventSink) -> MediaEngineResult,
) : MediaEngine {

    val evaluated = CopyOnWriteArrayList<MediaWorkRequest>()
    val executed = CopyOnWriteArrayList<MediaWorkRequest>()

    /** True once the engine observed coroutine cancellation escaping [execute]. */
    val cancellationObserved = AtomicBoolean(false)

    override val availability: MediaEngineAvailability get() = declaredAvailability

    override suspend fun evaluate(request: MediaWorkRequest): EngineCapability {
        evaluated += request
        return declaredCapability
    }

    override suspend fun execute(
        request: MediaWorkRequest,
        events: MediaEngineEventSink,
    ): MediaEngineResult {
        executed += request
        return try {
            executeBlock(request, events)
        } catch (cancellation: CancellationException) {
            cancellationObserved.set(true)
            throw cancellation
        }
    }
}

/**
 * Writes a staging file for [request] exactly as an engine is allowed to (inside the supplied
 * destination only) and returns a result pointing at it.
 */
fun MediaWorkRequest.completeStaging(
    engineId: MediaEngineId,
    bytes: Int = 32,
    processingPath: MediaProcessingPath = MediaProcessingPath.UNKNOWN,
    codecInfo: MediaCodecInfo = MediaCodecInfo.Unknown,
    sourceSizeBytes: Long? = null,
): MediaEngineResult {
    val file = File(stagingDestination)
    file.parentFile?.mkdirs()
    file.writeBytes(ByteArray(bytes) { index -> (index % 251).toByte() })
    return MediaEngineResult(
        engineId = engineId,
        operation = operation,
        stagingOutput = MediaStagingOutput(path = file.absolutePath, sizeBytes = file.length()),
        processingPath = processingPath,
        codecInfo = codecInfo,
        sourceSizeBytes = sourceSizeBytes,
    )
}
