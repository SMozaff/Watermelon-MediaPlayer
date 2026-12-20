package com.watermelon.mediatools.engine

import com.watermelon.mediatools.diagnostics.DeviceCapabilityService
import kotlinx.coroutines.CancellationException

/** Why the selector did or did not pick an engine. Persisted as a stable string id. */
enum class EngineSelectionReason(val storageId: String) {
    /** AUTO selected the Android system engine (Phase 1 reason; no longer produced since Phase 6, retained for tolerant decoding of historical records). */
    DEFAULT_ANDROID("default_android"),

    /** The caller explicitly requested this engine and it is registered/compatible. */
    EXPLICIT_PREFERENCE("explicit_preference"),

    /** AUTO had exactly one registered candidate that could run the request (Phase 1 reason; no longer produced since Phase 6, retained for tolerant decoding). */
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

    /** Engine is present but disabled by owner-controlled experimental gate. */
    EXPERIMENTAL_ENGINE_DISABLED("experimental_engine_disabled"),

    /** Engine is temporarily degraded due to recent local failures. */
    ENGINE_TEMPORARILY_DEGRADED("engine_temporarily_degraded"),

    /** Engine cannot satisfy resource/capability constraints for this request. */
    RESOURCE_CONSTRAINT("resource_constraint"),

    /** Source/operation capability did not match this engine. */
    CAPABILITY_MISMATCH("capability_mismatch"),

    /** An alternate engine was selected after a controlled fallback. */
    FALLBACK_SELECTED("fallback_selected"),

    /** Auto selection preferred a stable compatible Android backend. */
    AUTO_PREFERRED_STABLE_ANDROID("auto_preferred_stable_android"),

    /** Auto selection chose Rust because policy/compatibility allowed it. */
    AUTO_SELECTED_RUST("auto_selected_rust"),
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
 * Deterministic capability-aware selector.
 *
 * Policy:
 * 1. Invalid request is rejected before any engine is asked (`REQUEST_INVALID`).
 * 2. Explicit preference consults that engine. Missing registration / ineligibility yields a
 *    structured unavailability; it never silently falls back to another backend.
 * 3. AUTO evaluates compatible eligible engines. Android System remains preferred whenever
 *    compatible (production stability policy). Rust automatic routing is only considered when
 *    Android is not compatible and Rust is experimentally authorized/eligible.
 * 4. UNKNOWN capability may allow an attempt only when no better supported candidate exists.
 */
class MediaEngineSelector(
    private val registry: MediaEngineRegistry,
    private val availabilityProvider: EngineAvailabilityProvider? = null,
    private val capabilityService: DeviceCapabilityService? = null,
    private val healthStore: EngineHealthStore? = null,
) {

    suspend fun select(
        request: MediaWorkRequest,
        preference: MediaEnginePreference = MediaEnginePreference.AUTO,
    ): MediaEngineSelection {
        return select(request, preference, EngineRoutingPolicy.ProductionDefault)
    }

    suspend fun select(
        request: MediaWorkRequest,
        preference: MediaEnginePreference,
        policy: EngineRoutingPolicy,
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
            return selectExplicit(engine, request, policy)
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

        return selectAuto(registry.engines, request, policy)
    }

    private suspend fun selectExplicit(
        engine: MediaEngine,
        request: MediaWorkRequest,
        policy: EngineRoutingPolicy,
    ): MediaEngineSelection {
        val availability = availabilityProvider?.availability(engine.id)
        if (availability != null && availability.availability != MediaEngineAvailability.AVAILABLE) {
            val reason = when (availability.availability) {
                MediaEngineAvailability.DISABLED -> EngineSelectionReason.EXPERIMENTAL_ENGINE_DISABLED
                MediaEngineAvailability.TEMPORARILY_DEGRADED -> EngineSelectionReason.ENGINE_TEMPORARILY_DEGRADED
                MediaEngineAvailability.NATIVE_LIBRARY_UNAVAILABLE,
                MediaEngineAvailability.ABI_INCOMPATIBLE,
                MediaEngineAvailability.UNSUPPORTED,
                MediaEngineAvailability.OPERATION_UNSUPPORTED,
                MediaEngineAvailability.UNAVAILABLE -> EngineSelectionReason.NO_COMPATIBLE_ENGINE
                else -> EngineSelectionReason.NO_COMPATIBLE_ENGINE
            }
            return MediaEngineSelection.Unavailable(
                reason = reason,
                message = availability.reason ?: "The ${engine.id.storageId} engine is not available",
                capability = EngineCapability.unsupported(
                    EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED,
                    availability.reason ?: availability.availability.name,
                ),
            )
        }
        // Defense in depth: explicit Rust must not bypass the experimental gate (Phase 6
        // policy). Production also enforces this via EngineAvailabilityProvider reporting
        // DISABLED, but the selector must not rely on a provider being present.
        if (engine.id == MediaEngineId.RUST_NATIVE && !policy.rustExperimentalEnabled) {
            return MediaEngineSelection.Unavailable(
                reason = EngineSelectionReason.EXPERIMENTAL_ENGINE_DISABLED,
                message = "The rust_native engine is disabled by the experimental gate",
                capability = EngineCapability.unsupported(
                    EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED,
                    "experimental_gate_disabled",
                ),
            )
        }
        if (healthStore?.isDegraded(engine.id, request.operation) == true) {
            return MediaEngineSelection.Unavailable(
                reason = EngineSelectionReason.ENGINE_TEMPORARILY_DEGRADED,
                message = "The ${engine.id.storageId} engine is temporarily degraded for this operation",
                capability = EngineCapability.unsupported(EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED, "temporarily_degraded"),
            )
        }
        val capability = evaluate(engine, request)
        return when (capability.status) {
            EngineCapabilityStatus.SUPPORTED, EngineCapabilityStatus.UNKNOWN -> MediaEngineSelection.Selected(
                engine = engine,
                reason = if (capability.isUnknown) EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED else EngineSelectionReason.EXPLICIT_PREFERENCE,
                capability = capability,
            )
            EngineCapabilityStatus.UNSUPPORTED -> MediaEngineSelection.Unavailable(
                reason = EngineSelectionReason.NO_COMPATIBLE_ENGINE,
                message = capability.reasons.firstOrNull()?.detail ?: "The requested engine cannot process this request",
                capability = capability,
                rejected = listOf(RejectedEngineCandidate(engine.id, capability.reasons.joinToString { it.code.name }, capability)),
            )
        }
    }

    private suspend fun selectAuto(
        candidates: List<MediaEngine>,
        request: MediaWorkRequest,
        policy: EngineRoutingPolicy,
    ): MediaEngineSelection {
        val rejected = mutableListOf<RejectedEngineCandidate>()
        val supported = mutableListOf<Pair<MediaEngine, EngineCapability>>()
        val unknown = mutableListOf<Pair<MediaEngine, EngineCapability>>()

        for (engine in candidates) {
            val availability = availabilityProvider?.availability(engine.id)
            if (availability != null && availability.availability != MediaEngineAvailability.AVAILABLE) {
                rejected += RejectedEngineCandidate(engine.id, "availability=${availability.availability.name}:${availability.reason ?: ""}")
                continue
            }
            if (engine.availability != MediaEngineAvailability.AVAILABLE) {
                rejected += RejectedEngineCandidate(engine.id, "availability=${engine.availability.name}")
                continue
            }
            if (engine.id == MediaEngineId.RUST_NATIVE && !policy.rustExperimentalEnabled) {
                rejected += RejectedEngineCandidate(engine.id, "experimental_gate_disabled")
                continue
            }
            if (healthStore?.isDegraded(engine.id, request.operation) == true) {
                rejected += RejectedEngineCandidate(engine.id, "temporarily_degraded")
                continue
            }

            val capability = evaluate(engine, request)
            when (capability.status) {
                EngineCapabilityStatus.SUPPORTED -> supported += engine to capability
                EngineCapabilityStatus.UNKNOWN -> unknown += engine to capability
                EngineCapabilityStatus.UNSUPPORTED -> rejected += RejectedEngineCandidate(
                    engine.id,
                    capability.reasons.joinToString { it.code.name }.ifBlank { "unsupported" },
                    capability,
                )
            }
        }

        // Stability policy: prefer Android whenever compatible.
        val androidSupported = supported.firstOrNull { it.first.id == MediaEngineId.ANDROID_SYSTEM }
        if (androidSupported != null) {
            return MediaEngineSelection.Selected(
                engine = androidSupported.first,
                reason = EngineSelectionReason.AUTO_PREFERRED_STABLE_ANDROID,
                capability = androidSupported.second,
                rejected = rejected.toList(),
            )
        }

        // If Android is unknown but Rust is not clearly better/supported, keep Android attempt.
        val androidUnknown = unknown.firstOrNull { it.first.id == MediaEngineId.ANDROID_SYSTEM }
        val rustSupported = supported.firstOrNull { it.first.id == MediaEngineId.RUST_NATIVE }
        if (androidUnknown != null && rustSupported == null) {
            return MediaEngineSelection.Selected(
                engine = androidUnknown.first,
                reason = EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED,
                capability = androidUnknown.second,
                rejected = rejected.toList(),
            )
        }

        // Android not compatible/known-safe: allow Rust only when supported and authorized.
        if (rustSupported != null) {
            val resourceReasons = capabilityService?.evaluateRequestConstraints(request).orEmpty()
            val severe = resourceReasons.contains("thermal_severe")
            if (severe) {
                rejected += RejectedEngineCandidate(rustSupported.first.id, "resource_constraint=${resourceReasons.joinToString(",")}")
            } else {
                return MediaEngineSelection.Selected(
                    engine = rustSupported.first,
                    reason = EngineSelectionReason.AUTO_SELECTED_RUST,
                    capability = rustSupported.second,
                    rejected = rejected.toList(),
                )
            }
        }

        val rustUnknown = unknown.firstOrNull { it.first.id == MediaEngineId.RUST_NATIVE }
        if (rustUnknown != null && androidUnknown == null) {
            return MediaEngineSelection.Selected(
                engine = rustUnknown.first,
                reason = EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED,
                capability = rustUnknown.second,
                rejected = rejected.toList(),
            )
        }

        // Fallback to any other supported/unknown candidate deterministically.
        val anySupported = supported.firstOrNull()
        if (anySupported != null) {
            return MediaEngineSelection.Selected(
                engine = anySupported.first,
                reason = when {
                    policy.globalPreference.preferredEngine == null -> EngineSelectionReason.COMPATIBILITY_MATCH
                    else -> EngineSelectionReason.COMPATIBILITY_MATCH
                },
                capability = anySupported.second,
                rejected = rejected.toList(),
            )
        }
        val anyUnknown = unknown.firstOrNull()
        if (anyUnknown != null) {
            return MediaEngineSelection.Selected(
                engine = anyUnknown.first,
                reason = EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED,
                capability = anyUnknown.second,
                rejected = rejected.toList(),
            )
        }

        return MediaEngineSelection.Unavailable(
            reason = EngineSelectionReason.NO_COMPATIBLE_ENGINE,
            message = "No registered media engine can process this request",
            capability = rejected.lastOrNull()?.capability,
            rejected = rejected.toList(),
        )
    }

    private suspend fun evaluate(engine: MediaEngine, request: MediaWorkRequest): EngineCapability {
        return try {
            engine.evaluate(request)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            EngineCapability.unknown(failure.message)
        }
    }
}
