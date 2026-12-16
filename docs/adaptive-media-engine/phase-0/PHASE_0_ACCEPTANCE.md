# Phase 0 — Formal Acceptance Gate

**Current disposition:** **PHASE 1 BLOCKED**

Reason: the implementation/evidence infrastructure is present, but final-head Android CI, emulator benchmark evidence and required physical-device acceptance are not yet all satisfied.

A checked item means accepted evidence exists; implementation without execution remains unchecked.

> **Owner exception (2026-12-16):** the owner authorized Phase 1 contract/implementation work while this gate remains `PHASE 1 BLOCKED`. The disposition above is unchanged, no Phase 0 item is accepted by that decision, and every still-open item is carried into the [Phase 1 deferred-evidence register](../phase-1/PHASE_1_ACCEPTANCE.md#deferred-evidence-register-from-phase-0).

## Correctness

- [ ] deterministic cancellation/publication race coverage passes
- [ ] terminal-state invariants pass
- [ ] publication invariants pass against real MediaStore
- [ ] original media safety passes for MP3/trim/compression
- [ ] zero/partial output rejection passes
- [ ] trim conversion semantics pass and remain documented without false stream-copy precision

Evidence sources:
- `MediaJobCancellationRaceTest`
- `OutputFileStorePublicationTest`
- `MediaOutputInspectorInstrumentedTest`
- MP3/trim/compression instrumentation
- `MEDIA_PIPELINE_INVENTORY.md`

## Fixtures

- [x] deterministic generator
- [x] machine-readable manifest
- [x] SHA-256 lockfile and verifier
- [x] core H.264/AAC
- [x] HEVC fixture
- [x] MKV
- [x] VFR
- [x] portrait and rotation metadata
- [x] mono/stereo/multichannel
- [x] invalid/corrupt/truncated cases
- [ ] hosted CI regeneration/integrity gate passes on final head

Host evidence: `BASELINE_RESULTS.md`, `testdata/media/manifest.json`.

## MP3

- [ ] successful validated MP3
- [ ] mono/stereo behavior
- [ ] 44.1/48 kHz behavior
- [ ] no-audio structured failure
- [ ] unsupported multichannel behavior
- [ ] decode-stage cancellation
- [ ] encode-stage cancellation
- [ ] encoder flush
- [ ] output validation
- [ ] publication behavior

## Trim

- [ ] aligned trim
- [ ] non-keyframe trim
- [ ] measured output range/duration
- [ ] codec before/after
- [ ] conversion classification
- [ ] A/V sync
- [ ] rotation
- [ ] cancellation
- [ ] invalid source/range handling

## Compression

- [ ] preset validation
- [ ] target-size behavior
- [ ] codec selection
- [ ] encoder identity
- [ ] hardware/software identity where platform exposes it
- [ ] orientation
- [ ] no unintended upscaling
- [ ] cancellation
- [ ] output validation
- [ ] output >= input rejection policy
- [ ] unsupported-encoder failure taxonomy

## Device profiling

- [ ] API/ABI/device profile executed
- [ ] memory profile executed
- [ ] decoder inventory executed
- [ ] encoder inventory executed
- [ ] API-appropriate hardware/software classification executed
- [ ] profiles/levels captured
- [ ] video limits captured
- [ ] structured export artifact retained
- [ ] advertised/initialized/processed/benchmarked truth levels maintained

## Benchmarking

- [x] reproducible harness implemented
- [x] machine-readable schema implemented
- [x] monotonic timing methodology implemented
- [x] max-observed memory methodology implemented
- [x] warm-up and >=3 measured repetitions encoded
- [x] raw-result preservation encoded
- [x] statistical summary encoded
- [ ] at least one supported Android execution environment measured on the final candidate head
- [ ] human-readable operation baseline populated from raw evidence

## CI

- [ ] final branch compiles
- [ ] `:media-tools:testDebugUnitTest` / relevant unit gates pass
- [ ] Phase 0 Android instrumentation passes on hosted emulator
- [ ] fixture integrity passes in hosted CI
- [ ] benchmark instrumentation compiles
- [ ] build-judge passes or external failure is fully evidenced
- [ ] CodeQL passes or external failure is fully evidenced
- [ ] migration parity is preserved
- [ ] dependency integrity is preserved
- [x] no existing gate intentionally disabled

## Documentation

- [x] `PHASE_0_REPORT.md`
- [x] `MEDIA_PIPELINE_INVENTORY.md`
- [x] `TEST_MATRIX.md`
- [x] `DEVICE_COMPATIBILITY.md`
- [x] `BENCHMARK_METHODOLOGY.md`
- [x] `BASELINE_RESULTS.md`
- [x] `KNOWN_ISSUES.md`
- [x] `PHASE_0_ACCEPTANCE.md`
- [x] `PHASE_1_HANDOFF.md`
- [x] documentation index updated
- [x] canonical roadmap updated
- [x] active Phase 0 PR synchronized with current implementation/evidence state
- [x] Open Context canonical project state synchronized

## Physical devices

- [ ] ARMv7 phone
- [ ] ARM64 low-memory phone
- [ ] ARM64 Android TV
- [ ] low-end Android TV
- [ ] Android 7
- [ ] Android 8
- [ ] Android 9
- [ ] Android 10
- [ ] current supported Android
- [ ] required ARM/TV benchmark evidence retained

All unchecked physical rows are currently **BLOCKED — PHYSICAL HARDWARE REQUIRED**.

## Readiness rule

- `PHASE 1 READY`: all canonical Phase 0 gates, including required physical evidence, pass.
- `PHASE 1 CONDITIONALLY READY`: every non-hardware gate passes and physical-device evidence is the **only** remaining blocker.
- `PHASE 1 BLOCKED`: correctness, test infrastructure, baseline measurements, final CI or documentation remain incomplete.

Current value: **PHASE 1 BLOCKED**.
