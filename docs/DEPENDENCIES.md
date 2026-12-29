# Dependencies and build integrity

Source inventory at the audited revision in [Release](release/README.md). Version catalog, build manifests, lockfile, verification metadata and resolved CI artifacts are authoritative; this document does not claim that every dependency is current, vulnerability-free or release-approved.

## Build and runtime

| Dependency | Pinned declaration / role |
|---|---|
| JDK 17; Gradle 9.7.1 | Android/JVM build; checked-in wrapper SHA-256 |
| AGP 9.4.0; Kotlin 2.4.10 | Android/Kotlin toolchain |
| Compose BOM 2026.08.00; Navigation Compose 2.10.0 | UI/navigation |
| Media3 1.11.0 | Playback/session/Transformer/muxing/effects |
| Coil 3.6.1 | Media thumbnails |
| Coroutines 1.11.0; Serialization 1.11.0 | Async and JSON |
| Ktor 3.5.2 | Optional subtitle network client |
| Lifecycle 2.8.7; DataStore 1.1.1 | Runtime state |
| Java-LAME v3.98.4 | Production MP3 encoder, JitPack |
| JNA 5.19.1 Android AAR; UniFFI 0.29.5 (Cargo.lock) | Generated Kotlin/native binding |
| Rust workspace | core (regex/serde/serde_json), ffi, uniffi-bindgen, media-engine (log 0.4.35, vendored codecs, cc 1.14.0 build dependency) |
| Symphonia v0.5.4 subset | Vendored demux/decode; MPL-2.0 |
| Shine vendored C snapshot | Experimental MP3 encode; LGPL obligations per upstream COPYING |
| Vendored mp4 0.14.0 | Native MP4 demux/remux; MIT (vendored Cargo.toml and LICENSE); confirm exact upstream snapshot |
| Android NDK media APIs | Experimental compression/playback platform APIs; no added FFmpeg bundle |

Authoritative inputs: [Gradle catalog](../gradle/libs.versions.toml), [wrapper](../gradle/wrapper/gradle-wrapper.properties), [settings](../settings.gradle.kts), [verification metadata](../gradle/verification-metadata.xml), [Cargo workspace](../rust/Cargo.toml), [Cargo.lock](../rust/Cargo.lock), [native media crate](../rust/crates/media-engine/Cargo.toml). The lockfile is tracked; the earlier finding that it was absent is superseded. Do not equate presence with proof that all CI builds use --locked.

## Provenance and release safeguards

- Gradle repositories are centrally controlled (Google, Maven Central, JitPack; plugin portal for plugins); wrapper checksum and strict artifact verification must not be bypassed. See [Java-LAME provenance](release/java-lame-provenance.md).
- Vendored Symphonia from https://github.com/pdeljanov/Symphonia and Shine from https://github.com/toots/shine; preserve their license files/source notices. Record exact upstream commits/checksums, build flags, corresponding-source/relink obligations, and review the vendored mp4 crate. See [third-party notices](../THIRD_PARTY_NOTICES.md) and [licensing review](licensing/REVIEW_RECORD.md). Inclusion behind a disabled runtime gate does not waive distribution obligations.
- Package ARM64, ARMv7 and x86_64; verify 16KB compatibility and loading on the exact candidate. Keep generated UniFFI binding and its native libraries from the same controlled build, and the media-engine ABI bridge and native exports in sync. [Historical artifact provenance](migration/native-artifacts.md) is not evidence that newer libraries carry the same hashes; verify current packaging/SHA256SUMS and new artifact metadata.
- Native outputs previously differed by bytes between rebuilds; do not claim bit reproducibility. Record Rust toolchain, NDK, lockfile, compiler/build flags and checksums for each exact candidate.
- Run dependency-integrity, Rust-native-media, migration parity/ABI/ART, build-judge and CodeQL on applicable candidate inputs, verify SBOM/alerts and legal review. Path-filtered or historical runs do not establish candidate integrity. CodeQL success alone is not an all-dependency vulnerability audit.

## Open dependency decisions
Java-LAME remains the production encoder under D-5; any replacement requires output equivalence, separately reviewed legal obligations and owner approval. Complete reviewer decisions on Java-LAME LGPL-3.0, Shine LGPL, MPL source notices, vendored snapshot provenance, and signed package contents. Do not modify dependency resolution or add codecs solely to close a documentation item.

Historical Phase 3 dependency inventory: [original provenance note](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-3/DEPENDENCIES.md).
