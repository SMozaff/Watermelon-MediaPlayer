# Release and validation

**HOLD — 2026-12-10**, baseline 7451ba2a88018953ba9924ef53ca9dab0f50c999. App version 1.0.0 (versionCode 2), minSdk 24, targetSdk 35, compileSdk 37. No publication authorized.

## Evidence
- [Current build-judge](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/48236186452): all five jobs passed (interfaces/strings, debug build/unit/lint, V1–V12 migrations, player instrumentation, benchmark compilation).
- [Current CodeQL](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/48236186655): success, not proof of no vulnerabilities.
- [Earlier release candidate](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/48049501347): commit 9844bf22d9bbd7dcf53a9976ac6a505878e5f2ea; unsigned APK artifact present; signed job skipped.
- [Historical native cutover evidence](../migration/final-verification.md): Rust parity, frozen vectors, x86_64 ART and three ABI builds. Re-run on final candidate; not current physical-device evidence.

## Required gates
1. Resolve audit P0/P1 or record explicit accepted exceptions; verify strict dependencies, native lock/provenance, security alerts and applicable target SDK/distribution rules.
2. Complete [MP3 physical device](mp3-device-validation.md), TV/D-pad, accessibility/RTL, PiP, permission, jobs cancellation/timeout/low storage/restart, native ARM and package compatibility tests.
3. Review [subtitle network inventory](subtitle-network-inventory.md) and [java-lame provenance](java-lame-provenance.md); clear proprietary distribution obligations.
4. Choose immutable candidate tag; run all relevant Android, native, dependency and release gates on that exact revision. Record checksums and signing certificate.
5. Configure protected release environment and supply signing properties; dispatch signed release from tag. Verify installation of signed optimized artifact. Record owner Go/Hold in [candidate record](release-candidate-record.md). Publishing is separate.

Debug APK is for testing; unsigned release is not installable as a production distribution artifact. Release workflow does not publish. No device or signing evidence fabricated.
