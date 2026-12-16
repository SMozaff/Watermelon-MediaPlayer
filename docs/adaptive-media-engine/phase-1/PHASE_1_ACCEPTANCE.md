# Phase 1 — Acceptance

**Disposition:** `IMPLEMENTED — EXACT-HEAD CI VERIFIED; OWNER REVIEW PENDING`
**Phase 0 gate:** still `PHASE 1 BLOCKED` in [`../phase-0/PHASE_0_ACCEPTANCE.md`](../phase-0/PHASE_0_ACCEPTANCE.md); this phase proceeds under the owner exception recorded below.

A checked item means the behavior exists in source and has an automated test that is part of a CI gate. It does **not** mean device performance, Phase 0 hardware acceptance or release approval.

## Owner exception (development gate)

On 2026-12-16 the owner authorized Phase 1 contract work while Phase 0's final-head CI, emulator benchmark evidence and physical-device acceptance are still outstanding. This is a recorded development-gate exception, not a Phase 0 pass:

- `PHASE_0_ACCEPTANCE.md` keeps its `PHASE 1 BLOCKED` disposition;
- no Phase 0 test, measurement, benchmark or hardware item is re-labelled accepted;
- all deferred Phase 0 items are tracked in the register below;
- Phase 1 claims are limited to contract, routing, lifecycle and persistence behavior proven by unit/instrumentation tests.

## Phase 1 acceptance checklist

### Contract

- [x] Backend-independent `MediaEngine` seam with no Media3/MediaCodec types
- [x] Strongly typed request (`MediaWorkRequest`), sealed operation parameters, output format
- [x] Engine identity (`MediaEngineId`), preference (`MediaEnginePreference`), availability
- [x] Capability model with status, reason codes and observed facts
- [x] Normalized results (staging output, processing path, codec info, transform evidence, timing)
- [x] Normalized progress events with genuine indeterminacy (`percent = null`)
- [x] Shared failure taxonomy + `MediaProcessingException`/`MediaEngineException`
- [x] Cancellation as `CancellationException`, resource release before escape
- [x] Request validation shared by manager and selector

### Android adapter

- [x] `AndroidMediaEngine` wraps `AudioExtractor` + Java LAME, `VideoTrimmer`, `VideoCompressor`
- [x] No algorithm, default or output-semantics change
- [x] Cheap capability probe (`MediaExtractor` track table only)
- [x] Transformer work confined to the app looper; start/poll/cancel bridged
- [x] Late Transformer callbacks cannot resume a cancelled continuation
- [x] MP3 path checks coroutine cancellation and reports real decoder identity
- [x] Processing path evidence: `SOFTWARE` (MP3), `MIXED`/`UNKNOWN` (Media3) — no false hardware/stream-copy claim

### Routing

- [x] Immutable `MediaEngineRegistry` with duplicate-identity rejection
- [x] Deterministic selector: validation → explicit preference → AUTO walk
- [x] `SUPPORTED`/`UNKNOWN` allow an attempt; `UNSUPPORTED` rejects with evidence
- [x] Explicit preference never silently falls back
- [x] Structured selection reasons persisted

### Job manager

- [x] Manager keeps single lifecycle ownership; engines only process
- [x] Exactly one terminal state; late results cannot rewrite it
- [x] Cancellation wins over late success/publication; late publication rolled back
- [x] Publication ownership unchanged; validation before publish
- [x] Trim range validation and compression size policy preserved
- [x] Original source never modified
- [x] Legacy registration APIs removed; no duplicate state machine
- [x] `durationMs`/`sizeBytes` hints threaded from UI

### Persistence

- [x] Engine provenance stored as tolerant strings in job history
- [x] Legacy documents decode with `null` provenance
- [x] Unknown future identifiers do not crash decoding
- [x] `@Serializable` codec info with plain strings only
- [x] Phase 0 vocabulary preserved via `typealias`es

### Composition and UI

- [x] `WatermelonApplication` builds the only production registry/selector
- [x] `AppDependencies` no longer constructs engines
- [x] Trim/Compress view models and screens use manager convenience APIs
- [x] No user-facing dual-engine setting, no engine picker, no billing change

### Tests and CI

- [x] 61 JVM tests across contract, selector, manager, history and provenance
- [x] 26 instrumentation tests across completion, cancellation races, trim and compression, plus 2 benchmark-harness tests
- [x] Phase 0 benchmark harness re-composed onto the engine flow
- [x] Interface and hardcoded-string gates unaffected
- [x] Exact-head `build-judge` and `media-tools connectedAndroidTest` green on PR #106
- [ ] Owner review/approval of the PR

## Deferred evidence register (from Phase 0)

These items are **not** satisfied by Phase 1. They remain open and must be closed by Phase 0 continuation work or later phases. They are inherited from `PHASE_0_ACCEPTANCE.md` and `PHASE_1_HANDOFF.md`.

| ID | Deferred item | Owner/next step | Status |
| --- | --- | --- | --- |
| D-P0-1 | Exact-head Android CI on the Phase 0 acceptance branch | Phase 0 continuation | open |
| D-P0-2 | Emulator benchmark evidence on the canonical fixture corpus | Phase 0 continuation | open |
| D-P0-3 | Required physical-device acceptance (ARM phone/TV matrix) | Owner + QA | open |
| D-P0-4 | Device/profile codec capability register populated from real devices | Phase 0 continuation | open |
| D-P0-5 | Benchmark comparison evidence (no percentage claims without measurement) | Phase 2+ | open |
| D-P0-6 | Interrupted/corrupt source, free-space and permission-error device runs | Phase 0 continuation | open |
| D-P1-1 | Real-device run of the Phase 1 instrumentation suite (the PR CI runs an API 34 emulator only) | Phase 1 follow-up | open |
| D-P1-2 | Physical-device cancellation/publication race observation | Phase 1 follow-up | open |
| D-P1-3 | Rust engine implementation, parity and routing (Phase 2) | Phase 2 | not started |

## Verification evidence

- JVM suites were compiled and executed during development with Kotlin 2.4.10 / coroutines 1.11.0 / serialization 1.11.0 against the extracted contract and job/history sources (61 tests). Exact-head CI then executed the same sources through Gradle.
- PR #106 passed the exact-head gates; see [PR checks](https://github.com/SMozaff/Watermelon-MediaPlayer/pull/106/checks): `build-judge` (`:app:assembleDebug`, module JVM unit tests including `:media-tools:testDebugUnitTest`, `lint`, interface and hardcoded-string gates), API 34 `:media-tools:connectedAndroidTest`, player A1–A4 regressions, migration ladder, media fixture integrity, Rust-only ART parity, benchmark module compile and `submit-gradle`; CodeQL and `Analyze Kotlin and Java` also passed on the same head.
- `API 34 x86_64 current-engine evidence` is intentionally skipped for non-Phase-0 branches by `.github/workflows/phase0-media-evidence.yml`, so Phase 0 benchmark/device evidence remains open.
- Local Android SDK/Gradle dependency access was unavailable during development; Android compilation and instrumentation evidence therefore comes from the exact-head CI run above, not from the development machine.

## What this phase does not authorize

- Removing the Phase 0 blocked disposition.
- Claiming dual-engine production support or any Rust capability.
- Changing output algorithms, ABI set, minSdk, billing, notifications or MediaStore destinations.
- Enabling adaptive routing, cross-engine retry or user-facing engine preference.
