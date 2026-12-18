# Phase 4 — Native Video Trimming (Rust stream copy)

## Status

**IMPLEMENTED (code) — NOT DEVICE-VALIDATED / NOT ACCEPTED / NOT RELEASED.**

Phase 4 adds a real Rust-native MP4 trim path (packet-level demux/remux stream copy)
on top of the existing Phase 2/3 runtime/ABI. It is **not** the production default.
Android/Media3 trim remains available and is the production default.

## What landed

- Native MP4 trim operation (`phase4_run_trim` / `phase4_copy_last_trim_result`) over versioned ABI.
- Kotlin/JNA bridge + `RustMediaEngine` TRIM support (MP3 remains supported).
- Stream-copy demux/remux: reads samples, selects keyframe-aligned start, copies encoded packets to a new MP4, rebases timestamps, finalizes output.
- Actual trim range reported by engine (`actualTrimStartMs`/`actualTrimEndMs`) and propagated through `MediaEngineResult` / manager.
- Manager-owned staging/validation/publication/cancellation unchanged.

## Not claimed

- No device/emulator runtime validation.
- No correctness/performance/thermal proof.
- No CI green/acceptance/legal approval.

## Experimental gate (default off)

Reuses the existing internal Rust engine gate (no UI):

- Enable: `adb shell run-as <applicationId> touch files/enable_rust_mp3_engine`
- Disable: `adb shell run-as <applicationId> rm -f files/enable_rust_mp3_engine`
- Optional pref (no UI): `watermelon_prefs` boolean `internal_rust_mp3_engine_enabled=true`

When enabled, `RustMediaEngine` is registered after `AndroidMediaEngine` (AUTO still picks Android). Explicit `RUST_NATIVE` selection can route supported MP4 trim requests to native stream copy; unsupported cases return structured errors (no silent transcode/fallback).
