package com.watermelon.mediatools.engine

import kotlinx.serialization.Serializable

/**
 * Backend-independent media failure taxonomy (Phase 0 vocabulary, extended in Phase 1).
 *
 * Serialized by name inside durable job history, so entries may be appended but existing
 * names must never be renamed or removed: historical records must keep decoding. New
 * backend-specific detail belongs in the failure message, not in a new category unless the
 * category is meaningful across engines.
 */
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

    // Phase 1 additions. Kept separate from the Phase 0 names above so historical records
    // keep their original meaning.
    /** The request itself is malformed (bad range, bad bitrate, wrong parameters for operation). */
    INVALID_REQUEST,
    /** No registered/available engine can execute the request. */
    ENGINE_UNAVAILABLE,
    /** The source's audio format is readable but cannot be converted to the requested output. */
    UNSUPPORTED_AUDIO_FORMAT,
}

/**
 * Structured processing failure. Engines and the job manager throw this instead of generic
 * exceptions so a terminal job keeps its category.
 *
 * Cancellation is deliberately NOT represented here: it must propagate as
 * [kotlinx.coroutines.CancellationException] so structured concurrency is not swallowed.
 */
open class MediaProcessingException(
    val category: MediaFailureCategory,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/** Thrown by a [MediaEngine] when it cannot honor a request for an engine-specific reason. */
class MediaEngineException(
    category: MediaFailureCategory,
    message: String,
    cause: Throwable? = null,
) : MediaProcessingException(category, message, cause)
