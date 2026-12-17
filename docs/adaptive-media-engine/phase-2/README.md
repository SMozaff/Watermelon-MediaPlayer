# Phase 2 — Rust Media Runtime & Android Bridge

## Scope

Phase 2 delivers the native runtime/bridge infrastructure for the Adaptive Media Engine program. It does **not** deliver production MP3 conversion, trimming, compression, FFmpeg distribution, playback, or a user-facing Rust engine selection.

Delivered in this phase (code in this branch/PR):

- `rust/crates/media-engine` (`watermelon-media-engine`): host-testable Rust runtime crate.
- Versioned C ABI (`phase2_*` symbols, ABI version 1) for Kotlin/JNA bridge.
- Session state machine (Created → Running → Succeeded/Failed/Cancelled → Closed) with idempotent cancel/close and one terminal outcome.
- Bounded-chunk test operation (stream inspection/copy + SHA-256) that reads via a native handle/fd and optionally writes only to an authorized staging path. No full-file buffering; no production media codec claim.
- Structured error model with stable codes and Phase 1 `MediaFailureCategory` mapping.
- Panic containment at the FFI boundary.
- Kotlin bridge module `:rust-native-bridge` (JNA port + facade + JVM fakes/tests). Test-only; **no production `RUST_NATIVE` registration**.
- Host tests (Rust) and JVM unit tests (Kotlin bridge contract). CI workflow for host + ABI cross-build checks.

Not claimed as passed: Android emulator/device load, `content://` instrumentation, ABI-on-device execution, physical ARM/TV evidence, Phase 0 physical measurements.

## Status

**IMPLEMENTATION COMPLETE — DEVICE/EMULATOR ACCEPTANCE PENDING** (see `PHASE_2_ACCEPTANCE.md`).

## Documents

- [RUNTIME_ARCHITECTURE.md](RUNTIME_ARCHITECTURE.md)
- [BRIDGE_CONTRACT.md](BRIDGE_CONTRACT.md)
- [RESOURCE_OWNERSHIP.md](RESOURCE_OWNERSHIP.md)
- [BUILD_AND_PROVENANCE.md](BUILD_AND_PROVENANCE.md)
- [TEST_MATRIX.md](TEST_MATRIX.md)
- [KNOWN_ISSUES_AND_DEFERRED_VALIDATION.md](KNOWN_ISSUES_AND_DEFERRED_VALIDATION.md)
- [PHASE_2_ACCEPTANCE.md](PHASE_2_ACCEPTANCE.md)
- [PHASE_3_HANDOFF.md](PHASE_3_HANDOFF.md)

## Canonical references

- Roadmap: `../../ADAPTIVE_MEDIA_ENGINE_PLAN.md`
- Phase 1 contract: `../phase-1/ENGINE_CONTRACT.md`
- Native artifact notes: `../../migration/native-artifacts.md`
