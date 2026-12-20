---
status: active
supersedes: adaptive-media-engine-phase-1
---
# Adaptive media engine — Phase 1 seam (CI verified 2026-12-16)

Module: media-tools (no new Gradle module). Branch: `phase-1/shared-media-engine-foundation`, PR #106.

## Structure
- `media-tools/.../engine/` is the backend-independent contract: `MediaEngine`, `MediaEngineId`/`MediaEnginePreference`/`MediaEngineAvailability`, `MediaWorkRequest` (+ sealed `MediaOperationParameters`, `CompressionPreset`, `MediaOutputFormat`, `validate()`), `MediaEngineResult` (+ `MediaProcessingPath`, `MediaCodecInfo`), capabilities, events, `MediaEngineRegistry`, `MediaEngineSelector`, `MediaFailure` taxonomy.
- `AndroidMediaEngine` is the only production engine. It wraps `AudioExtractor` (Java LAME), `VideoTrimmer` and `VideoCompressor` (Media3 1.11.0) and confines Transformer build/start/poll/cancel to the app looper.
- `RUST_NATIVE` is a reserved identity: no production registration, no UI. `TestMediaEngine` is test-source only.

## Rules
- `MediaJobManager` owns job lifecycle, staging allocation (`MediaJobOutputStore.stagingPathFor`), validation, publication and exactly one terminal state. Engines only write the staging destination; they never publish.
- Engine selection: validate → explicit preference (never silent fallback) → AUTO walk in registry order; SUPPORTED/UNKNOWN may run, UNSUPPORTED rejects with reasons. Add new engines/reasons by appending; never rename persisted values.
- Cancellation is cooperative (`CancellationException`); late engine callbacks must be dropped, late publication rolled back. Use public coroutine APIs only: `CompletableDeferred` + `CoroutineContext.job.invokeOnCompletion`; `CancellableContinuation.tryResume`/`invokeOnCancellation` are internal in coroutines 1.11.0 and fail CI.
- Job history persists engine provenance as tolerant strings (requested preference, effective engine, processing path, selection reason) plus `@Serializable MediaCodecInfo`; unknown future ids decode to null, never throw.
- Public API: `MediaJobManager.submit/extractAudio/trim/compress/compressToTargetSize`. Legacy `register`/`onCompleted` callbacks are removed; do not reintroduce a second job state machine.
- Composition root: `WatermelonApplication.mediaEngines` → `MediaEngineRegistry(listOf(AndroidMediaEngine(...)))`, passed with `MediaEngineSelector` into `MediaJobManager`.

## Status / limits
- PR #106 exact-head checks are green: build-judge (debug assemble, JVM tests, lint, gates), API 34 connectedAndroidTest, player regressions, Rust-only ART parity, CodeQL, analyze, fixture/migration/benchmark gates. The Phase 0 current-engine benchmark job is intentionally skipped for non-Phase-0 branches.
- Phase 0 gate remains `PHASE 1 BLOCKED`; Phase 1 runs under a recorded owner exception. Never cite Phase 1 tests as device performance or Phase 0 hardware/benchmark evidence.
- Out of scope for Phase 1 itself: Rust engine, FFmpeg, adaptive routing/health scoring, cross-engine retry, user-facing engine settings, native playback. Later phases (2-7) delivered the Rust runtime/bridge, native MP3/trim/compress, routing/settings/health/controlled fallback and experimental native playback — all merged to main and all still unvalidated/unaccepted (see docs/adaptive-media-engine/).
- Docs: `docs/adaptive-media-engine/phase-1/` (contract, selection policy, job-manager integration, persistence, test matrix, acceptance register).