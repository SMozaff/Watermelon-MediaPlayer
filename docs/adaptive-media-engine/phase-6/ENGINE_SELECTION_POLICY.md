# Engine Selection Policy (Phase 6)

## Preference resolution (authoritative)

1. Explicit job request preference (when supplied)
2. Operation override (`mt_engine_*_override`) when not `inherit`
3. Global preference (`mt_engine_preference`)
4. Default `AUTO`

Operation overrides support `inherit` (distinct from explicit `auto`).

## AUTO

- Evaluates registered engines for availability, gate, local health, and request capability.
- Prefers Android System whenever it is compatible (`AUTO_PREFERRED_STABLE_ANDROID`) to preserve production stability.
- Selects Rust Native automatically only when Android is not compatible/known-safe and Rust is experimentally authorized, available, and compatible (`AUTO_SELECTED_RUST`).
- Unknown capability may be attempted only when no better supported candidate exists (`CAPABILITY_UNKNOWN_ACCEPTED`).
- No performance-score guessing.

## Explicit preference

- Selects requested engine only when eligible/compatible.
- Returns structured unavailability/incompatibility reason when not eligible.
- No silent fallback unless `mt_engine_auto_fallback=true` and the failure is eligible.

## Rust experimental gate

Rust Native execution is exposed only when existing gate allows it (`files/enable_rust_native_engine`, legacy `files/enable_rust_mp3_engine`, or `internal_rust_mp3_engine_enabled` pref). Selecting Rust in settings does not bypass the gate.
