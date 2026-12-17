# Phase 3 Handoff — Native MP3 Processing

This document tells a Phase 3 engineer how to implement real MP3 processing on top of the Phase 2 runtime without guessing.

## What Phase 2 provides

- Native session + state machine (`Session`, FFI handle): one terminal outcome, idempotent cancel/close.
- Versioned C ABI (`phase2_*`, v1) and Kotlin JNA bridge (`:rust-native-bridge`).
- Bounded chunk I/O pattern (`SourceHandle` read chunks; staging file write; no full-file buffer).
- SHA-256 utility for deterministic verification.
- Structured errors mapped to Phase 1 `MediaFailureCategory`.
- Panic containment at FFI boundary.

## What Phase 2 does NOT provide

- No MP3 encode/decode, no trim/remux, no compression, no FFmpeg. The test operation is only a bounded copy/inspect proof.

## How to add a real MP3 operation

1. **Define operation parameters** as a small struct (bitrate/sample rate/mode) — no JSON blobs for bulk data. Extend ABI with a new `phase2_run_mp3_*` function or a versioned command enum; bump ABI version if breaking.
2. **Input**: reuse `InputSource::Fd` for `content://` (Kotlin duplicates descriptor). Validate seekability if codec requires it; return structured `UnsupportedInput` when not seekable.
3. **Output**: write only to job-manager-provided staging path/fd. Never publish to MediaStore. Never overwrite/delete source.
4. **Cancellation**: poll `AtomicBool`/session cancel flag in codec loops and between chunks; return `NativeError::Cancelled`.
5. **Progress**: emit throttled progress (bytes/frames/percent when known; indeterminate otherwise) through a bounded sink; if adding FFI callback/poll, ensure no callback after close and no unbounded queue.
6. **Memory**: bounded buffers only; no whole-file decode buffers by default; document limits.
7. **Errors**: map codec failures to stable `NativeError` codes + Phase 1 categories; keep messages non-sensitive.
8. **Panic containment**: keep `catch_unwind` at every FFI entry point.
9. **Registration**: only after real operation passes host + Android contract tests, add a `RUST_NATIVE` adapter implementing `MediaEngine` (Phase 1 contract) behind explicit selection; keep `AUTO` selecting Android unless/until evidence supports promotion.

## Kotlin/Phase 1 integration

- `MediaWorkRequest` carries opaque `source.uri` (may be content://) and job-manager-allocated `stagingDestination` (`file://` / app-private). Engine must not publish.
- Bridge must run native work off main thread; propagate coroutine cancellation to `phase2_cancel_session`.
- Map `BridgeOutcome`/error codes to `MediaEngineResult` / `MediaFailureCategory` (see `error.rs` mapping).

## Tests required for Phase 3

- Rust host: golden MP3 output (byte-identical or defined tolerance) against known-good fixture; cancellation mid-encode; invalid input; disk-full/write-fail; panic containment.
- Kotlin JVM: parameter validation, error mapping, cancellation propagation, no production registration until validated.
- Android instrumentation: real content:// MP3 input, staging output, SHA-256/size checks, cancel/cleanup, repeated cycles, all ABIs load.
- Device: physical ARM + x86_64 emulator minimum; record evidence.

## Licensing / dependency decisions (unresolved)

- MP3 encoding library choice and license (LAME/L3 encoder implications) must be reviewed before shipping. Do not add codec dependency without license review and dependency verification updates.
- FFmpeg bundling is out of scope unless separately decided.
