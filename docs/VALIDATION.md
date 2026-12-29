# Acceptance and validation

This is the single register for adaptive-media-engine phase acceptance. Implementation/merge, automated verification, device qualification and release approval are different states. Evidence must identify the exact tested candidate. The [release record](release/README.md) records current main CI; older checks retain their historical scope.

## Phase dispositions

| Phase | Delivery | Acceptance status / next gate |
|---|---|---|
| 0 — Baseline | Fixture generation, correctness and profiling/benchmark infrastructure implemented | **BLOCKED**: valid exact-candidate operation measurements and physical device evidence outstanding |
| 1 — Shared contract | Merged PR #106; historical exact-head CI verified | Owner review/physical follow-up outstanding; not Phase 0 acceptance |
| 2 — Runtime/bridge | ABI v2 safety fixes and bridge implemented, PRs #109–110 | Exact-candidate native/Android bridge, emulator real content URI and ABI evidence unclosed |
| 3 — MP3 | PRs #111, #113 merged; implementation | Native output/cancellation/correctness, device and legal gates unclosed |
| 4 — Trim | PR #114 stacked, #115 merged to main; implementation | Native stream-copy correctness, timeline/metadata/rejection and device/legal gates unclosed |
| 5 — Compression | Experimental ABI v3 implementation | Native downscale support and runtime, codec, output, performance/legal evidence unclosed |
| 6 — Routing/settings | PR #125 merged; implementation | Policy/gate/health/fallback behavior and TV/device acceptance unclosed |
| 7 — Playback | PRs #127, #128 merged; separately gated | Native playback device parity unclosed; Media3 default |
| 8 — Release qualification | No accepted release evidence | **HOLD** pending qualification and explicit owner Go |

Phase 0 PRs #101–104 were merged without satisfying the original acceptance gate. On 2026-12-16 the owner explicitly authorized Phase 1 contract work while the Phase 0 gate remained blocked. Subsequent implementation-first work did not waive safety, correctness or release gates. Preserve the [original Phase 0 acceptance record](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-0/PHASE_0_ACCEPTANCE.md) and [Phase 1 exception/verification record](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-1/PHASE_1_ACCEPTANCE.md). PR #106 checks reported 61 JVM contract/job/history tests, 26 instrumentation tests and two benchmark-harness tests; emulator/CI evidence is not physical validation or a later-candidate pass.

Phase 0 measured host fixture generation: [Baseline results](adaptive-media-engine/phase-0/BASELINE_RESULTS.md). The historical Phase 0 evidence run [49748080131](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/49748080131) concluded failure on 1f4eb704adfa583d4751b435c9f70611a23b1d77; it is not acceptance evidence.

## Mandatory acceptance checklist

All rows below remain open as final-candidate acceptance unless exact evidence is attached and reviewed; older tests may have passed within their limited scope.

| Area | Required verification |
|---|---|
| Baseline integrity | 21 deterministic fixtures, two clean host generations, SHA-256 lock/manifest verification; regenerate hosted CI from exact revision; retain raw artifacts |
| Lifecycle and publication | Deterministic cancellation versus late success/publish; one terminal outcome; single validated MediaStore output; no source mutation; reject zero/partial output; permission/storage/interrupt/process-death failure and cleanup |
| Android MP3 | Mono/stereo, 44.1/48 kHz, no-audio and unsupported multichannel policy, corrupt/truncated/long input, decode/encode cancel, EOS flush, playable nonzero independent output |
| Android trim | Aligned/non-keyframe range, source/output codec/duration/range, truthful TRANSMUX vs STREAM_COPY, sync, rotation, invalid source/range, cancel |
| Android compression | Presets/target-size accuracy, actual codec/encoder identity and API-appropriate hardware classification, orientation, no upscaling, larger-than-source rejection, unsupported encoder, cancel/validation |
| Profile / benchmark | Actual API/ABI/RAM/codec capability results; exact SHA/run/device/fixture+parameters, raw/summary/capabilities JSON; at least three successful valid measured repetitions per required operation, nonzero output, no all-FAIL/record-count-only false green |
| Phase 1 contract | Request validation, normalized result/failure/progress, duplicate-engine rejection, capability and selector, lifecycle/cancel/publication race, tolerant legacy/unknown provenance decode, existing output behavior on real device |
| Phase 2 bridge | Opaque handle/stale/double-close/panic/concurrency; FD transfer on stale/closed sessions and alias/inode checks; x86_64 Android emulator loads library and real content:// provider round-trips bytes with independent SHA-256; 3 ABI cross-builds/checksums; matching bridge/library and physical ARM/TV load |
| Phase 3 MP3 | Real decode/resample/downmix/encode and playable independently validated output; mono/stereo/multichannel/long input and cancellation; compare quality/memory with baseline; cross-build/CI and legal review |
| Phase 4 native trim | Keyframe before/at/after start, B-frames/CTS, duration and A/V sync, packet/sample proof, rotation/edit-list/fragmented/unsupported extra track rejection, seekable/nonseekable FD, cancellation and publication |
| Phase 5 native compress | Real downscale or explicit unsupported; device H.264/AAC matrix, target-size policy, orientation and A/V sync, EOS/muxer and staging safeguards, API <28 safe rejection, observed hardware path, ABI/JNA layout, quality/memory/thermal |
| Phase 6 routing | Preference precedence/defaults, gate cannot be bypassed, exact selection reasons, unknown capability, local health/recovery/reset, enabled/disabled bounded fallback, cancellation wins and fresh staging/single output; real ARM/TV routing |
| Phase 7 playback | Native local playback A/V sync, seek/scrub/speed/repeat, track switching/subtitles, surface changes, rotation/PiP, TV remote/HDMI, lifecycle recovery, errors and default Media3 path; performance/thermal parity |
| Cross-cutting | Phone/TV accessibility, Persian/Arabic RTL, actual UI/thumbnail/tuner performance, privacy, Android API/ABI compatibility, strict dependency integrity, native memory bounds/16KB, signing and security/legal review |

Detailed original test-case IDs, expected outcomes and evidence remain immutable in the [Phase 0 matrix](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-0/TEST_MATRIX.md), [Phase 1 matrix](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-1/TEST_MATRIX.md), [Phase 2 matrix](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-2/TEST_MATRIX.md), [Phase 2 acceptance](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-2/PHASE_2_ACCEPTANCE.md), [Phase 3 matrix](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-3/DEFERRED_VALIDATION.md), and [original later-phase records](https://github.com/SMozaff/Watermelon-MediaPlayer/tree/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine). These are historical specs/evidence, not independent active project plans.

## Execution

Use [benchmark methodology](adaptive-media-engine/phase-0/BENCHMARK_METHODOLOGY.md), [device execution commands and matrix](adaptive-media-engine/phase-0/DEVICE_COMPATIBILITY.md), [MP3 physical device result template](release/mp3-device-validation.md) and [fixture generator](../tools/media-fixtures/README.md). Cover ARMv7, ARM64 low-memory phone, ARM64 Android TV, low-end Android TV, Android 7–10 and supported modern Android, plus x86_64 emulator. No physical rows or performance values are accepted without real output artifacts. Record unsupported configurations honestly rather than forcing execution.

CI: Android build/unit/lint, migration ladder/ART/golden parity, existing player regressions, fixture integrity, benchmark compilation, native formatting/clippy/tests/fuzz or property tests as applicable, all ABI builds, dependency verification and CodeQL. The opt-in measured evidence workflow is separate. A compiled harness or successful workflow with failed operation records is not a measured pass. Compare both engines on identical fixtures/quality and device; no percentage improvements without successful measured samples. Record review/exception for each gate; release qualification remains separate.
