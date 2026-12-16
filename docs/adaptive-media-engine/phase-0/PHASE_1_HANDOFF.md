# Phase 0 — Phase 1 Handoff

This handoff contains facts Phase 1 may rely on **after** the Phase 0 acceptance gate allows progression. It does not authorize Phase 1 while `PHASE_0_ACCEPTANCE.md` remains blocked.

## Current media paths

### MP3
`URI/file → MediaExtractor → MediaCodec decoder → 16-bit PCM → Java LAME → MP3 staging → validation → MediaStore`

Facts:
- mono/stereo only;
- >2 channels are rejected;
- no Watermelon resampler/downmixer;
- source sample rate is used by Java LAME;
- output must validate as one `audio/mpeg` track;
- actual Android decoder component can be recorded;
- Java LAME is the current software encoder.

### Trim
`URI → Media3 clipping/EditedMediaItem → Transformer → MP4 staging → ExportResult evidence → validation → MediaStore`

Facts:
- `startsAtKeyFrame=true` is used only for an exact, indexed source sync sample;
- arbitrary non-keyframe starts are not falsely labelled keyframe-aligned;
- Media3 may transmux, transcode or mix track processing;
- Media3 `TRANSMUXED` is **not** packet-level stream-copy proof;
- current Phase 0 vocabulary reserves `STREAM_COPY` for stronger evidence;
- output naming is always MP4.

### Compression
`URI → source metadata → preset/target plan → Media3 Transformer → H.264/AAC MP4 → size policy → validation → MediaStore`

Facts:
- declared presets are BEST_QUALITY, BALANCED, SMALL_FILE, SHARE_READY;
- requested video MIME H.264, audio MIME AAC;
- encoder fallback disabled;
- resize is performed only when source metadata proves a downscale;
- unknown dimensions do not trigger an unverified resize;
- known-source output >= input is rejected;
- target-size overshoot above 5% is rejected.

## Job invariants Phase 1 must not regress

1. exactly one terminal state: `Completed`, `Failed` or `Cancelled`;
2. terminal state cannot be rewritten by a late callback;
3. cancellation can win after publish returns but before completion commits;
4. late published output is rolled back when cancellation wins;
5. processing success is insufficient without output validation and publication success;
6. successful job produces exactly one published output;
7. failed/cancelled job produces zero published outputs;
8. original source is not modified/deleted by failure, cancellation, retry or rollback;
9. staging is unique and private;
10. structured failure categories are retained;
11. no telemetry/device-identifier upload is introduced by the profiler/benchmark path.

## Fixture catalog

Canonical files:
- `tools/media-fixtures/generate.sh`;
- `tools/media-fixtures/verify.py`;
- `testdata/media/manifest.json`;
- `testdata/media/SHA256SUMS`.

The catalog covers H.264/AAC, HEVC/AAC, Matroska, multiple frame rates, VFR, rotation, portrait, GOP variants, mono/stereo/5.1, multiple audio tracks, no/silent audio, audio-only and invalid/corrupt inputs.

Future Android/Rust comparisons must use the same fixture IDs/checksums unless a deliberate fixture-version change is recorded.

## Benchmark schema and methodology

Canonical methodology: `BENCHMARK_METHODOLOGY.md`.

Future engines must preserve:
- monotonic timing;
- exact commit/device/fixture identity;
- raw failures;
- warm-up flag;
- repeat count;
- max-observed memory terminology;
- CPU/environment capture where available;
- actual codec/encoder component evidence;
- machine-readable raw and summary artifacts.

Do not compare a Rust result generated under different fixture parameters/device state as if it were directly comparable.

## Device capability schema

Keep the four truth levels separate:
- ADVERTISED;
- INITIALIZED;
- SUCCESSFULLY_PROCESSED;
- BENCHMARKED.

Do not convert advertisement into processing proof.

API <29 hardware/software/vendor classification may remain unknown.

## Failure taxonomy

Phase 1 must preserve or explicitly migrate:
`SOURCE_NOT_FOUND`, `SOURCE_UNREADABLE`, `SOURCE_UNSUPPORTED`, `SOURCE_CORRUPT`, `NO_AUDIO_TRACK`, `UNSUPPORTED_PCM_FORMAT`, `UNSUPPORTED_CHANNEL_LAYOUT`, `CODEC_UNAVAILABLE`, `CODEC_INIT_FAILED`, `TRANSFORM_FAILED`, `ENCODER_FAILED`, `MUXER_FAILED`, `OUTPUT_VALIDATION_FAILED`, `OUTPUT_PUBLISH_FAILED`, `PERMISSION_DENIED`, `STORAGE_FULL`, `CANCELLED`, `UNKNOWN`.

A future engine may add detail but must not reduce a known structured failure back to a false success.

## Known limitations Phase 1 must understand

- Media3 conversion evidence is coarser than packet-level stream-copy proof.
- Pre-API-29 hardware/software codec flags are not authoritative through current public platform fields.
- Sampled memory is a max-observed value, not an exact peak.
- Emulator performance is not physical ARM/TV performance.
- Physical hardware acceptance remains mandatory under the canonical plan.

## Phase 1 entry condition

Do not begin production Phase 1 architecture merely because this document exists.

Read `PHASE_0_ACCEPTANCE.md`:
- `PHASE 1 READY` permits normal progression;
- `PHASE 1 CONDITIONALLY READY` means only external physical evidence remains;
- `PHASE 1 BLOCKED` prohibits treating the baseline as accepted.
