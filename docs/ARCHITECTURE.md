# Architecture

Baseline d3bcdaf58b8d230a10874149220487b9371c810c (2026-12-19; prior audited baseline 7451ba2a88018953ba9924ef53ca9dab0f50c999). Android-only product; no Slint UI or desktop target is present. Android shell, Media3 and Compose remain Kotlin. Rust-only refers to ten migrated computational implementations, not the entire application.

## Module graph
app depends on common-interfaces, playback-engine, library-storage, subtitle-engine, media-tools, ui-presentation and diagnostics; playback-engine additionally depends on rust-native-bridge. Each feature module depends on common-interfaces; ui-presentation additionally depends directly on media-tools. benchmarks depends on library-storage and common-interfaces. AppDependencies is the Activity-scoped composition root; WatermelonApplication owns process-scoped database, job services and the media-engine registry/health/capability wiring.

| Component | Responsibility |
|---|---|
| common-interfaces | Models, controller and repository ports |
| playback-engine | Media3 controller, session service, sleep timer; experimental native playback backend (`nativebackend/`) |
| library-storage | MediaStore index, SQLite database V12, migrations and repositories |
| subtitle-engine | Sidecars, caching, providers and sync orchestration |
| media-tools | Trim, compression, MP3, output policy and background jobs; shared `MediaEngine` contract, Android/Rust engine adapters, registry, deterministic selector, engine health and routing policy |
| ui-presentation | Compose phone/TV screens, theme and ViewModels |
| app | Navigation, permissions, preferences, lifecycle, Rust adapter wiring |
| rust-native-bridge | JNI/JNA bridge to the Rust workspace, including the separate native playback bridge |
| diagnostics / diagnostics-companion | Local monitoring/report export and the recovery process |
| benchmarks | Startup/scroll benchmark compilation |

## Native boundary
rust/crates/core contains parsing, bidi, hashing, activity, correlation, consensus, drift, probe selection, speech and time mapping. rust/crates/ffi exposes UniFFI; uniffi-bindgen generates bindings. AppDependencies injects Rust adapters unconditionally; D-7/D-8 authorize removal of ten Kotlin ports and fallback. Rollback is Git/release only. Frozen Kotlin oracle: 10 files/39 cases; never regenerate from Rust. D-3 tolerance 1e-6 for derived floats, exact integers/hashes. JNA AAR and three ABI libraries are packaged in app/src/main/jniLibs. Native artifacts are not yet bit reproducible; Cargo.lock is not tracked at baseline.

## Improvement boundaries
Split AppNavGraph into feature graphs; keep Android platform services outside core; replace direct UI/media-tools coupling with ports as appropriate. Define cancellation and lifecycle ownership explicitly. Pin Rust resolution and toolchain and generate bindings/native outputs as one verified bundle. Preserve current playback and database semantics during refactoring.

## Adaptive media-processing seam (Phase 1 implemented)

The approved **historical** D-7/D-8 Rust-only decision applies solely to the migrated subtitle/synchronization computational ports listed above; it does not prevent a **new** two-backend design for video processing. The [Adaptive Media Engine plan](ADAPTIVE_MEDIA_ENGINE_PLAN.md) defines a Kotlin/Media3 system media-processing adapter, a future Rust native media-processing adapter, and a capability-based router with user preferences.

Phase 1 implemented the backend-independent seam inside `media-tools`: `MediaEngine`, `MediaWorkRequest`, `MediaEngineResult`, `MediaEngineRegistry`, `MediaEngineSelector` and `AndroidMediaEngine`, plus engine provenance in job history. `MediaJobManager` remains the single lifecycle/publication owner and every UI entry point goes through its convenience methods. The detailed record is in [docs/adaptive-media-engine/phase-1](adaptive-media-engine/phase-1/README.md).

Later phases extended this seam (all **implemented code only — not device-validated, not accepted**): Phases 2–5 added `rust/crates/media-engine`, `RustMediaEngine` (MP3/trim/compress) and the native playback runtime; production now registers `AndroidMediaEngine` first and `RustMediaEngine` second, with Rust available only behind the owner-controlled experimental gate (default off) and AUTO preferring Android when compatible. Phase 6 added user-facing engine settings (global preference, per-operation overrides, automatic-fallback toggle), capability/availability reporting, engine-health tracking and bounded controlled fallback in `MediaJobManager`. Phase 7 added the separately gated experimental playback backend (settings preference + experimental toggle, default Media3). Phase 0 physical-device and benchmark evidence remains outstanding. Native video playback is an independent experimental phase and does not replace ExoPlayer by default.
