# Technical and product audit — 2026-12-10

Baseline 7451ba2a88018953ba9924ef53ca9dab0f50c999. Static review of repository tree, selected source/configuration files and GitHub Actions; no local clone (DNS unavailable), physical device, screenshot session or fresh test execution. Findings distinguish observed code from conditional runtime risk. No production authorization.

| ID | Priority | Finding / evidence | Acceptance |
|---|---|---|---|
| A01 | P0 | LGPL java-lame distribution review pending; docs/release/java-lame-provenance.md | Approved compliance or approved replacement |
| A02 | P0 | Signed job skipped on RC 48049501347; release owner evidence incomplete | Signed immutable candidate, cert/checksum, explicit Go |
| A03 | P1 | MediaJobService.kt:46–49 lacks Android 15+ dataSync timeout handling | timeout cancellation, cleanup, terminal status regression |
| A04 | P1 | Rust correlator.rs:27–56 allocates candidate Vec without upper bound and uses unchecked signed offset arithmetic | checked arithmetic, bounded work, invalid/extreme input tests |
| A05 | P1 | No tracked rust/Cargo.lock; parity/native workflows generate it, native binaries differ between rebuilds | reviewed lock/toolchain, --locked, provenance + matched binding/library bundle |
| A06 | P1 | OpenSubtitlesProvider.kt:121–125,163–171 catches Exception including cancellation | preserve CancellationException, cancellation tests |
| A07 | P1 | 54 hardcoded string baseline, partial RTL/localization | resource extraction and real RTL/TV/accessibility tests |
| A08 | P1 | Real billing absent; unused upsell plumbing remains; tools deliberately unlocked | decide launch model; remove dead gating or implement verified entitlements |
| A09 | P1 | Physical MP3/TV/accessibility/job lifecycle and privacy evidence pending | complete actual device matrices and privacy review |
| A10 | P2 | AppNavGraph.kt ~970 lines; UI depends on media-tools | feature graphs, narrow contracts, regression coverage |
| A11 | P2 | WatermelonTunerSeekBar.kt:266–290 creates retriever per preview; API <27 full frame | bounded decoding/cache, latency and memory measurements |
| A12 | P2 | FolderListItem.kt list icons vs grid thumbnails; Glass legacy tokens | explicit design choice and measured contrast/focus |
| A13 | P1 | Native ABI tests historical x86_64 emulator only; current CI not all native checks for every change | ARM physical soak, ABI packaging and 16KB compatibility checks |
| A14 | P1 | Historical context reports exposed GitHub token; revocation not verified | owner confirms revocation/rotation, scans history; no token reproduced |
| A15 | P1 | OpenSubtitles API key embedded in BuildConfig; default blank | choose provider-approved credential model; no secret assumption; privacy disclosure |
| A16 | P2 | Exported MainActivity accepts explicit Jobs intents; no implicit filter does not authenticate caller | validate external intents and test malformed input |

Latest main build-judge 48236186452 all five jobs passed; CodeQL 48236186655 succeeded. RC 48049501347 at 9844bf2 unsigned job passed, signed skipped. Native parity and dependency workflows are path-filtered/manual or scheduled; do not imply all ran at HEAD. Benchmarks compile, not performance sign-off. Historical token issue, branch protection, earlier correlator tie/NaN questions remain to verify; do not assume resolved.

Recommended sequence: release/legal and credential gate; Rust bounds and native supply chain; lifecycle/cancellation; localization/accessibility and device acceptance; modular refactor; commercial product decision; exact candidate verification. No source fixes included in documentation-only change.
