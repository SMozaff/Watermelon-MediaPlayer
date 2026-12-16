# Product and UI

Current implementation: local video playback, library/folders/playlists, resume, phone/TV screens, PiP, sleep timer, subtitles including online OpenSubtitles (requires key), automatic sync, tuner, VHS, trim/compress/MP3 and jobs. Features are not claimed device-certified.

The product is proprietary with intended premium features. Current media tools are intentionally unlocked; TrimScreen and CompressScreen ignore premium parameters, and the retained upsell dialog has no purchase flow. Decide free launch vs real entitlement/billing before re-enabling restrictions.

Compose semantic Glass roles are theme-aware; legacy raw dark tokens remain. Glass is translucency, not true backdrop blur. Preserve tuner seek, Tetris sizing/defaults, queue, indexing and playback. PR #53 is merged. Folder grid has representative thumbnails; list uses icons; confirm intended parity instead of silently changing it.

## Acceptance gaps
- 54 baseline hardcoded-string hits including TV playlists; extract resources and test Persian/Arabic RTL, mixed-script text and pluralization.
- Tuner canvas height 40dp; verify effective touch target, TalkBack actions, large text and contrast. Native preview extraction per position needs profiling, especially API 24–26 unscaled frames.
- Validate phone portrait/landscape, PiP, rotation, process recreation, permission changes and media deletion.
- Validate TV D-pad focus, back navigation, overscan, large text and 1080p/4K rendering independently of phone design.
- Run real findability study and capture accessibility and device results; no visual acceptance is claimed by static review.

## Proposed dual-engine media tools (not released)

An [Adaptive Media Engine development plan](ADAPTIVE_MEDIA_ENGINE_PLAN.md) proposes Android System and Rust Native backends for MP3, trimming and compression, with an Automatic/default selector, optional per-operation override and careful fallback policy. The roadmap retains existing Android 7/API 24 coverage, TV D-pad settings and rigorous real-media output validation. It does not claim that Rust media codecs or dual-engine settings already ship. Existing media-tools reliability and physical-device limitations remain tracked in [the runtime audit](media-tools-runtime-audit.md); premium gating remains a separate future product decision.
