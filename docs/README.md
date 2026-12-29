# Documentation index

Read the [release and validation record](release/README.md) for current status and exact-revision CI evidence. The following documents have distinct responsibilities; update the responsible document when behavior, evidence or a decision changes.

| Document | Authority |
|---|---|
| [Architecture](ARCHITECTURE.md) | Module boundaries, platform integration, Rust-only computational core |
| [Adaptive media engine](ADAPTIVE_MEDIA_ENGINE_PLAN.md) | Implemented processing and playback design, constraints, routing and settings |
| [Product and UI](PRODUCT.md) | Feature scope, interface behavior and design contracts |
| [Icon system](ICON_SYSTEM.md) | Asset geometry, rendering, palette and canonical roles |
| [Validation](VALIDATION.md) | Phase dispositions, acceptance gates, test scope and evidence rules |
| [Dependencies](DEPENDENCIES.md) | Build and runtime dependencies, supply chain and native provenance controls |
| [Audit](AUDIT.md) | Open or unverified technical, product and release risks |
| [Diagnostics](DIAGNOSTICS.md) | Local collection, privacy and recovery companion |
| [Release](release/README.md) | Distribution status, current CI and candidate sign-off |
| [Security and release runbook](security-release-runbook.md) | Operational security and signing procedures |
| [Third-party notices](../THIRD_PARTY_NOTICES.md), [licensing review](licensing/REVIEW_RECORD.md), [asset notices](licensing/ASSET_NOTICES.md) | Compliance and attribution records |

## Evidence records
- [Measured baseline](adaptive-media-engine/phase-0/BASELINE_RESULTS.md), [benchmark protocol](adaptive-media-engine/phase-0/BENCHMARK_METHODOLOGY.md), [device execution and coverage](adaptive-media-engine/phase-0/DEVICE_COMPATIBILITY.md).
- [Migration owner decisions](migration/decision-log.md), [historical cutover verification](migration/final-verification.md), [native artifact provenance](migration/native-artifacts.md), [historical JVM benchmark evidence](migration/baseline-benchmarks.md) and raw samples.
- [Candidate record](release/release-candidate-record.md), [MP3 device results template](release/mp3-device-validation.md), [Java-LAME provenance](release/java-lame-provenance.md), [subtitle network inventory](release/subtitle-network-inventory.md).

Superseded plans, phase handoffs, sprint reports and design snapshots are no longer maintained in the current tree. The [pre-consolidation documentation tree](https://github.com/SMozaff/Watermelon-MediaPlayer/tree/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs) is immutable historical evidence; use specific commit links for previous decisions, test matrices and results. Historical evidence is not current acceptance. Never regenerate Kotlin oracle data from Rust, invent device measurements, or infer release approval from a merge.
