# Watermelon MediaPlayer

Proprietary Android media player for phones and Android TV. Kotlin/Jetpack Compose and Media3 provide the Android runtime; Rust provides the migrated computational algorithms through UniFFI/JNA.

**Status (2026-12-20): pre-production hardening; distribution HOLD.** Current source: [d3bcdaf](https://github.com/SMozaff/Watermelon-MediaPlayer/commit/d3bcdaf58b8d230a10874149220487b9371c810c) (2026-12-19); last full audit baseline: [7451ba2](https://github.com/SMozaff/Watermelon-MediaPlayer/commit/7451ba2a88018953ba9924ef53ca9dab0f50c999). Version 1.0.4, versionCode 6, minSdk 24, targetSdk 35, compileSdk 37, Java 17. Gradle and dependency versions are authoritative in the wrapper and version catalog. CI at d3bcdaf: Rust workflow green; Android build-judge and CodeQL red (unresolved `settingsState` reference in `MainActivity.onStart` from the Phase 7 wiring, plus one Phase 6 instrumentation assertion) — Android compilation must be treated as broken until fixed and re-verified; a compile fix plus Phase 6 selection-reason test updates are prepared in the local working tree, pending CI.

## Features
Local video library, folders, playlists, resume, playback queue, phone/TV controls, PiP, subtitle discovery and synchronization, optional OpenSubtitles search/download, tuner seek previews, VHS effects, trimming, compression, MP3 extraction and background media jobs. Implementation does not imply full device acceptance. Premium gates are temporarily disabled; real billing is not implemented.

## Development
Install JDK 17 and the Android SDK platform/build tools specified in CI.
```sh
./gradlew :app:assembleDebug
./gradlew :common-interfaces:test :app:testDebugUnitTest :playback-engine:testDebugUnitTest :library-storage:testDebugUnitTest :subtitle-engine:testDebugUnitTest :media-tools:testDebugUnitTest :ui-presentation:testDebugUnitTest
./gradlew lint
./gradlew :library-storage:connectedAndroidTest :ui-presentation:connectedAndroidTest
cargo test --manifest-path rust/Cargo.toml --workspace --all-targets
```
The app packages committed ARM64, ARMv7 and x86_64 native binaries. Follow the native build workflow when changing Rust or the binding; never mix independently generated binding and library sets. OpenSubtitles is optional and disabled without OPEN_SUBTITLES_API_KEY (Gradle property or environment variable); a compiled client key is extractable, not a secret.

## Documentation

- [Adaptive Media Engine roadmap (proposed)](docs/ADAPTIVE_MEDIA_ENGINE_PLAN.md): dual Android/Rust media-processing architecture and test/rollout gates; **not yet implemented**.

- [Architecture](docs/ARCHITECTURE.md)
- [Product and UI](docs/PRODUCT.md)
- [Audit and backlog](docs/AUDIT.md)
- [Built-in diagnostics](docs/DIAGNOSTICS.md)
- [Release and validation](docs/release/README.md)
- [Documentation index and historical evidence](docs/README.md)

Project-owned code and assets are proprietary. See [LICENSE](LICENSE), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [LICENSES](LICENSES/). LGPL java-lame compliance remains a distribution gate. BOUND is the development process reference: https://bound-method.github.io/.
