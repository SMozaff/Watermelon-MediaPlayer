package com.watermelon.mediatools.engine

/**
 * Stable identity of a media-processing backend.
 *
 * Persisted as [storageId], never as the enum ordinal: job history written by an older build
 * must keep loading after new backends are appended. Unknown stored identifiers decode to
 * `null` at the persistence boundary instead of crashing (see `MediaJobHistoryEntry`).
 *
 * [RUST_NATIVE] is a reserved identity in Phase 1. It has no production implementation and
 * must not be presented as a working backend.
 */
enum class MediaEngineId(val storageId: String) {
    ANDROID_SYSTEM("android_system"),
    RUST_NATIVE("rust_native"),
    ;

    companion object {
        /** Tolerant lookup used for durable records; never throws. */
        fun fromStorageId(value: String?): MediaEngineId? {
            val stored = value?.trim().orEmpty()
            if (stored.isEmpty()) return null
            return entries.firstOrNull { it.storageId == stored || it.name == stored }
        }
    }
}

/**
 * User/application preference for an engine. Phase 1 exposes no production UI control for
 * this; the default [AUTO] preserves the historical Android behavior because the Android
 * engine is the only registered production engine.
 */
enum class MediaEnginePreference(val storageId: String, val preferredEngine: MediaEngineId?) {
    AUTO("auto", null),
    ANDROID("android", MediaEngineId.ANDROID_SYSTEM),
    RUST("rust", MediaEngineId.RUST_NATIVE),
    ;

    companion object {
        /** Tolerant lookup: an unknown or absent stored value falls back to [AUTO]. */
        fun fromStorageId(value: String?): MediaEnginePreference {
            val stored = value?.trim().orEmpty()
            return entries.firstOrNull { it.storageId == stored || it.name == stored } ?: AUTO
        }
    }
}

/**
 * Installation/registration state of an engine, deliberately separate from operation
 * compatibility ([EngineCapability]). A registered engine may still be unable to process a
 * particular source.
 */
enum class MediaEngineAvailability {
    AVAILABLE,
    UNAVAILABLE,
    DISABLED,
    UNSUPPORTED,
    UNKNOWN,
    NATIVE_LIBRARY_UNAVAILABLE,
    ABI_INCOMPATIBLE,
    TEMPORARILY_DEGRADED,
    OPERATION_UNSUPPORTED,
}

/** Phase of a normalized engine progress event. */
enum class MediaEnginePhase {
    PREPARING,
    PROCESSING,
    FINALIZING,
}

/**
 * Normalized engine event. Only progress is emitted today; the sealed hierarchy leaves room
 * for later backend-neutral signals without changing [MediaEngineEventSink].
 *
 * [Progress.percent] is null when the engine genuinely cannot estimate progress; callers must
 * render that as indeterminate rather than inventing a percentage.
 */
sealed interface MediaEngineEvent {
    data class Progress(
        val phase: MediaEnginePhase,
        val percent: Int? = null,
    ) : MediaEngineEvent
}

/** Receives engine events for one execution. Implementations must not throw. */
fun interface MediaEngineEventSink {
    fun emit(event: MediaEngineEvent)
}

/** Sink used by tests and callers that do not care about progress. */
val NoOpMediaEngineEventSink = MediaEngineEventSink { }

enum class EngineCapabilityStatus {
    SUPPORTED,
    UNSUPPORTED,
    UNKNOWN,
}

enum class EngineCapabilityReasonCode {
    ENGINE_NOT_REGISTERED,
    OPERATION_NOT_SUPPORTED,
    SOURCE_NOT_FOUND,
    SOURCE_UNREADABLE,
    SOURCE_CONTAINER_UNSUPPORTED,
    SOURCE_CODEC_UNSUPPORTED,
    NO_AUDIO_TRACK,
    AUDIO_LAYOUT_UNSUPPORTED,
    ENCODER_UNAVAILABLE,
    INVALID_PARAMETERS,
    CAPABILITY_UNKNOWN,
}

data class EngineCapabilityReason(
    val code: EngineCapabilityReasonCode,
    val detail: String? = null,
)

/**
 * Answer to "can this engine attempt this operation on this source with these parameters?".
 *
 * [facts] carries short, non-sensitive evidence strings that were actually observed (for
 * example "container=video/mp4" or "audio-channels=6"). It deliberately does not claim that
 * advertised codec support guarantees successful processing.
 */
data class EngineCapability(
    val status: EngineCapabilityStatus,
    val reasons: List<EngineCapabilityReason> = emptyList(),
    val facts: List<String> = emptyList(),
) {
    val isSupported: Boolean get() = status == EngineCapabilityStatus.SUPPORTED
    val isUnknown: Boolean get() = status == EngineCapabilityStatus.UNKNOWN

    companion object {
        fun supported(vararg facts: String): EngineCapability =
            EngineCapability(EngineCapabilityStatus.SUPPORTED, facts = facts.toList())

        fun unsupported(
            code: EngineCapabilityReasonCode,
            detail: String? = null,
        ): EngineCapability = EngineCapability(
            EngineCapabilityStatus.UNSUPPORTED,
            reasons = listOf(EngineCapabilityReason(code, detail)),
        )

        fun unknown(
            detail: String? = null,
            vararg facts: String,
        ): EngineCapability = EngineCapability(
            EngineCapabilityStatus.UNKNOWN,
            reasons = listOf(EngineCapabilityReason(EngineCapabilityReasonCode.CAPABILITY_UNKNOWN, detail)),
            facts = facts.toList(),
        )
    }
}

/**
 * Deep, backend-independent media-processing seam.
 *
 * Ownership:
 * - the caller (job manager) owns the job lifecycle, staging allocation, output validation
 *   and publication;
 * - [execute] owns only the processing pipeline for one request, from validated parameters
 *   to a complete file at [MediaWorkRequest.stagingDestination];
 * - cancellation is cooperative: [execute] is a suspending function and must release native
 *   and platform resources before letting [kotlinx.coroutines.CancellationException] escape;
 * - an engine never publishes to MediaStore, never touches the original source and never
 *   writes final output outside the supplied staging destination;
 * - an engine reports processing completion only. Application-level completion exists solely
 *   in the job manager after validation and publication.
 *
 * Implementations must honor the invariant that [execute] produces exactly one of:
 * a [MediaEngineResult] with a non-empty staging file, a [MediaProcessingException], or a
 * [kotlinx.coroutines.CancellationException]. Late backend callbacks that arrive after
 * cancellation must be ignored by the adapter.
 */
interface MediaEngine {
    val id: MediaEngineId

    /** Registration/installation state. Defaults to available for a constructed engine. */
    val availability: MediaEngineAvailability get() = MediaEngineAvailability.AVAILABLE

    /**
     * Cheap, side-effect-free compatibility check. Must not decode the full source, modify
     * it, publish output, start encoders or retain open descriptors.
     */
    suspend fun evaluate(request: MediaWorkRequest): EngineCapability

    /**
     * Runs the operation and returns processing metadata for the staging file. Throws a
     * [MediaProcessingException] on failure and propagates [kotlinx.coroutines.CancellationException].
     */
    suspend fun execute(
        request: MediaWorkRequest,
        events: MediaEngineEventSink,
    ): MediaEngineResult
}
