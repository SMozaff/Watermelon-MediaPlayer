# Phase 0 — Engineering Report

## Disposition

**Current Phase 0 state:** implementation/evidence work in progress.  
**Current Phase 1 state:** **PHASE 1 BLOCKED**.

PR #101 was merged before the Phase 0 acceptance matrix was complete. The original branch was then restored for continuation. PR #102 was also externally merged while the formal gate still reported Phase 1 blocked. Draft PR #103 is now the active continuation workspace. The earlier merges are historical repository state, not Phase 0 acceptance.

## Scope

Phase 0 establishes a reproducible truth baseline for the existing Android/Kotlin media pipeline before any production dual-engine/Rust media architecture is introduced.

No `MediaEngine`, Rust media processing, production engine selector, automatic fallback router or native playback implementation has been added.

## Implemented infrastructure

- deterministic FFmpeg fixture generator and manifest;
- SHA-256 integrity verification;
- Android reusable output inspection/validation;
- deterministic cancellation/publication synchronization seams;
- MP3 functional instrumentation;
- trim functional instrumentation;
- compression functional instrumentation;
- real MediaStore publication/rollback instrumentation;
- structured failure taxonomy;
- Media3 conversion/encoder evidence capture;
- local device capability profiler;
- opt-in benchmark schema, sampler, statistics and raw artifact writer;
- hosted fixture/instrumentation CI jobs;
- separate long-running emulator evidence workflow;
- required Phase 0 documentation.

## Correctness fixes

### Job lifecycle
- terminal-state synchronization retained and extended with deterministic barriers;
- cancellation after publication can roll back a late URI;
- late completion/error callbacks cannot rewrite cancellation;
- publication failure cannot become success.

### Trim
- removed false always-lossless/always-stream-copy claims;
- corrected misuse of Media3 `startsAtKeyFrame`;
- retained actual Media3 conversion process/encoder fields;
- `TRANSMUXED` is reported as `TRANSMUX`, not stronger `STREAM_COPY`;
- Transformer outputs use `.mp4` naming.

### Compression
- no resize when source dimensions are unknown;
- no upscaling when source is already below the preset;
- target-size plan made deterministic/testable;
- output >= known source rejected;
- target overshoot >5% rejected.

### MP3
- setup/teardown guarded across extractor/decoder/encoder;
- partial output removed on failure/cancellation;
- flush only after normal EOS;
- decode/encode cancellation boundaries deterministic;
- mono/stereo and multichannel rejection behavior explicit;
- actual selected decoder component observable for evidence.

### Publication
- staged output is validated before MediaStore insertion;
- validation checks track/container/duration/end coverage and operation-specific codec constraints;
- invalid output receives a structured validation failure;
- real MediaStore one-row/zero-row/rollback tests added.

## Verified host behavior

The fixture generator was executed in two clean passes using FFmpeg `7.1.5-0+deb13u1`; all 21 generated fixtures were byte-identical across passes. See `BASELINE_RESULTS.md`.

## Android behavior awaiting same-head execution evidence

The Android functional test code is implemented for:
- MP3 M1–M10 coverage;
- trim T1–T8 plus A/V sync/cancellation;
- compression C1–C9 policies and all declared presets;
- output validation;
- real MediaStore publication;
- device capability profiling;
- benchmark statistics and opt-in repeated measurements.

These rows are **NOT RUN** until current-head GitHub/emulator evidence is retained. They are not reported as PASS merely because they compile in source.

## Benchmark status

Harness: implemented.  
Accepted current-head runtime measurements: not yet populated.  
Long benchmark workflow: `.github/workflows/phase0-media-evidence.yml`.

Raw accepted values will be copied into `BASELINE_RESULTS.md` only from exact-head artifacts.

## Device status

Profiler implementation: complete.  
Physical matrix: **BLOCKED — PHYSICAL HARDWARE REQUIRED**.  
x86_64 emulator final-head evidence: pending current-head execution.

See `DEVICE_COMPATIBILITY.md`.

## CI status

The active final acceptance target is PR #103. PRs #101 and #102 are historical lineage, not acceptance.

No final Phase 0 disposition is allowed until:
- current-head build-judge;
- CodeQL;
- dependency integrity;
- migration device parity;
- Phase 0 fixture integrity;
- Phase 0 instrumentation;
- benchmark compilation/evidence

are either successful or an external failure is precisely evidenced.

No existing gate has been intentionally disabled.

## Known blockers

1. final-head Android/CI evidence must complete;
2. at least one supported Android execution environment must produce measured benchmark artifacts;
3. canonical physical ARM/TV matrix remains external-hardware blocked.

## Recovery / rollback

Phase 0 acceptance continuation is isolated on `phase-0/media-baseline-and-hardware-compatibility` / draft PR #103. PRs #101 and #102 are merged historical lineage, not acceptance.

If a Phase 0 change causes a regression:
- revert the smallest offending commit;
- retain fixture/evidence documents explaining the failed attempt;
- rerun the same targeted and broader gates;
- never weaken output validation or terminal-state invariants merely to make CI green.

## Formal gate

See `PHASE_0_ACCEPTANCE.md`.

Until that file reaches the required gate, Phase 1 remains **BLOCKED**.
