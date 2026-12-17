# Phase 3 Implementation Status / Requirement Matrix

## Scope boundary

- Phase 3 code implementation only. No acceptance/release claim.
- Android/Java MP3 (`AudioExtractor` + `Mp3Encoder`/java-lame) remains production default.
- `MediaJobManager` remains owner of validation/publication/cancellation/terminal state/history.

## Requirement matrix

| Requirement | Implementation | Status | Evidence / notes |
|---|---|---|---|
| Real Rust MP3 extraction (no mock/placeholder) | `rust/crates/media-engine/src/mp3.rs` demux/decode/PCM16 convert/downmix/resample/MP3 encode/flush/write staging; Shine encoder via C FFI | Implemented (code) | Not runtime-validated on device/emulator |
| Bounded memory | Per-packet decode, per-frame PCM buffer drain, incremental file writes | Implemented (design) | No memory benchmark run |
| Structured errors/cancellation | `NativeError` mappings + `phase3_*` result struct/status codes; cancellation checked between packets/frames and mapped distinctly | Implemented (code) | Not runtime-validated |
| `content://` support | `AndroidContentSourceBridge.runMp3` duplicates FD and transfers ownership; Rust reads owned FD via `SourceHandle` | Implemented (code) | Not device-validated |
| Staging-only output, manager owns lifecycle | Rust writes only provided staging path; Kotlin passes manager staging; manager still validates/publishes | Implemented (code) | Existing manager tests not run this session |
| Engine contract conformance | `RustMediaEngine` implements `MediaEngine` (evaluate/execute/capabilities/result/failure mapping) | Implemented (code) | No integration tests run |
| MP3-only truthful capabilities | `evaluate` returns supported only for `EXTRACT_MP3` + valid params; trim/compress rejected | Implemented (code) | No tests run |
| No silent cross-engine retries | No retry/fallback logic added in Rust engine/bridge; selection remains explicit manager/selector behavior | Preserved by design | Existing selector/manager behavior unchanged |
| Native engine behind internal gate, default off | `WatermelonApplication` registers Rust engine only when internal gate is enabled (`files/enable_rust_mp3_engine` or pref `internal_rust_mp3_engine_enabled`); Android remains first/default | Implemented | - |
| Preserve Android Java encoder & Android engine | No removal; Android path unchanged | Preserved | - |
| ABI versioning/consistency | `abi.rs` remains v2; `lib.rs` uses `abi::ABI_VERSION`; additive `phase3_*` exports added; Kotlin/JNA unchanged for v2 + new methods | Implemented | Existing Phase 2 Rust tests pass locally |
| No production fault injection | No fault-injection hooks added; existing code has none | Preserved | `rg` found no injection symbols |
| Preserve subtitle/sync native | No changes to subtitle/synchronization native modules | Preserved | - |
| Dependency/provenance/licensing docs | Vendored Symphonia/Shine with license files and Phase 3 docs/third-party notices updated | Implemented (docs) | Legal approval not obtained |

## Files added/changed (key)

- Rust: `rust/crates/media-engine/src/mp3.rs`, `ffi.rs`, `source.rs`, `error.rs`, `lib.rs`, `Cargo.toml`, `build.rs`, vendored `rust/third_party/symphonia-*`, `third_party/shine/*`
- Kotlin bridge: `rust-native-bridge/src/main/kotlin/com/watermelon/rustnativebridge/*` (+ fake updated)
- Engine integration: `media-tools/src/main/kotlin/com/watermelon/mediatools/engine/RustMediaEngine.kt`, `media-tools/build.gradle.kts`, `app/src/main/kotlin/com/watermelon/app/WatermelonApplication.kt`
- CI/docs: `.github/workflows/rust-native-media.yml`, `docs/README.md`, `docs/adaptive-media-engine/phase-3/*`, `THIRD_PARTY_NOTICES.md`

## Explicitly not done

- No test/benchmark/emulator/device execution beyond allowed local checks.
- No Phase 0/Phase 2 evidence closure.
- No release/legal signoff.
