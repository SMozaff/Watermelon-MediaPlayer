package com.watermelon.mediatools.engine

import kotlinx.coroutines.CancellationException

/** Why the selector did or did not pick an engine. Persisted as a stable string id. */
enum class EngineSelectionReason(val storageId: String) {
    /** AUTO selected the Android system engine (historical production default). */
    DEFAULT_ANDROID("default_android"),

    /** The caller explicitly requested this engine and it is registered/compatible. */
    EXPLICIT_PREFERENCE("explicit_preference"),

    /** AUTO had exactly one registered candidate that could run the request. */
    ONLY_AVAILABLE_ENGINE("only_available_engine"),

    /** Another registered candidate matched the operation/source. */
    COMPATIBILITY_MATCH("compatibility_match"),

    /** The engine accepted the request with incomplete capability information. */
    CAPABILITY_UNKNOWN_ACCEPTED("capability_unknown_accepted"),

    /** The requested engine identity has no registered implementation. */
    ENGINE_NOT_REGISTERED("engine_not_registered"),

    /** No registered engine reported itself compatible. */
    NO_COMPATIBLE_ENGINE("no_compatible_engine"),

    /** The request failed validation before any engine was considered. */
    REQUEST_INVALID("request_invalid"),
    ;

    companion object {
        /** Tolerant lookup for durable records; unknown values decode to null. */
        fun fromStorageId(value: String?): EngineSelectionReason? {
            val stored = value?.trim().orEmpty()
            if (stored.isEmpty()) return null
            return entries.firstOrNull { it.storageId == stored || it.name == stored }
        }
    }
}

/** A candidate that was considered but not selected, with structured evidence. */
data class RejectedEngineCandidate(
    val engineId: MediaEngineId,
    val reason: String,
    val capability: EngineCapability? = null,
)

sealed interface MediaEngineSelection {

    data class Selected(
        val engine: MediaEngine,
        val reason: EngineSelectionReason,
        val capability: EngineCapability,
        val rejected: List<RejectedEngineCandidate> = emptyList(),
    ) : MediaEngineSelection

    data class Unavailable(
        val reason: EngineSelectionReason,
        val message: String,
        val capability: EngineCapability?,
        val rejected: List<RejectedEngineCandidate> = emptyList(),
    ) : MediaEngineSelection
}

/**
 * Deterministic Phase 1 selector. It establishes the routing seam; it deliberately does not
 * implement adaptive intelligence, performance scoring, thermal policy or learned failure
 * routing (Phase 6).
 *
 * Policy:
 * 1. An invalid request is rejected before any engine is asked (`REQUEST_INVALID`).
 * 2. An explicit preference only consults that engine. A missing registration yields
 *    `ENGINE_NOT_REGISTERED`; it never silently falls back to another backend.
 * 3. `AUTO` walks the registry in construction order. `SUPPORTED` and `UNKNOWN` capability
 *    both allow an attempt (unknown capability is not equivalent to unsupported, which
 *    preserves the historical Android behavior when metadata is incomplete); `UNSUPPORTED`
 *    is rejected with its structured reasons.
 * 4. The winning reason is recorded so job history can explain the effective engine.
 */
class MediaEngineSelector(private val registry: MediaEngineRegistry) {

    suspend fun select(
        request: MediaWorkRequest,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
    ): MediaEngineSelection {
        val validation = request.validate()
        if (validation is MediaRequestValidation.Invalid) {
            return MediaEngineSelection.Unavailable(
                reason = EngineSelectionReason.REQUEST_INVALID,
                message = validation.reason,
                capability = null,
            )
        }

        val explicitEngineId = preference.preferredEngine
        if (explicitEngineId != null) {
            val engine = registry.engine(explicitEngineId)
                ?: return MediaEngineSelection.Unavailable(
                    reason = EngineSelectionReason.ENGINE_NOT_REGISTERED,
                    message = "The ${explicitEngineId.storageId} engine is not registered on this device",
                    capability = EngineCapability.unsupported(
                        EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED,
                        explicitEngineId.storageId,
                    ),
                )
            return selectFrom(listOf(engine), request, preference)
        }

        if (registry.isEmpty) {
            return MediaEngineSelection.Unavailable(
                reason = EngineSelectionReason.NO_COMPATIBLE_ENGINE,
                message = "No media engines are registered",
                capability = EngineCapability.unsupported(
                    EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED,
                    "registry-empty",
                ),
            )
        }

        return selectFrom(registry.engines, request, preference)
    }

    private suspend fun selectFrom(
        candidates: List<MediaEngine>,
        request: MediaWorkRequest,
        preference: MediaEnginePreference,
    ): MediaEngineSelection {
        val rejected = mutableListOf<RejectedEngineCandidate>()

        for (engine in candidates) {
            if (engine.availability != MediaEngineAvailability.AVAILABLE) {
                rejected += RejectedEngineCandidate(
                    engineId = engine.id,
                    reason = "availability=${engine.availability.name}",
                )
                continue
            }

            val capability = try {
                engine.evaluate(request)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // A capability probe that cannot answer is UNKNOWN, not UNSUPPORTED: the
                // engine may still be able to attempt the operation.
                EngineCapability.unknown(failure.message)
            }

            when (capability.status) {
                EngineCapabilityStatus.SUPPORTED,
                EngineCapabilityStatus.UNKNOWN -> {
                    val reason = selectionReason(
                        preference = preference,
                        engine = engine,
                        capability = capability,
                        candidateCount = candidates.size,
                    )
                    return MediaEngineSelection.Selected(
                        engine = engine,
                        reason = reason,
                        capability = capability,
                        rejected = rejected.toList(),
                    )
                }

                EngineCapabilityStatus.UNSUPPORTED -> {
                    rejected += RejectedEngineCandidate(
                        engineId = engine.id,
                        reason = capability.reasons.joinToString { it.code.name },
                        capability = capability,
                    )
                }
            }
        }

        return MediaEngineSelection.Unavailable(
            reason = EngineSelectionReason.NO_COMPATIBLE_ENGINE,
            message = "No registered media engine can process this request",
            capability = rejected.firstOrNull()?.capability,
            rejected = rejected.toList(),
        )
    }

    private fun selectionReason(
        preference: MediaEnginePreference,
        engine: MediaEngine,
        capability: EngineCapability,
        candidateCount: Int,
    ): EngineSelectionReason = when {
        preference.preferredEngine != null -> EngineSelectionReason.EXPLICIT_PREFERENCE
        capability.isUnknown -> EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED
        engine.id == MediaEngineId.ANDROID_SYSTEM -> EngineSelectionReason.DEFAULT_ANDROID
        candidateCount == 1 -> EngineSelectionReason.ONLY_AVAILABLE_ENGINE
        else -> EngineSelectionReason.COMPATIBILITY_MATCH
    }
}
