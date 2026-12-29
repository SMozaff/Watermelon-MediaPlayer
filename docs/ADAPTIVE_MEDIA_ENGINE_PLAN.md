# Adaptive media engine — current design

The earlier development plan has been implemented through Phases 1–7 at code level. For formal dispositions, exact-revision evidence and outstanding gates, see [Validation](VALIDATION.md); for release status, see [Release](release/README.md). Android System remains the standard media-tools backend and Media3 the standard playback backend.

## Processing contract and ownership

Phone and TV media actions call the convenience APIs of `MediaJobManager`. It snapshots immutable operation parameters and the routing policy, validates the request, allocates a unique staging path, selects an engine, executes one attempt at a time, validates output and owns publication/history/cancellation. Engines never publish, delete or overwrite the original, or maintain a parallel durable job state.

- `MediaEngine`, `MediaWorkRequest`, `MediaEngineResult`, registry, selector, typed capability/reason/failure models and job provenance are in media-tools. No Media3/MediaCodec types cross the shared engine contract; progress can be indeterminate.
- `AndroidMediaEngine` wraps AudioExtractor/Java-LAME, VideoTrimmer and VideoCompressor. Media3 reports conversion evidence: **TRANSMUX is not STREAM_COPY**. Unknown hardware classification stays unknown.
- The Rust engine uses a distinct versioned native ABI, opaque registry-backed session tokens, in-flight Arc ownership, panic-contained functions, bounded copy-out results/errors, stale/double-close rejection and cooperative cancellation. Kotlin duplicates/detaches the source descriptor; Rust adopts ownership even on error and releases it on exit. ABI v2 hardened resource lifetimes; v3 extended compression. Binding structs, exported symbols and native binaries must match.
- Output is staged privately, nonempty and independently validated before any final publication. Cancellation wins against late completion/publication; remove partial staging and roll back late publication. Record one terminal result and at most one final output. No automatic original deletion; require explicit user/system consent.

## Backend capability

| Operation | Android System (default) | Experimental Rust Native |
|---|---|---|
| MP3 | Android extractor/decoder, Java-LAME | Symphonia MP3/AAC/PCM decode + Shine encoding; mono/stereo output, multichannel downmix and rate conversion require validation |
| Trim | Media3 Transformer, actual conversion evidence | MP4 H.264/AVC and/or AAC stream copy; starts at sync sample, ends at sample boundary, returns actual range; not frame-accurate |
| Compress | Media3 Transformer, preset/target-size policies | NDK extractor/codec/muxer H.264/AAC transcode, API 28+, supported even dimensions/NV12, orientation 0/90/180/270; preserves source geometry |

Native trim rejects recognized edit lists, fragmented files, nonidentity display matrices, unsupported track layouts/codecs and unequal selected track offsets. Unknown boxes may be skipped; do not claim metadata preservation or verified A/V sync. Native compression rejects requests requiring downscale (no upscaling); downscaling remains incomplete. It uses shared bitrate/target-size planning, bounded one-pass work and 5% target-size tolerance with manager-level source/output size policy. Hardware claims require observed codec identity; API/platform support is not proof of export success.

No FFmpeg distribution, DRM bypass or speedup guarantee is approved by these implementations. Retain the Java encoder; replacing it is a separate owner decision and validation/compliance gate ([D-5](migration/decision-log.md)).

## Settings and routing (Phase 6)

`SettingsState` / `SettingsPersistence` persist policy in watermelon_prefs, read at submission (running jobs retain their snapshot).

| Preference key | Default | Values |
|---|---|---|
| mt_engine_preference | auto | auto / android / rust |
| mt_engine_mp3_override | inherit | inherit / auto / android / rust |
| mt_engine_trim_override | inherit | inherit / auto / android / rust |
| mt_engine_compress_override | inherit | inherit / auto / android / rust |
| mt_engine_auto_fallback | false | true / false |

Priority: explicit job preference → operation override (unless inherit) → global → AUTO. Missing/unknown stored values fall back to defaults. AUTO evaluates availability, experimental gate, health and request capability; compatible Android wins (`AUTO_PREFERRED_STABLE_ANDROID`). Rust AUTO only when Android is not compatible/known-safe and Rust is authorized and compatible (`AUTO_SELECTED_RUST`); unknown capability can be attempted only without a better supported choice. Explicit preference cannot bypass compatibility or native gate; disabled Rust reports structured unavailability (`NO_COMPATIBLE_ENGINE`, `experimental_gate_disabled`). No performance-score guessing.

Internal gate is off by default; `files/enable_rust_native_engine`, legacy `files/enable_rust_mp3_engine` or `internal_rust_mp3_engine_enabled` preference authorize internal testing. Settings do not bypass the gate. Phone and TV expose global/operation choices, fallback toggle, capability report, reset health and restore defaults. Capability report includes API/ABIs, RAM/thermal and codec inventory, ABI/library probe and bounded local health state; no full input decode, startup trial encoder, automatic benchmark or telemetry. Health records have recovery/reset and version invalidation. Job history retains requested/effective/initial backend, selection/fallback reasons, codec/path and attempt summaries with backward-compatible tolerant decoding.

### Controlled fallback

Default disabled. Only the manager may authorize a single alternate-engine attempt after a classified recoverable backend/codec initialization/availability or engine-specific format/encoder/muxer error. No retry on cancellation, permission denial, storage full, corrupt source, invalid request, publication failure, or unknown/ambiguous failure. Release failed attempt, record it, delete incomplete staging, re-evaluate alternate compatibility, create a fresh staging destination, run with the same parameters and validate before publication. No concurrent attempts, silent transcode, duplicate file or second terminal outcome.

## Native playback (Phase 7)

Separate `PlaybackBackend` contract and bridge; native runtime uses NDK extractor/codec, video to ANativeWindow and PCM16 audio to AudioTrack. Kotlin native backend owns session, snapshots, PCM pump and surface lifecycle. RustNativeSimplePlayer mirrors state into Media3 SimpleBasePlayer so the existing service retains one authoritative MediaSession/player. Preference Auto/Media3/Rust Native and separate experimental-playback toggle (off by default); Rust runs only when explicitly selected and enabled. Startup failures surface errors and use Media3 startup path. Offline media-engine preference does not select playback.

Native playback is local/non-DRM; codec coverage, A/V sync, track switching, subtitles, seek/speed, surfaces, PiP/TV and lifecycle parity are not device-accepted. Preserve the app-owned subtitle core and [D-7/D-8](migration/decision-log.md).

## Change control
Use the [validation gates](VALIDATION.md) and [release controls](release/README.md). Do not infer native performance from language choice, drop API/ABI coverage, or authorize license/distribution, FFmpeg or packaging changes without separately recorded review. Historical detailed phase contracts and work packages: [original phase records](https://github.com/SMozaff/Watermelon-MediaPlayer/tree/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine).
