# Phase 6 Deferred Validation

The following were not executed in this implementation task and remain required before acceptance claims:

- Unit tests for policy resolution, selector decisions, fallback eligibility, and history compatibility.
- Instrumentation/device tests for MP3/trim/compress routing on real files across ARM64/ARMv7/x86_64 and API 24+.
- Verification that Rust gate cannot be bypassed by settings selection.
- Verification of fallback staging cleanup, single-output publication, and cancellation-wins under races.
- Verification of engine health degradation/recovery/reset behavior.
- TV D-pad accessibility/focus pass.
- Performance/memory/thermal measurements.
- Security/dependency/license audits and release hardening.
