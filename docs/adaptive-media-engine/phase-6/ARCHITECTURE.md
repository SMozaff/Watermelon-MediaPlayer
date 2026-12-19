# Phase 6 Architecture

## Control flow

1. Phone/TV settings persist engine policy in `watermelon_prefs` (`SettingsState` + `SettingsPersistence`).
2. `WatermelonApplication` builds the registry (Android + Rust engine instances), availability provider, health store (`files/engine-health.json`), capability service, and `MediaJobManager` with a policy provider (`readRoutingPolicy()`).
3. UI operation entry points call `MediaJobManager` (`extractAudio`/`trim`/`compress`/`compressToTargetSize`). The manager snapshots policy and resolves effective preference via `EnginePreferenceResolver`.
4. `MediaEngineSelector` evaluates availability, experimental gate, health degradation, and operation capability, then selects an engine. AUTO prefers compatible Android System.
5. `MediaJobManager` executes one attempt; on eligible classified failure and enabled fallback, it cleans staging, selects one compatible alternate engine, allocates a fresh staging destination, and retries once.
6. Manager validates/publishes output (single owner). Job/history record requested/effective/initial engine, selection/fallback reason, attempts, path, codec info, final failure.

## Boundaries preserved

- No parallel Rust job manager; `MediaJobManager` remains the only job lifecycle owner.
- Engines do not publish/overwrite source; they only write manager-owned staging outputs.
- Rust remains registered but experimentally gated by default; gate files/pref still control availability.
- No network telemetry.
