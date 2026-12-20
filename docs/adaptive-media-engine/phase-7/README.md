# Phase 7 — Experimental Rust Native Playback Engine

**Status:** Merged to main (PRs #127, #128); implemented code only — not validated, not accepted, not released. Media3 remains the production/default playback path. CI note (2026-12-20): the Rust workflow is green at `d3bcdaf`, while Android build-judge/CodeQL are red on an unresolved `settingsState` reference in `MainActivity.onStart` introduced by the Phase 7 settings wiring; a compile fix and Phase 6 selection-reason test updates are prepared in the working tree, pending CI re-verification.

## Scope

Phase 7 adds an experimental, local-only Rust native playback backend behind an explicit playback gate. It does **not** replace Media3, does **not** enable native playback by default, and does **not** add DRM, network telemetry, or parallel playback session ownership.

## What was implemented

- **Playback backend contract (P7-W01/W02):** `common-interfaces` adds `PlaybackBackendId/Preference/Availability/Status/Tracks` and a native playback bridge contract in `rust-native-bridge` (separate from Phase 2-5 job bridge).
- **Rust native playback runtime (P7-W03..W07):** `ndk_playback.c` implements a real Android playback shim using `AMediaExtractor` + `AMediaCodec` (video decoded to `ANativeWindow` when attached, audio decoded to PCM16). Host builds compile a stub so the crate still links. Rust FFI exposes create/prepare/attach/play/pause/seek/speed/snapshot/read-audio/release.
- **Kotlin native backend (P7-W08..W11):** `RustNativePlaybackBackend` owns the native session, polls snapshots, pumps native PCM into `AudioTrack`, and attaches/detaches video surfaces through JNI `ANativeWindow` helpers. `RustNativeSimplePlayer` mirrors state into a Media3 `SimpleBasePlayer` so the app keeps one authoritative MediaSession/player surface.
- **Service/controller integration (P7-W12..W14):** `WatermelonPlaybackService` selects the backend at runtime (default Media3; Rust only when explicitly selected and gate-enabled) and exposes the selected player through the existing MediaSession. `MainActivity`/`AppNavGraph` wire `PlaybackController` to either `PlaybackControllerImpl` (Media3) or `RustPlaybackController` (native backend). Video surface switches to a `SurfaceView` attached to the native backend when Rust playback is active.
- **Settings/UX gate (P7-W15/W16):** Settings add playback backend preference (`Auto`/`Media3`/`Rust Native (experimental)`) and an explicit "Enable experimental Rust playback" gate (default off). Settings are persisted independently from offline media-engine routing. TV settings include parity controls.
- **Safety defaults (P7-W17/W18):** default remains Media3; Rust native is unavailable unless gate is enabled and selected; failures are surfaced as playback errors and fall back to the Media3 path on service startup.

## Limitations / not claimed

- Not validated on physical devices/emulators in this environment (no Android SDK / no device run).
- Native playback is experimental: codec/device coverage, A/V sync tuning, track switching, subtitles inside native backend, and lifecycle edge cases need Phase 8 validation.
- Existing subtitle/sync core remains the app-owned subtitle system; native backend does not replace it.
- No DRM, no network playback telemetry, no CI weakening.

## Build/verification status (local)

- Rust: `cargo fmt --manifest-path rust/Cargo.toml` and `cargo check --manifest-path rust/Cargo.toml -p watermelon-media-engine` passed on host.
- Android/Gradle: not fully compiled locally because Android SDK/Android Gradle plugin resolution is unavailable in this environment (same known limitation as Phase 6). CI must be treated as the source of compilation truth.
