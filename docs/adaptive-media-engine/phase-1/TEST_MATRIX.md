# Phase 1 — Test Matrix

All tests below are part of the repository and run in the existing CI gates:

- `build-judge` → `:app:assembleDebug`, module JVM unit tests (including `:media-tools:testDebugUnitTest`), `lint`, interface and hardcoded-string gates;
- the `media-tools` instrumentation job → compiles and runs `:media-tools:connectedAndroidTest` on an API 34 emulator.

Exact-head CI is the authoritative pass/fail evidence: all listed gates passed on PR #106; see [PR checks](https://github.com/SMozaff/Watermelon-MediaPlayer/pull/106/checks). The Phase 0 current-engine benchmark job is intentionally skipped for non-Phase-0 branches. No Phase 0 device or benchmark claim is implied by these tests.

## JVM unit tests (fast, deterministic, no Media3/Android framework)

### `media-tools/src/test/kotlin/com/watermelon/mediatools/engine/MediaEngineContractTest.kt` — 19 tests

| Area | Proves |
| --- | --- |
| Request validation | valid MP3/trim/compression requests pass; blank job id, staging path, source; format/operation mismatch; bitrate range boundaries (31/0/-128/321/1000 rejected, 32/96/128/320 accepted); parameter/operation mismatch |
| Trim bounds | negative start, empty/reversed range, range beyond known duration, one-second tolerance, unknown duration |
| Target size | `<= 0` rejected, `> 0` accepted |
| Result helpers | zero-byte staging is not an output; `MediaCodecInfo.Unknown` is explicit |
| Tolerant parsing | engine id, preference and selection reason storage ids (unknown → null/`AUTO`) |
| Capability factories | `supported`/`unsupported`/`unknown` do not overclaim |

### `.../engine/MediaEngineSelectorTest.kt` — 14 tests

| Scenario | Proves |
| --- | --- |
| Invalid request | `REQUEST_INVALID`, no engine consulted |
| AUTO order | Android first, later engines not evaluated, `default_android` |
| Single candidate | `only_available_engine` |
| `UNKNOWN` capability | still selected, `capability_unknown_accepted` |
| `UNSUPPORTED` candidate | skipped with rejection evidence, next candidate selected |
| All unsupported / empty registry | `NO_COMPATIBLE_ENGINE` |
| Explicit preference | only that engine consulted; `EXPLICIT_PREFERENCE` |
| Explicit unregistered | `ENGINE_NOT_REGISTERED`, no silent fallback |
| Explicit unsupported | `NO_COMPATIBLE_ENGINE` |
| `availability != AVAILABLE` | skipped without probing |
| `evaluate` throws | treated as `UNKNOWN`, detail preserved |
| Duplicate identities | registration fails loudly |
| Registry lookup | identity-based, empty detection |

### `.../job/MediaJobManagerEngineTest.kt` — 17 tests

Real `MediaJobManager` state machine with a test-only fake engine and JVM-safe output store (publication failure paths):

- invalid request → `INVALID_REQUEST`, engine never evaluated/executed, history `FAILED`;
- empty registry → `ENGINE_UNAVAILABLE`;
- explicit Rust preference without registration → `ENGINE_UNAVAILABLE`, Android untouched, history reason `engine_not_registered`;
- unavailable engine → not evaluated/executed;
- engine throws `MediaEngineException` → category and message preserved, provenance recorded;
- zero-length staging → `OUTPUT_VALIDATION_FAILED`, never published, staging deleted;
- publication returns null → `OUTPUT_PUBLISH_FAILED`, staging deleted, history `FAILED`;
- cancellation → terminal exactly once, engine observes `CancellationException`, staging cleaned, one history record;
- late engine result after cancellation → cannot publish or resurrect, staging cleaned;
- engine provenance in history → `auto`/`android_system`/`default_android`, no invented processing path;
- trim validation rejects an unclipped 42 s export for a 1.5 s range;
- trim validation accepts a 1.48 s export and proceeds to publication;
- compression output not smaller than source → `OUTPUT_VALIDATION_FAILED`;
- target-size overshoot above 5 % → `OUTPUT_VALIDATION_FAILED`;
- progress normalization: null ignored, 42 kept, 250 clamped to 100, no fabrication;
- two concurrent jobs keep independent outputs, terminal states and history;
- request construction carries the operation, MP4 output format, source hints and `TRIM-` staging name.

### `.../job/MediaJobManagerHistoryTest.kt` — 6 tests

WM-403 history behavior after the engine refactor: running job not recorded until cancelled; engine failure recorded with reason; publication failure recorded; dismiss removes a live terminal job and a history-only record; cancelling a failed job preserves its terminal result; `clearHistory` does not cancel or drop live jobs.

### `.../job/MediaJobHistoryProvenanceTest.kt` — 5 tests

Persistence compatibility: provenance round-trip as stable strings; legacy document without provenance decodes; unknown future identifiers are preserved but never invented as enums; Phase 0 aliases remain source-compatible; history merge keeps the original timestamp and updates provenance fields.

### Existing tests kept green

`MediaFailureTaxonomyTest`, `MediaTransformEvidenceTest`, `CompressionOutputSizePolicyTest`, `VideoCompressorPlanTest`, `Mp3EncoderTest`, `MediaJobHistoryTest`, `TerminalTransitionTrackerTest`, `OutputNamingTest`, `OutputPathPolicyTest`, `JobOutputOpenerTest`, `JobsDeepLinkTest` — unchanged semantics; the two taxonomy/evidence tests only gained the explicit import of the functions that moved to the `engine` package.

## Instrumentation tests (API 34 emulator; real Media3/MediaCodec/MediaStore-free stores)

### `.../job/MediaJobEngineCompletionTest.kt` — 5 tests

The publishing half of the manager with a deterministic fake engine and a real `Uri`:

- successful extraction publishes exactly once, records engine/selection/path/codec/progress and history strings;
- trim completion records the measured range and asks about the original;
- compression completion reports the staged output size;
- target-size compression within tolerance completes;
- dismiss after completion removes the live job and the history record.

### `.../job/MediaJobCancellationRaceTest.kt` — 6 tests

Phase 0 cancellation invariants, re-expressed through the engine seam:

- cancel while publication is blocked → stays `Cancelled`, late publication rolled back, staging deleted;
- cancel after publish returns but before completion commit → rolls back the published URI;
- publication failure → `OUTPUT_PUBLISH_FAILED`, staging cleaned, no rollback;
- engine failure delivered after cancellation → cannot rewrite the terminal state;
- late engine result after cancellation → cannot publish; late bytes cleaned;
- cancellation before engine completion → engine cancelled, staging cleaned.

### `.../engine/VideoTrimInstrumentedTest.kt` — 9 tests

Phase 0 T1–T8 plus cancellation, driven through `MediaJobManager.trim(...)` + `AndroidMediaEngine` with real staging paths in `cacheDir`. Preserved assertions: container/codec identity, output duration within tolerance, audio/video sync, conversion evidence, no-audio handling, corrupt-source safety, source hash unchanged, cancellation leaves no output and no published URI.

### `.../engine/VideoCompressionInstrumentedTest.kt` — 6 tests

Phase 0 C1–C4, all presets, and cancellation, driven through `MediaJobManager.compress`/`compressToTargetSize` + `AndroidMediaEngine`. Preserved assertions: no upscaling, 1080p→480 short side for `SMALL_FILE`, portrait orientation, H.264/AAC contract, size policy (smaller-than-source, target tolerance), real encoder evidence, source hash unchanged, cancellation leaves no output.

### `Phase0MediaBenchmarkInstrumentedTest.kt` — 2 tests

The Phase 0 benchmark harness now composes `AndroidMediaEngine` + `MediaJobManager` instead of calling tool classes directly. The measured boundaries are unchanged: `Phase0Hooks` still mark invocation, coroutine-work start, processing, publication and terminal. MP3 uses `extractAudio`, trim/compression use `manager.trim`/`manager.compress` with `CompressionPreset.SMALL_FILE`. Harness self-check statistics are unchanged.

`Mp3ExtractionInstrumentedTest`, `DeviceCapabilityProfilerTest`, `MediaOutputInspectorInstrumentedTest`, `OutputFileStorePublicationTest` are unchanged and still exercise `AudioExtractor`/output storage directly.

## What is *not* covered

- No Rust engine exists, so no cross-engine parity, routing or fallback test exists.
- No user-facing engine settings exist, so no settings persistence test exists.
- Phase 0 physical-device benchmark evidence remains outstanding (see the acceptance register).
- `TestMediaEngine` lives in `src/test`, never in release artifacts; `connectedAndroidTest` uses its own inline fakes.

## Determinism notes

- JVM tests use `TemporaryFolder`, `CountDownLatch` and a 10 s `withTimeout`; no sleeps.
- Instrumentation cancellation races use latch barriers (`beforeTerminalCompletionCommit`, blocking publishers) instead of scheduler assumptions.
- Engine contract/selector tests are pure Kotlin and run in milliseconds.
