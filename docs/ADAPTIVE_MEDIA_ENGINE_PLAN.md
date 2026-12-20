# Watermelon Adaptive Media Engine — Development Plan

**Status:** Phase 1 is merged (PR #106). The Phase 2 Rust runtime and bridge, Phase 3 experimental MP3 extraction (PRs #111 and #113), and Phase 4 experimental MP4 trimming (PR #115) are merged. Phase 5 native compression is implemented behind the internal Rust experimental gate (code/docs present), but **not validated, not accepted, and not released**: native downscaling, runtime compression validation, and formal acceptance remain outstanding. Phase 6 adaptive routing/settings/capability intelligence/controlled fallback is merged to main (PR #125) and not validated/accepted. Phase 7 experimental Rust native playback is merged to main (PRs #127, #128) and not validated/accepted/released; Media3 remains the production/default playback path and Rust native playback is gated default-off. The Rust engine remains gated off by default; Android remains the default. Merging does not constitute acceptance: Phase 0 measured and physical-device evidence and Phase 2–7 validation remain open. See phase records under [adaptive-media-engine/](adaptive-media-engine/).

**Prepared:** 2026-12-16.  
**Updated:** 2026-12-20 (Phase 6/7 recorded as merged to main; exact-head CI state at `6975839`, green after the remediation commits, noted in the phase records).  
**Repository:** [SMozaff/Watermelon-MediaPlayer](https://github.com/SMozaff/Watermelon-MediaPlayer).  
**Verified planning baseline:** `main` at `05429b6f09eeb476836db6b790f17914527500d8` (build-judge, CodeQL and dependency-submission checks passed on that SHA).  
**Primary audience:** Android phone and Android TV developers, reviewers, QA and release owners.

> This is a new **media-processing** initiative. It does **not** reverse or reinterpret the existing D-7/D-8 *Rust-only subtitle/synchronization-core* cutover. That historical runtime remains Rust-only and uses release/Git rollback. The proposed dual-engine switch applies to offline media tools, with native playback considered separately. This proposal also does not change the historical D-5 choice to retain the Java MP3 encoder at the time of the earlier migration; replacing it is a **new, separately validated change**, not an already-approved cutover.

## 1. Product decision and goals

Watermelon will support an **Android System** media-processing backend and a **Rust Native** media-processing backend, plus an **Automatic** selector. Users can prefer a backend globally or per operation, while compatibility checks prevent running one that cannot handle the selected input. A user can see which backend ran and why.

**Primary goals**

1. Improve robustness on low-memory Android TVs and older phones, including existing **minSdk 24 / Android 7.0** support.
2. Run video-to-MP3 conversion, fast trimming and quick compression using two independently testable backends.
3. Prefer hardware decoding/encoding when it actually helps; Rust may also access **Android NDK MediaCodec** and is **not synonymous with CPU-only software codecs**.
4. Provide native/software fallback for formats or device implementations that the system backend cannot handle, when safe and licensed to ship.
5. Keep output correct and recoverable: no damaged originals, false successes, duplicate publish or silent target-size misses.
6. Keep UI/navigation, output preferences, background jobs and user-visible results consistent across phone and TV.

**Non-goals for the first release:** a wholesale ExoPlayer replacement, bypassing protected DRM content, guaranteed speedups from rewriting Kotlin in Rust, reworking billing/entitlements, introducing network telemetry, or dropping a supported ABI.

## 2. Source-grounded current architecture

| Present component | Repo path | Current role |
| --- | --- | --- |
| Android application | `app/` | Navigation, settings persistence, permissions, DI/composition root, service setup and MediaStore output configuration |
| Playback | `playback-engine/` | Kotlin Media3 ExoPlayer controller, playback/session lifecycle |
| Offline tools | `media-tools/src/main/kotlin/com/watermelon/mediatools/` | `AudioExtractor`, `Mp3Encoder`, `VideoTrimmer`, `VideoCompressor`, output stores and `MediaJobManager` |
| Phone/TV UI | `ui-presentation/` | Compose screens, trim/compress controls, Jobs destination and settings |
| Existing Rust core | `rust/crates/core` | Subtitle/sync-oriented Rust algorithms; no full video codec engine yet |
| Existing Rust bridge | `rust/crates/ffi`, `app/.../migration/RustAdapters.kt` | UniFFI and JNA-backed adapters for migrated algorithms |
| Native binaries | `app/src/main/jniLibs/` | Currently packaged `arm64-v8a`, `armeabi-v7a`, `x86_64` |
| Existing quality gates | `.github/workflows/CI.yaml`, `migration-rust-parity.yml`, `migration-device-parity.yml` | Build/test/lint; parity; emulator validation |

Current media tools already have reliability work recorded in [the runtime audit](media-tools-runtime-audit.md), but **green compilation is not proof of working real-file exports**. Existing tools and low-end devices require a Phase 0 test baseline.

## 3. Target architecture and control boundaries

```text
Phone / Android TV Settings + Media Actions
                  |
       Adaptive Engine Router
   (operation + source + capabilities
        + preference + health)
           /                \
  Android System Engine     Rust Native Engine
    Media3/MediaCodec        Rust orchestration
                         + FFmpeg where licensed
                         + Android NDK MediaCodec
           \                /
          Shared MediaJobManager
      progress / cancel / result / history
                  |
   Verified staging -> atomic publish -> MediaStore
```

**Architecture rules**

- The **UI and Android platform integration** remain Kotlin/Compose: storage permissions, ContentResolver, TV D-pad, notifications, foreground service, device lifecycle and output publishing.
- The **Rust engine** owns its work queues, demux/remux, optional software codecs, buffer management and any native MediaCodec orchestration. Rust code does not become faster just because it is Rust.
- **No video-frame JSON across UniFFI.** Transfer small commands/status only; pass a descriptor or safe stream handle to native code and keep decoded frames and large PCM buffers in native memory or hardware surfaces.
- Introduce one `MediaEngine` capability and execution contract; adapt existing Kotlin tools behind `AndroidMediaEngine`, and add `RustMediaEngine` as a separate backend. Do not fork job histories or output-publishing implementations.
- Device capability detection must be **per codec/profile/resolution/operation**, not just Android version or chipset brand. Unsupported configurations return structured reasons.
- Playback has its own `PlaybackBackend` contract and a later independent gate. The stable Media3 player remains the default until native playback parity is measured.

### 3.1 Proposed contracts (names provisional)

| Type | Required fields / behavior |
| --- | --- |
| `MediaOperation` | `EXTRACT_MP3`, `TRIM`, `COMPRESS` (later optional `PLAYBACK`) |
| `EnginePreference` | `AUTO`, `ANDROID`, `RUST`; persisted globally and optionally overridden per operation |
| `EngineId` | `ANDROID_SYSTEM`, `RUST_NATIVE`; saved with each job |
| `CodecPath` | `HARDWARE`, `SOFTWARE`, `STREAM_COPY`, `UNKNOWN` |
| `EngineCapability` | Support status, reason, codec constraints, source properties, memory/thermal limits and fallback eligibility |
| `MediaWorkRequest` | URI/descriptor, operation parameters, preset, staging allocation, job ID, desired output format |
| `MediaWorkEvent` | Queued, running with progress, completed after validation, failed with classification, cancelled |
| `MediaJobRecord` | Requested engine, effective engine, codec path, attempt count, fallback reason, duration, output verification status |

Only the manager may own durable state transitions. Engines report events; the manager validates, publishes and records a **single terminal outcome**. Cancellation always wins over a late completion and must clean staging data.

### 3.2 Source, output and failure invariants

1. Input may be `content://`; never assume a MediaStore URI is a filesystem path. Use ContentResolver file descriptors or an explicitly verified native input adapter.
2. Create unique private staging paths per attempt. Source files are read-only by default; original deletion always requires existing user/system consent.
3. Validate output before publishing: nonempty content, expected container/codec, playable duration, trimmed range, audio continuity and output-size contract where requested.
4. Publish one final file through the existing output store. Failures remove incomplete results. A retry must not publish the first attempt's partial output.
5. Retry **only** on eligible codec/backend failures, with bounded attempts and a fresh staging file. Never retry a user cancellation, storage exhaustion, permission denial or a failure caused by the source being irreparably corrupt.
6. Manual preference chooses the preferred backend, not an unsafe override of unsupported formats. State exceptions to the user rather than silently switching.
7. No remote device fingerprint upload or crash telemetry by default. Local diagnostics can record only necessary technical details and remain privacy-conscious.

## 4. Development phases, PRs and gates

Phases are dependency ordered. Each stage is an independently reviewable PR or short set of PRs; stage completion requires **exact-commit CI plus the stage's stated device evidence**, not merely a merge.

| Phase / suggested PR | Work | Exit gate |
| --- | --- | --- |
| **0 — Baseline** | Test current Kotlin workflows on a fixture corpus; create benchmarking and compatibility register | Reproducible, source-labelled results across representative ARM/TV devices |
| **1 — Contracts / PR-01** | `MediaEngine` contract, Android adapter, engine registry, identity in job history | Android backend keeps prior behavior; routing/unit tests and CI green. **Implemented** in [`phase-1/`](adaptive-media-engine/phase-1/README.md) (owner exception for the open Phase 0 gate). |
| **2 — Rust runtime / PR-02** | `rust/crates/media-engine`, FFI commands, descriptor/stream boundary, native ABI packaging | Correct resource lifecycle and load tests on API 24+ ABI matrix |
| **3 — MP3 / PR-03** | Native decode/resample/downmix and MP3 encoder integration, stream writer | Output decodes and plays; mono/stereo/multichannel cases; cancellation passes |
| **4 — Trim / PR-04** | Packet-level demux/remux with keyframe policy, timestamps, rotation and audio sync | Correct requested/actual ranges; audio/video remain synchronized |
| **5 — Compress / PR-05** | Native codec selection, hardware MediaCodec path, configured software fallback | Correct profiles, output size/quality and bounded memory on target devices |
| **6 — Adaptive settings / PR-06** | Phone/TV controls, capability probing, route reasons, safe retry policy and local job diagnostics | Implemented in code (not validated). Auto/manual selection, persistence, TV navigation and fallback tests remain required for acceptance. |
| **7 — Native playback experiment / PR-07** | Local-video native playback prototype with separate player contract | A/V sync, seek, track, lifecycle, D-pad, PiP and device perf parity or keep experimental |
| **8 — Release hardening / PR-08** | Security, codec licenses, reproducible artifact provenance, size/performance review | Release-candidate evidence and explicit owner approval |

### Phase 0: mandatory fixture and benchmark baseline

**Execution workspace:** branch `phase-0/media-baseline-and-hardware-compatibility`, continuation PR #103. PRs #101 and #102 were merged before the Phase 0 gate was satisfied and are historical lineage, not acceptance.

**Current evidence package:** [`docs/adaptive-media-engine/phase-0/`](adaptive-media-engine/phase-0/PHASE_0_REPORT.md), including the formal [acceptance gate](adaptive-media-engine/phase-0/PHASE_0_ACCEPTANCE.md).

Use video/audio samples covering: H.264/AAC MP4; HEVC, MKV and other supported/unsupported containers; different keyframe intervals; VFR; portrait/rotation; multiple tracks; silent/no-audio clips; mono/stereo and multichannel; short and multi-hour files; broken metadata; interrupted/corrupt sources; free-space and permission errors. Use reusable, redistributable fixtures with checksums.

For each device/fixture/operation record exact model, API level, ABI, available codecs, input SHA-256, engine and actual codec path, monotonic processing/total time, max-observed PSS/Java/native heap, CPU/thermal state where available, output bytes/hash/validation result and structured failure reason. Preserve raw runs and repeat counts; label sampled memory as max-observed rather than exact peak. Compare on identical content instead of claiming arbitrary percentage speedups.

Media3 conversion evidence must not be overstated: `TRANSMUXED` is recorded as `TRANSMUX`; `STREAM_COPY` remains reserved for stronger packet/sample proof.

### Phase 1: contract-first integration (implemented)

Delivered on `phase-1/shared-media-engine-foundation` inside the existing `media-tools` module (no new Gradle module):

- `media-tools/engine/`: `MediaEngine`, `MediaEngineId`/preference/availability, `MediaWorkRequest` + fused operation parameters + `CompressionPreset`, `MediaEngineResult`, capabilities, events, `MediaEngineRegistry`, `MediaEngineSelector`, shared failure taxonomy, `AndroidMediaEngine` + cheap source probe;
- `MediaJobManager` now routes every job through the registry/selector while keeping the single lifecycle, staging, validation, publication and cancellation ownership; legacy `register`/`onCompleted`-style callbacks were removed;
- `MediaJob`/`MediaJobHistory` carry tolerant string provenance (`requestedEnginePreference`, `effectiveEngineId`, `processingPath`, `selectionReason`, `codecInfo`);
- `WatermelonApplication` is the only production composition root for engines; Trim/Compress view models call manager convenience APIs;
- a deterministic test-only `TestMediaEngine` proves routing and lifecycle without Media3 (JVM) and inline fakes cover publication/cancellation races (instrumentation).

Full contract, policy, persistence, test matrix and acceptance register: [`docs/adaptive-media-engine/phase-1/`](adaptive-media-engine/phase-1/README.md).

Phase 1 explicitly does not add a Rust adapter, does not register `RUST_NATIVE` in production, does not expose engine settings and does not retry across engines. Phase 0 physical-device/benchmark evidence remains outstanding and is tracked in the Phase 1 acceptance register.

### Phase 2: Rust build and bridge

Add a standalone `rust/crates/media-engine` crate, connected to the existing Rust workspace and supported bridge. Evaluate whether the existing UniFFI/JNA arrangement is suitable for high-frequency media callbacks; prefer a small native handle-based interface for hot paths. Verify descriptor ownership, Android looper interaction, JNI/NDK lifetimes, memory caps, panic containment, cancellation and ABI-specific build artifacts. Regenerate native libraries and generated bindings together, record SHA-256 provenance, and gate all supported ABI loads.

### Phase 3: video-to-MP3

Decode to a documented PCM format; convert sample rate/layout as necessary; encode true MP3 with a legally reviewable library; flush, validate MPEG frames and duration; publish to the configured Music destination. Compare results with the existing Android/Java-LAME tool on sound quality, memory and reliability. **Do not remove the Java encoder** until equivalence, licensing and release approval are satisfied.

### Phase 4: video trimming

Use stream copy for compatible containers and keyframe-aligned ranges; never imply frame precision without re-encoding. Respect timestamp/time-base transformations, multiple streams, codec parameter copying and fragmented/corrupt inputs. Retain the Media3 trim path for unsupported native cases. Surface actual resulting ranges to the user.

### Phase 5: compression

Probe encoder availability and exact profile/level/rate/size limits. Choose Android NDK MediaCodec hardware path when available and beneficial; otherwise consider carefully bounded software encoding. Keep presets and custom target size semantics consistent, avoid upscaling, validate real saved bytes, and reject invalid or larger-than-source output according to the product policy. Some devices cannot satisfy demanding presets; provide useful failure diagnostics rather than false success.

### Phase 6: adaptive routing and settings

Add Settings fields for `AUTO / ANDROID / RUST` globally and, optionally, separately for MP3, trim, compress, and experimental playback. Include an **automatic fallback** preference and a **device capability report**. Persist through existing `SettingsState` / `SettingsPersistence.kt`; expose accessible touch UI and D-pad-native `TvSettingsScreen.kt`. Automatic selection uses a deterministic policy based on capabilities and known local failures, with a final manual choice and clear displayed effective engine. No expensive on-start benchmark.

### Phase 7: native playback (separately gated)

Begin only after offline native operations are proven. Prototype local non-DRM playback. Measure A/V sync, seek/scrub, playback speed, repeat, track switching, subtitles, surface changes, rotation, PiP, HDMI/TV interaction and lifecycle recovery. The existing `playback-engine` Media3 implementation remains production default; native playback can ship as opt-in experimental only after direct device evidence.

### Phase 8: release acceptance

Review all bundled native codecs and build flags for LGPL/GPL obligations (including x264 restrictions), notices, source/binary redistribution obligations, security patch cadence and ABI packaging size. Confirm new native libraries and bindings originate from the same controlled build. Keep pre-existing security, diagnostics, release and dependency verification gates. Require owner sign-off before public cutover.

## 5. CI and device test plan

Extend existing workflows instead of replacing their verified gates.

- **Rust:** `cargo fmt --check`, clippy, unit tests, fuzz/property tests for parsers and packet boundaries, native build and golden-vector tests. Preserve frozen historical subtitle oracles untouched.
- **Android:** `:app:assembleDebug`, all module debug unit tests, Android lint, CodeQL, dependency integrity, migration parity and existing player regressions.
- **Media integration:** repeatable export fixtures; re-open outputs in a fresh decoder, inspect stream/time-base/size/duration, seek and play them; test cancellation before/after encoder startup and during MediaStore publication.
- **Device matrix:** at minimum actual ARMv7 low-memory phone/TV where available; ARM64 low-memory Android TV and phone; Android 7–10 and supported modern releases; x86_64 emulator for deterministic CI. Document any missing physical hardware rather than claiming coverage.
- **Performance gate:** compare native and system pipelines at identical input/resolution/quality; require correct output and no material regression in memory/crashes/thermal behavior. No blanket “Rust is faster” assertion.
- **Operational:** background/foreground transitions, process death, low-storage, permission changes, concurrent jobs and repeated retries. Always inspect the resulting file rather than treating a callback as proof of success.
- **Security and legal:** no secrets in logs; safe native memory ownership and crash recovery; audit native dependencies; preserve artifact provenance and legal notices.

## 6. Engine selector rules

Phase 1 implements the deterministic subset of these rules; the rest remain Phase 6 work.

1. Reject missing/unsupported source and incompatible engine/codec combinations before creating an output. *(Phase 1: `REQUEST_INVALID` / `UNSUPPORTED` capability before execution.)*
2. On `AUTO`, prefer a validated hardware-backed option where it provides an expected benefit; otherwise use the validated supported engine. *(Phase 1: registry order; no hardware scoring yet, and the Android engine does not claim a hardware path.)*
3. Honor `ANDROID` / `RUST` as **preferences** only when compatible and when users have opted into any automatic alternate-engine retry. *(Phase 1: explicit preference never silently falls back.)*
4. Limit fallback to one compatible alternate attempt by default. Record `attemptCount`, `fallbackReason`, `requestedEngine` and `effectiveEngine`. *(Phase 1: no cross-engine retry; requested preference, effective engine and selection reason are recorded in job history.)*
5. Cancellation is terminal; no fallback. Permission/storage errors are terminal pending user action. Invalid source data is not retried blindly. *(Enforced in Phase 1.)*
6. Never overwrite an original or publish two outputs from separate attempts. *(Enforced in Phase 1: single publisher, rollback on lost races.)*
7. The existing Rust-only **subtitle/sync** adapters are **outside this router** and retain D-8's no-Kotlin-fallback contract.

Implemented policy details: [`adaptive-media-engine/phase-1/SELECTION_POLICY.md`](adaptive-media-engine/phase-1/SELECTION_POLICY.md).

## 7. Implementation standards and checkpoints

Every PR includes: intended behavior and affected operations; explicit test cases and fixtures; resource/ABI implications; updated architecture/settings docs; current-commit CI evidence; before/after metrics if performance-related; failure and rollback instructions; and independent review. An implementation is not *accepted* until all mandatory checks pass on the same head SHA.

**Decision register (not yet approved as detailed technical implementation choices):**

| ID | Topic | Proposed default / question to settle |
| --- | --- | --- |
| AME-01 | User interface | Automatic default; allow Android/Rust per-tool preference |
| AME-02 | Fallback | Opt-in or clearly exposed automatic fallback; no retry on cancellation, permissions or storage |
| AME-03 | Native codec stack | Assess FFmpeg build flags, decoder coverage, distribution license and security updates |
| AME-04 | Hardware path | NDK MediaCodec for suitable hardware; confirm support by runtime inspection and physical devices |
| AME-05 | Delivery | Choose AAB ABI splits / optional codec packaging based on measured install-size impact |
| AME-06 | Playback scope | Media3 production default until independent native playback parity |
| AME-07 | Release criteria | Define representative physical device ownership and exact quality/performance thresholds |
| AME-08 | Historical decisions | Keep subtitle Rust-only D-7/D-8 and prior D-5 record intact; approve any future MP3 encoder replacement separately |

## 8. Implementation status of PR-01

**`PR-01: Media Engine Foundation`** is implemented (branch `phase-1/shared-media-engine-foundation`):

1. Operation/engine preference/capability/result models and an Android system adapter — done.
2. A deterministic selector with injectable capability provider and unit tests — done.
3. Job history extensions with backward-compatible serialization — done.
4. Test-only deterministic engine (not an advertised working native codec) — done.
5. Documentation of effective-engine reporting and failure/cancellation rules — done in [`phase-1/`](adaptive-media-engine/phase-1/README.md).
6. Existing build/test/lint gates — verified by the PR's exact-head CI; Phase 0 device evidence remains open.

**Explicitly excluded from PR-01 (still excluded):** replacing MP3/trim/compression algorithms, changing the subtitle Rust-only core, shipping FFmpeg, changing billing, or enabling experimental native playback.

**Next:** Phase 2 (Rust runtime/bridge) requires a separate PR and the deferred Phase 0 evidence it depends on.

## 9. Related authoritative documents

- [Current architecture](ARCHITECTURE.md)
- [Product/feature acceptance](PRODUCT.md)
- [Existing media-tools runtime audit](media-tools-runtime-audit.md)
- [Current documentation index](README.md)
- [Historical Kotlin-to-Rust migration decisions](migration/decision-log.md)
- [Historical Rust-only migration plan and evidence](migration/PLAN.md)
- [Native artifact provenance](migration/native-artifacts.md)
- [Release/validation gates](release/README.md)

**Truthfulness rule:** this document is a development plan, not evidence that a dual media engine exists or that MP3/trim/compression/device performance is already certified. Implementation phases and owner decisions must be tracked separately from historical completed migration evidence.
