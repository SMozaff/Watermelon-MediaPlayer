# Architecture

Baseline 7451ba2a88018953ba9924ef53ca9dab0f50c999. Android-only product; no Slint UI or desktop target is present. Android shell, Media3 and Compose remain Kotlin. Rust-only refers to ten migrated computational implementations, not the entire application.

## Module graph
app depends on common-interfaces, playback-engine, library-storage, subtitle-engine, media-tools and ui-presentation. Each feature module depends on common-interfaces; ui-presentation additionally depends directly on media-tools. benchmarks depends on library-storage and common-interfaces. AppDependencies is the Activity-scoped composition root; WatermelonApplication owns process-scoped database and job services.

| Component | Responsibility |
|---|---|
| common-interfaces | Models, controller and repository ports |
| playback-engine | Media3 controller, session service, sleep timer |
| library-storage | MediaStore index, SQLite database V12, migrations and repositories |
| subtitle-engine | Sidecars, caching, providers and sync orchestration |
| media-tools | Trim, compression, MP3, output policy and background jobs |
| ui-presentation | Compose phone/TV screens, theme and ViewModels |
| app | Navigation, permissions, preferences, lifecycle, Rust adapter wiring |
| benchmarks | Startup/scroll benchmark compilation |

## Native boundary
rust/crates/core contains parsing, bidi, hashing, activity, correlation, consensus, drift, probe selection, speech and time mapping. rust/crates/ffi exposes UniFFI; uniffi-bindgen generates bindings. AppDependencies injects Rust adapters unconditionally; D-7/D-8 authorize removal of ten Kotlin ports and fallback. Rollback is Git/release only. Frozen Kotlin oracle: 10 files/39 cases; never regenerate from Rust. D-3 tolerance 1e-6 for derived floats, exact integers/hashes. JNA AAR and three ABI libraries are packaged in app/src/main/jniLibs. Native artifacts are not yet bit reproducible; Cargo.lock is not tracked at baseline.

## Improvement boundaries
Split AppNavGraph into feature graphs; keep Android platform services outside core; replace direct UI/media-tools coupling with ports as appropriate. Define cancellation and lifecycle ownership explicitly. Pin Rust resolution and toolchain and generate bindings/native outputs as one verified bundle. Preserve current playback and database semantics during refactoring.

## Proposed adaptive media-processing architecture (not implemented)

The approved **historical** D-7/D-8 Rust-only decision applies solely to the migrated subtitle/synchronization computational ports listed above; it does not prevent a **new** two-backend design for video processing. The proposed [Adaptive Media Engine plan](ADAPTIVE_MEDIA_ENGINE_PLAN.md) defines a Kotlin/Media3 system media-processing adapter, a new Rust native media-processing adapter, and a capability-based router with user preferences. The existing `MediaJobManager`, output publication and Kotlin/Compose phone/TV shell remain shared. This is a future implementation roadmap, **not an existing runtime feature**. Native video playback is an independent experimental phase and does not replace ExoPlayer by default.
