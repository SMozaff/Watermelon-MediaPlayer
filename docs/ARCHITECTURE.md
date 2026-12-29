# Architecture

Android-only product (phone and TV). Kotlin/Compose owns platform integration and UI. Media3 is the stable playback and offline video-processing default. Rust-only applies to the ten migrated subtitle/synchronization computational ports, not the entire application.

## Module graph

The Activity-scoped composition root is `AppDependencies`; `WatermelonApplication` owns the process-scoped database, job services and media-engine registry/health/capability wiring. `app` depends on common interfaces, playback, storage, subtitles, media tools, presentation and diagnostics. Feature modules use common interfaces; presentation also depends on media-tools and playback uses rust-native-bridge. Benchmarks depends on library-storage and common-interfaces.

| Gradle module | Responsibility |
|---|---|
| common-interfaces | Shared models, controller/repository ports and playback backend contracts |
| playback-engine | Media3 controller, session service, sleep timer, experimental native playback backend |
| library-storage | MediaStore index, SQLite V12, migrations and repositories |
| subtitle-engine | Local sidecars/cache, provider registry and sync orchestration |
| media-tools | Shared media-engine contract, Android/Rust adapters, registry/selector, jobs and output policy |
| ui-presentation | Compose phone/TV screens, theme and ViewModels |
| app | Navigation, permissions, preferences, lifecycle, Rust adapter/composition wiring |
| rust-native-bridge | JNA/JNI native media bridges, including separate playback contract |
| diagnostics | Bounded local monitoring and report export |
| diagnostics-companion | Separate recovery APK, signature-protected access to persisted reports |
| benchmarks | Startup/scroll benchmark harness |

## Native boundary

`rust/crates/core` implements parsing, bidi, hashing, activity, correlation, consensus, drift, probe selection, speech and time mapping. `rust/crates/ffi` exposes UniFFI; uniffi-bindgen generates Kotlin bindings. The adapters are injected unconditionally for the migrated ports. [D-7/D-8](migration/decision-log.md) remove the old Kotlin implementations and fallback; rollback is Git/release only. The frozen Kotlin oracle (10 files, 39 cases) remains under [testdata/golden](../testdata/golden/README.md). D-3 requires 1e-6 tolerance for derived floating values, exact integers and hashes.

`rust/crates/media-engine` implements the separate experimental media runtime and playback bridge. These are not replacements for the migrated subtitle core. See [adaptive media engine](ADAPTIVE_MEDIA_ENGINE_PLAN.md) for execution ownership, gates, policy, ABI and codec boundaries. See [dependencies](DEPENDENCIES.md) for packaging and integrity.

## Engineering boundaries

Keep platform services and durable state outside computational code; descriptors and bounded buffers, not full media/frame JSON across FFI. Preserve database migration, output/source safety, single media-job lifecycle and single playback-session ownership. AppNavGraph modularization, direct UI/media-tools coupling, native provenance and lifecycle hardening remain [audit follow-ups](AUDIT.md).
