# Phase 3 — Native MP3 Extraction (Rust)

## Status

**IMPLEMENTED (code) — NOT DEVICE-VALIDATED / NOT ACCEPTED / NOT RELEASED.**

Phase 3 adds a real Rust-native MP3 extraction path on top of the Phase 2 runtime/ABI.
It is intentionally **not** the production default. The existing Android/Java-LAME MP3
path remains the production default. The Rust engine is registered only when an internal
experimental gate is enabled (default off); when enabled it is reachable through the normal
engine registry/selection path (AUTO still selects Android first).

## What landed

- Real Rust MP3 extraction pipeline: source read (file path or transferred Android FD) ->
  container probe/demux -> audio decode -> PCM16 conversion/downmix/resample -> MP3 encode -> flush ->
  staging file output.
- Symphonia (vendored MPL-2.0 subset) for demux/decode (MP3/ISO MP4/AAC/PCM paths used).
- Shine (vendored LGPL-2.1-or-later C) for MP3 encoding.
- Versioned native ABI extension (`phase3_run_mp3_extract`, `phase3_copy_last_mp3_result`) that
  preserves existing Phase 2 stream ABI behavior.
- Kotlin/JNA bridge methods for MP3 extraction with the same descriptor ownership contract.
- `RustMediaEngine` (MP3-only) implementing the Phase 1 `MediaEngine` contract behind
  non-default registration.
- Manager-owned staging/validation/publication/cancellation/lifecycle unchanged.

## What is not claimed

- No device/emulator runtime validation executed in this session.
- No ABI-on-device load proof for the Phase 3 artifact in this session.
- No performance/quality equivalence claim vs Android/Java-LAME path.
- No legal approval for LGPL/GPL redistribution obligations.
- No Phase 0/Phase 2 acceptance closure.
