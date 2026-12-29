# Watermelon MediaPlayer

Proprietary Android media player for phones and Android TV. Kotlin, Jetpack Compose and Media3 provide the Android application; Rust implements the migrated subtitle/synchronization algorithms and experimental media-processing and playback backends.

**Pre-production — distribution HOLD.** See the [release record](docs/release/README.md) for the audited revision, evidence and outstanding acceptance gates. Android System and Media3 are the defaults; native media processing and native playback are experimental, separately gated, and default off.

## Features
Local video library, folders, playlists, resume, playback queue, phone/TV controls, PiP, subtitles and synchronization, optional OpenSubtitles lookup, tuner seek previews, VHS effects, trimming, compression, MP3 extraction and background media jobs. Availability in code does not establish device acceptance. Media tools are intentionally unlocked; real billing is not implemented.

## Development
Install JDK 17 and the Android SDK/NDK required by CI. Use the checked-in wrapper and strict dependency verification.
```sh
./gradlew :app:assembleDebug
./gradlew :common-interfaces:test :app:testDebugUnitTest :playback-engine:testDebugUnitTest :library-storage:testDebugUnitTest :subtitle-engine:testDebugUnitTest :media-tools:testDebugUnitTest :ui-presentation:testDebugUnitTest
./gradlew lint
./gradlew :library-storage:connectedAndroidTest :ui-presentation:connectedAndroidTest
cargo test --locked --manifest-path rust/Cargo.toml --workspace --all-targets
```
Follow the [dependency and native-build controls](docs/DEPENDENCIES.md) when changing Rust or the bindings. OpenSubtitles is optional and disabled if `OPEN_SUBTITLES_API_KEY` is absent; a compiled client key is extractable.

## Documentation
Start with the [documentation index](docs/README.md). Project author: Soheil Mozaffari (SMozaff). Project-owned code/assets are proprietary; see [LICENSE](LICENSE), [third-party notices](THIRD_PARTY_NOTICES.md) and [license texts](LICENSES/). Distribution requires compliance review, including Java-LAME and Shine. Development process reference: https://bound-method.github.io/.
