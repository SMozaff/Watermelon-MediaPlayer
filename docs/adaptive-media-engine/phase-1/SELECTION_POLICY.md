# Phase 1 — Selection Policy

Source: `media-tools/src/main/kotlin/com/watermelon/mediatools/engine/MediaEngineSelector.kt`

Phase 1 routing is deliberately deterministic. It creates the seam adaptive routing (Phase 6) will extend; it does **not** implement health scoring, learned failures, thermal policy, benchmark-driven choice or cross-engine retry.

## Inputs

- a validated `MediaWorkRequest`;
- a `MediaEnginePreference` (production always passes `AUTO`);
- the immutable `MediaEngineRegistry` in construction order.

## Outcome

```kotlin
sealed interface MediaEngineSelection {
    data class Selected(
        val engine: MediaEngine,
        val reason: EngineSelectionReason,
        val capability: EngineCapability,
        val rejected: List<RejectedEngineCandidate>,
    ) : MediaEngineSelection

    data class Unavailable(
        val reason: EngineSelectionReason,
        val message: String,
        val capability: EngineCapability?,
        val rejected: List<RejectedEngineCandidate>,
    ) : MediaEngineSelection
}
```

`EngineSelectionReason` is persisted as a stable string: `default_android`, `explicit_preference`, `only_available_engine`, `compatibility_match`, `capability_unknown_accepted`, `engine_not_registered`, `no_compatible_engine`, `request_invalid`.

## Decision order

1. **Validate.** An invalid request returns `Unavailable(REQUEST_INVALID)`. No engine is constructed, consulted or executed.
2. **Explicit preference.** Only the requested engine is consulted. If its identity is not registered the result is `Unavailable(ENGINE_NOT_REGISTERED)` with `EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED`; it never falls back to another backend. If the engine is registered but rejects the request, the result is `Unavailable(NO_COMPATIBLE_ENGINE)`.
3. **Empty registry.** `Unavailable(NO_COMPATIBLE_ENGINE)` with an `ENGINE_NOT_REGISTERED` reason (`registry-empty`). The job manager maps this to `ENGINE_UNAVAILABLE`, never a crash.
4. **AUTO walk.** Candidates are visited in registry order:
   - `availability != AVAILABLE` → rejected with `availability=<state>`, next candidate;
   - `evaluate` throws a non-cancellation exception → treated as `UNKNOWN` (an unanswerable probe is not a rejection);
   - `UNSUPPORTED` → rejected with its reason codes and capability evidence, next candidate;
   - `SUPPORTED` or `UNKNOWN` → selected immediately, with all earlier rejections attached.
5. If the walk ends without a selection → `Unavailable(NO_COMPATIBLE_ENGINE)` carrying the first rejection's capability.

`CancellationException` from `evaluate` is always rethrown; a cancelled job is not a routing failure.

## Reason attribution (winner)

| Condition | Reason |
| --- | --- |
| explicit preference | `EXPLICIT_PREFERENCE` |
| AUTO, capability `UNKNOWN` | `CAPABILITY_UNKNOWN_ACCEPTED` |
| AUTO, winner is `ANDROID_SYSTEM` | `DEFAULT_ANDROID` |
| AUTO, exactly one candidate | `ONLY_AVAILABLE_ENGINE` |
| AUTO, any other compatible candidate | `COMPATIBILITY_MATCH` |

`DEFAULT_ANDROID` is checked before single-candidate because the Android engine is the historical default; with a single registered Android engine the recorded reason is `default_android`.

> **Superseded by Phase 6 (2026-12-18, merged in PR #125):** the current selector records `AUTO_PREFERRED_STABLE_ANDROID` for AUTO + Android-wins instead of `DEFAULT_ANDROID`, rejects Rust with `NO_COMPATIBLE_ENGINE` / `experimental_gate_disabled` when `EngineRoutingPolicy.rustExperimentalEnabled` is false (the production default), records `AUTO_SELECTED_RUST` when Rust is authorized and chosen, and no longer produces `ONLY_AVAILABLE_ENGINE`. The Phase 1 values remain valid for tolerant decoding of historical records. See [phase-6/ENGINE_SELECTION_POLICY.md](../phase-6/ENGINE_SELECTION_POLICY.md).

## Consequences the tests pin

| Scenario | Result |
| --- | --- |
| Invalid request | `REQUEST_INVALID`; no `evaluate`/`execute` calls |
| AUTO with Android first | Android wins; later engines are not evaluated |
| AUTO with only a Rust engine registered (test-only) | `ONLY_AVAILABLE_ENGINE` |
| AUTO, Android probe `UNKNOWN` | Selected with `CAPABILITY_UNKNOWN_ACCEPTED` |
| AUTO, Rust `UNSUPPORTED` then Android `SUPPORTED` | Android selected; Rust rejection recorded |
| AUTO, single `UNSUPPORTED` engine | `NO_COMPATIBLE_ENGINE`, rejection evidence retained |
| Explicit `RUST`, unregistered | `ENGINE_NOT_REGISTERED`; Android untouched |
| Explicit engine `UNSUPPORTED` | `NO_COMPATIBLE_ENGINE`; no silent substitution |
| Registry empty | `NO_COMPATIBLE_ENGINE` |
| `availability != AVAILABLE` | Candidate skipped with `availability=...` reason |
| `evaluate` throws | Treated as `UNKNOWN`, detail preserved in the reason |

## Failure mapping in the job manager

| Selection reason | Job failure category |
| --- | --- |
| `REQUEST_INVALID` | `INVALID_REQUEST` |
| `ENGINE_NOT_REGISTERED`, `NO_COMPATIBLE_ENGINE` | `ENGINE_UNAVAILABLE` |
| any other unavailability | `ENGINE_UNAVAILABLE` |

A routing failure is terminal, cleans staging and is recorded in job history with its selection reason and no effective engine.

## What Phase 6 may add without changing this seam

- additional `MediaEngineId` values and implementations;
- richer `EngineCapability` evidence (profiles, memory/thermal limits);
- scoring/health inputs used to order candidates;
- explicit fallback policy for retryable failures — but only with a new, separately reviewed policy, since Phase 1's selector intentionally never retries across engines.
