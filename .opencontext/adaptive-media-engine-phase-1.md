# Adaptive media engine — Phase 1 seam (implemented 2026-12-16)

Module: media-tools (no new Gradle module). Branch: `phase-1/shared-media-engine-foundation`.

## Structure
- `media-tools/.../engine/` is the backend-independent contract: `MediaEngine`, `MediaEngineId`/`MediaEnginePreference`/`MediaEngineAvailability`, `MediaWorkRequest` (+ sealed `MediaOperationParameters`, `CompressionPreset`, `MediaOutputFormat`, `validate()`), `MediaEngineResult` (+ `MediaProcessingPath`, `MediaCodecInfo`), capabilities, events, `MediaEngineRegistry`, `MediaEngineSelector`, `MediaFailure` taxonomy.
- `AndroidMediaEngine` is the only production engine. It wraps `AudioExtractor` (Java LAME), `VideoTrimmer` and `VideoCompressor` (Media3 1.11.0) and confines Transformer build/start/poll/cancel to the app looper.
- `RUST_NATIVE` is a reserved identity: no production registration, no UI. `TestMediaEngine` is test-source only.

## Rules
- `MediaJobManager` owns job lifecycle, staging allocation (`MediaJobOutputStore.stagingPathFor`), validation, publication and exactly one terminal state. Engines only write the staging destination; they never publish.
- Engine selection: validate → explicit preference (never silent fallback) → AUTO in registry order; SUPPORTED/UNKNOWN may run, UNSUPPORTED rejected with reasons. Add new engines/reasons by appending; never rename persisted values.
- Cancellation is cooperative (`CancellationException`); late engine callbacks must be dropped, late publication rolled back.
- Job history persists engine provenance as tolerant strings (requested preference, effective engine, processing path, selection reason) plus `@Serializable MediaCodecInfo`; unknown future ids decode to null, never throw.
- Public API: `MediaJobManager.submit/extractAudio/trim/compress/compressToTargetSize`. Legacy `register`/`onCompleted` callbacks are removed; do not reintroduce a second job state machine.
- Composition root: `WatermelonApplication.mediaEngines` → `MediaEngineRegistry(listOf(AndroidMediaEngine(...)))`, passed with `MediaEngineSelector` into `MediaJobManager`.

## Status / limits
- Phase 0 gate remains `PHASE 1 BLOCKED`; Phase 1 runs under a recorded owner exception. Never cite Phase 1 tests as device/hardware/benchmark evidence.
- Out of scope until later phases: Rust engine, FFmpeg, adaptive routing/health scoring, cross-engine retry, user-facing engine settings, native playback.
- Docs: `docs/adaptive-media-engine/phase-1/` (contract, selection policy, job-manager integration, persistence, test matrix, acceptance register).
