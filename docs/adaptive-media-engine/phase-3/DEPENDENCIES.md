# Phase 3 Dependencies & Provenance

## Rust-native MP3 path

| Component | Role | Source/provenance | License | Notes |
|---|---|---|---|---|
| Symphonia v0.5.4 subset (`rust/third_party/symphonia-*`) | Demux/decode (MP3, ISO MP4, AAC, PCM) | Vendored from https://github.com/pdeljanov/Symphonia v0.5.4 snapshot (cloned during implementation) | MPL-2.0 (`rust/third_party/SYMPHONIA.LICENSE`) | Minimal crates copied for offline deterministic build; no network fetch required at build time. |
| Shine (C snapshot) (`rust/crates/media-engine/third_party/shine/`) | MP3 encoder | Vendored from https://github.com/toots/shine (cloned during implementation; see copied COPYING) | LGPL-2.0 / LGPL-2.1-or-later per upstream COPYING | **Release compliance gate**: combined-work LGPL obligations must be reviewed before APK distribution (notices, corresponding source, relink/replacement rights as applicable). |
| `cc` crate (build dep) | Compiles vendored Shine C sources | crates.io via Cargo lock/build environment | MIT/Apache-2.0 (crate metadata) | Build-time only. |

## Existing Android MP3 path (retained)

| Component | Role | License | Notes |
|---|---|---|---|
| `java-lame` v3.98.4 | Existing production Java MP3 encoder | LGPL-3.0 | Remains default/production path; existing provenance record in `docs/release/java-lame-provenance.md`. |

## Security / supply-chain notes

- No FFmpeg bundling added.
- No prebuilt native MP3 binaries added to git by this phase.
- Cargo dependency graph changed; `cargo` checks were run locally for the Rust crate. Full Gradle dependency verification metadata / SBOM refresh was **not** run in this environment.
- Vendored Symphonia/Shine sources are included in-repo for auditability; keep provenance and license files with them.

## Legal/provenance TODO before release

- Complete LGPL review for Shine in the distributed Android combined work.
- Keep existing java-lame LGPL review obligations.
- Record exact upstream commit hashes/SHA-256 manifests for vendored snapshots in the release record.
- Run dependency verification/SBOM workflows on a connected CI runner.
