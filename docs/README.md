# Documentation index

Current source snapshot: 697583968d59c057ae4274e5cd56c282e8a6a4fc, 2026-12-20. Source and exact-commit CI evidence supersede historical status reports. CI at this SHA: Rust workflow green; build-judge and CodeQL green (red at d3bcdaf on the Phase 7 `settingsState` compile error and one Phase 6 selection-reason assertion; remediated in 7027884, f139c9d, 6975839).


- [Adaptive Media Engine development plan](ADAPTIVE_MEDIA_ENGINE_PLAN.md): Phase 0 baseline/correctness evidence remains open; Phase 1 (shared engine contract, Android adapter, registry, selector, job-manager integration) is implemented and exact-head CI verified in PR #106, with no Phase 0 hardware evidence claimed. Phases 2–7 (Rust runtime/bridge, MP3, trim, compress, routing/settings, native playback) are implemented and merged to main but remain unvalidated/unaccepted.
- [Adaptive Media Engine Phase 0 evidence](adaptive-media-engine/phase-0/PHASE_0_REPORT.md): current Android pipeline inventory, deterministic fixtures, correctness tests, device profiler, benchmark methodology, acceptance gate and Phase 1 handoff.
- [Adaptive Media Engine Phase 1](adaptive-media-engine/phase-1/README.md): engine contract, selection policy, job-manager/persistence integration, test matrix and the recorded Phase 0 gate exception.

- [Adaptive Media Engine Phase 2](adaptive-media-engine/phase-2/README.md): Rust runtime/bridge for a bounded test operation (ABI v2). Safety remediation landed but acceptance remains incomplete pending exact-candidate CI/emulator/device evidence.
- [Adaptive Media Engine Phase 3](adaptive-media-engine/phase-3/README.md): real Rust-native MP3 extraction path (merged to main, PRs #111 and #113). Not validated, not accepted, not released; Android/Java-LAME MP3 remains the production default.
- [Adaptive Media Engine Phase 4](adaptive-media-engine/phase-4/README.md): native MP4 trim stream-copy path (merged to main, PR #115, stacked on Phase 3). Not validated, not accepted, not released; Android/Media3 trim remains the production default.
- [Adaptive Media Engine Phase 5](adaptive-media-engine/phase-5/README.md): experimental native compression path implemented behind the internal gate. Not validated/accepted; Android/Media3 compression remains the production default.
- [Adaptive Media Engine Phase 6](adaptive-media-engine/phase-6/README.md): engine preference routing, settings, capability/health diagnostics and controlled fallback merged to main (PR #125); not validated/accepted. Rust remains experimental and gate-controlled.
- [Adaptive Media Engine Phase 7](adaptive-media-engine/phase-7/README.md): experimental Rust native playback merged to main (PRs #127 and #128); not validated/accepted/released. Media3 remains the production/default playback path.

- [Architecture](ARCHITECTURE.md): module boundaries, native integration and persistence.
- [Product and UI](PRODUCT.md): implemented features and acceptance gaps.
- [Audit](AUDIT.md): prioritized defects and remediation.
- [Diagnostics](DIAGNOSTICS.md): local monitoring, report export, privacy and validation.
- [Release](release/README.md): gates and current evidence.
- [Migration decisions](migration/decision-log.md), [cutover evidence](migration/final-verification.md), [native provenance](migration/native-artifacts.md): historical authoritative records, not active plans.
- [Licensing](licensing/REVIEW_RECORD.md), [asset notices](licensing/ASSET_NOTICES.md), [security runbook](security-release-runbook.md): retain for compliance review.
- [Historical documents](archive/): superseded sprint, design and blueprint materials. Do not execute old instructions as current work. Historical migration evidence remains in its original paths to retain cross-links.

Update current documents when behavior changes; do not rewrite historical test evidence or owner decisions. No claim of release approval without exact candidate evidence.
