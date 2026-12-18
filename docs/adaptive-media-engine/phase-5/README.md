# Phase 5 — Experimental Native Compression (implementation snapshot)

Phase 5 native compression is implemented behind the existing internal Rust-native
experimental gate. This is **implementation/integration evidence only**: it is not
phase acceptance, device validation, performance validation, legal approval or
release approval.

## What is implemented

- `watermelon-media-engine` exports `phase5_run_compress` / `phase5_copy_last_compress_result`
  (ABI version **3**). The operation runs inline on the caller thread through the
  existing registry-backed session state machine, with cooperative cancellation,
  panic containment, structured `NativeError` codes and one terminal outcome.
- Android builds compile `third_party/ndk_compress.c` via the existing `cc` build step and
  link the platform `libmediandk` / `liblog` libraries. The shim performs a real
  `AMediaExtractor` → `AMediaCodec` decode → `AMediaCodec` encode → `AMediaMuxer`
  transcode. No rename, copy, mock or placeholder output is produced.
- Kotlin/JNA bridge has matching structs and result mapping; `RustMediaEngine` now reports
  `COMPRESS` capability and executes it. `AndroidContentSourceBridge` transfers a duplicated
  descriptor for `content://` inputs, so the native path accepts the same descriptor boundary
  as the existing MP3/trim operations.
- Production behavior is unchanged: `AndroidMediaEngine`/Media3 remains first in the registry,
  AUTO selection still picks Android, and there is no silent cross-engine retry.

## Conservative support boundary

This native path is deliberately narrower than the Media3 production compressor:

- Supported input intent: MP4/M4V with H.264/AVC video and optional AAC audio; output is
  MP4 with H.264/AAC.
- Geometry is preserved at the source resolution. Requests that would require a real
  downscale are reported unsupported instead of silently ignoring the resolution policy.
  Requests whose target short side is larger than or equal to the source short side proceed
  at source dimensions (never upscaled).
- Muxer startup holds at most one encoded buffer per track until all output formats are
  available. Decoder buffers with payload and EOS are forwarded together. Both changes
  are unverified on Android devices and remain subject to the deferred validation gate.
- Rotation must be 0/90/180/270 degrees; the value is passed to `AMediaMuxer_setOrientationHint`.
  Unknown rotation, unsupported codecs, unknown dimensions, non-even dimensions and codecs
  that cannot provide NV12 byte buffers fail with structured errors.
- The operation requires Android API 28 or later because `AMediaCodec_getInputFormat` and
  `AMediaCodec_getName` were added there. Those symbols are resolved with `dlsym` so the
  library still loads on the app's unchanged minSdk 24 baseline; direct calls on older devices
  report unsupported instead of failing library load. App capability checks also reject API < 28.
- Preset bitrates come from the shared `CompressionPreset` values. Target-size jobs reuse
  `buildTargetSizePlan`; the native layer validates a positive target, bounded one-pass work
  and final output size (5% tolerance), and the job manager still enforces the source/output
  size policy before publication.
- `used_hardware` is derived from observed `AMediaCodec_getName` values. Software codec
  names (`OMX.google.*`, `OMX.androw.*`, `c2.android.*`, `android.aac`) report false.
  The path is never claimed as hardware without that evidence.
- No second representation, sidecar, MediaStore write, source deletion/overwrite or durable
  job state. The engine writes only to the manager-owned staging file. The native shim opens
  staging without truncation, checks the opened inode against the source descriptor, and only
  then calls `ftruncate`; `O_NOFOLLOW` rejects a staging symlink race. Rust also checks path
  and descriptor aliases before the C call.
- Finalized output is reopened with `AMediaExtractor` and checked for exactly one AVC video
  track, the expected AAC audio track when the source has audio, no unknown tracks, and a
  duration within 10% of the source. Failures delete staging and return structured errors.

## Experimental gate (default OFF)

Register the Rust engine only for debug/internal validation:

```sh
adb shell run-as <applicationId> touch files/enable_rust_native_engine
```

Disable with:

```sh
adb shell run-as <applicationId> rm -f files/enable_rust_native_engine
```

The historical `files/enable_rust_mp3_engine` marker and the
`watermelon_prefs` boolean `internal_rust_mp3_engine_enabled=true` remain honored for backward
compatibility. Even when enabled, the Rust engine is registered after Android, so AUTO still
selects the production engine; only explicit RUST_NATIVE selection or direct registry use
reaches native compression.

## ABI compatibility

ABI version 3 adds Phase 5 functions and result fields. The Kotlin bridge's expected version
is updated to 3; mixing this library with an older bridge is rejected by
`RustNativeBridge.abiVersionChecked()`. Keep the Rust structs, exported symbols, JNA field
order and `BridgeOutcome.CompressDone` aligned when changing any of them.

## Dependencies, platforms and provenance

No new third-party dependency is introduced. The native path uses the Android platform NDK
media APIs already available through the pinned NDK r26d build; the existing supported ABIs
(`arm64-v8a`, `armeabi-v7a`, `x86_64`) and minSdk 24 are unchanged. The vendored Shine MP3
encoder remains confined to MP3 extraction. Licensing review and distribution approval for
the native compression path remain open owner decisions.

## Explicitly deferred

No tests, fixtures, benchmarks, emulator/device sessions or instrumentation were added or run
for this change. Host `cargo fmt`, `cargo check`, `cargo test` and `cargo clippy` outcomes are
recorded in the PR description. The following remain deferred and must not be reported as
passed: on-device transcode correctness, A/V sync/orientation verification, codec matrix,
hardware-path evidence, target-size accuracy, output playability across devices, ABI/JNA
layout validation on device, performance/battery measurements, CI workflow repair/acceptance,
dependency audit and formal legal review. Prior phase evidence gaps (Phase 0 device/benchmark,
Phase 2 bridge/device evidence, Phase 3–4 correctness/legal checks) also remain open.
