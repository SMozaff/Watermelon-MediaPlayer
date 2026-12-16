# Phase 0 — Known Issues

## P0-001 — Trim was described as always lossless/stream-copy

- **Severity:** High
- **Status:** FIXED IN PHASE 0
- **Operation:** Trim
- **Reproduction:** inspect the pre-Phase-0 `VideoTrimmer` comments/UI language while allowing Media3 fallback/re-encoding.
- **Evidence:** `VideoTrimmer.kt`, `MediaTransformEvidence.kt`, localized trim explainer strings.
- **Impact:** users and engineers could believe a re-encoded trim was lossless.
- **Workaround:** none required after fix; current result records Media3 conversion evidence.
- **Ownership:** Phase 0.

## P0-002 — `startsAtKeyFrame=true` was used as if Media3 performed snapping

- **Severity:** High
- **Status:** FIXED IN PHASE 0
- **Operation:** Trim
- **Reproduction:** request an arbitrary non-keyframe start in the old implementation.
- **Evidence:** `VideoTrimmer.kt`, `TrimViewModel.kt`, `KeyframeIndexer.kt`.
- **Impact:** the code asserted a Media3 precondition it had not proved, invalidating stream-copy assumptions.
- **Workaround:** only set the flag when the exact start is present in the indexed sync-sample list.
- **Ownership:** Phase 0.

## P0-003 — Transformer output could retain a source container extension

- **Severity:** Medium
- **Status:** FIXED IN PHASE 0
- **Operation:** Trim/compress
- **Reproduction:** trim/compress an input named with a non-MP4 extension such as `.mkv`.
- **Evidence:** `OutputNaming.kt`, `OutputNamingTest.kt`.
- **Impact:** MP4 bytes could be published with a misleading extension.
- **Workaround:** trim/compress names always end in `.mp4`.
- **Ownership:** Phase 0.

## P0-004 — Unknown compression dimensions could cause unverified upscaling

- **Severity:** High
- **Status:** FIXED IN PHASE 0
- **Operation:** Compression
- **Reproduction:** source metadata read returns unknown dimensions while a preset requests a target short side.
- **Evidence:** `VideoCompressor.kt`, `VideoCompressorPlanTest.kt`.
- **Impact:** output could be enlarged contrary to compression expectations.
- **Workaround:** resize only when source metadata proves a downscale.
- **Ownership:** Phase 0.

## P0-005 — MP3 setup/cancellation resource and partial-output hazards

- **Severity:** High
- **Status:** FIXED IN PHASE 0
- **Operation:** MP3
- **Reproduction:** fail/cancel after extractor/decoder setup or immediately before encoding.
- **Evidence:** `AudioExtractor.kt`, `Mp3ExtractionInstrumentedTest.kt`.
- **Impact:** leaked platform resources or an incomplete MP3 could survive.
- **Workaround:** guarded lifecycle cleanup, partial-file deletion, flush only after normal EOS.
- **Ownership:** Phase 0.

## P0-006 — Media3 does not prove packet-level stream copy

- **Severity:** Medium
- **Status:** OPEN / DOCUMENTED LIMITATION
- **Operation:** Trim
- **Reproduction:** inspect Media3 1.11.0 `ExportResult` conversion-process evidence.
- **Evidence:** `MediaTransformEvidence.kt`.
- **Impact:** `TRANSMUXED` cannot be truthfully promoted to stronger `STREAM_COPY` evidence.
- **Workaround:** report `TRANSMUX`; reserve `STREAM_COPY` for future packet/sample proof.
- **Ownership:** Phase 0 documentation; Phase 1+ must preserve the distinction.

## P0-007 — Pre-API-29 hardware/software codec classification is not authoritative

- **Severity:** Medium
- **Status:** OPEN / DOCUMENTED PLATFORM LIMITATION
- **Operation:** Device profiling/benchmarking
- **Reproduction:** profile Android 7–9.
- **Evidence:** `DeviceMediaCapabilityProfiler.kt`.
- **Impact:** codec path may remain `UNKNOWN` even though processing succeeds.
- **Workaround:** report platform capability/initialization/processing separately and leave hardware flags null.
- **Ownership:** external Android API limitation; do not replace with undocumented name heuristics.

## P0-008 — Physical ARM/TV performance evidence unavailable in the current execution environment

- **Severity:** Gate blocker
- **Status:** **BLOCKED — PHYSICAL HARDWARE REQUIRED**
- **Operation:** All
- **Reproduction:** no attached representative physical Android hardware is exposed to the current engineering environment.
- **Evidence:** `DEVICE_COMPATIBILITY.md`.
- **Impact:** canonical physical-device acceptance cannot be claimed.
- **Workaround:** run the documented device command on the required matrix and preserve raw artifacts.
- **Ownership:** external hardware acceptance only after all non-hardware gates are complete.

## P0-009 — Current-head CI/evidence remains an acceptance condition

- **Severity:** Gate blocker while unresolved
- **Status:** IN PROGRESS
- **Operation:** All
- **Reproduction:** compare the active PR #103 head with the latest completed workflow evidence.
- **Evidence:** PR #103 checks and `PHASE_0_ACCEPTANCE.md`.
- **Impact:** implementation cannot be called accepted based on older #101 CI.
- **Workaround:** require final-head build-judge/CodeQL/parity and Phase 0 fixture/instrumentation evidence; classify external failures explicitly.
- **Ownership:** Phase 0.
