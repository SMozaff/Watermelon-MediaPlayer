# Product and UI

Phone and Android TV are supported targets. Feature scope: local video playback; folders, library, playlists and resume; queue, PiP and sleep timer; sidecar/cached subtitles, explicit optional OpenSubtitles lookup and synchronization; tuner seek previews and VHS; trim, compress, MP3 extraction and background jobs. Implementation is not device certification. See [Validation](VALIDATION.md).

Media tools are intentionally unlocked; real purchase/entitlement flow is absent. Decide free launch or verified billing before re-enabling restrictions. Experimental media-engine and playback controls follow the [engine contract](ADAPTIVE_MEDIA_ENGINE_PLAN.md).

## Interface contracts

- Native Compose screens, real media and state. Preserve destinations, back-stack restoration/folder reset, loading/error/empty states, sort/filter, playback queue, selection, sizing/pinch, Tetris/list/grid and playlist actions. Search filters discovery results, not the underlying sorted playback queue; batch selection applies to visible IDs. Maintain stable identity/focus and clear/no-match states.
- Cinematic brand direction: carbon/ink hierarchy, red signature accent, framed thumbnails, labelled navigation and coherent mini-player. Keep list folder icons versus grid representative thumbnails unless a separate design decision changes it. Preserve all player callbacks, tuner release-only seek and preview semantics, transport/queue, lock accessibility action, gesture speed/hold, aspect/orientation and subtitles.
- Material3 semantic Glass roles follow theme; legacy raw colors remain for compatibility. Glass is translucency, not true backdrop blur. Preserve 4dp spacing and 0–14dp shape scale; target 48dp touch / 64dp TV focusable surfaces, visible focus, contrast and semantic labels. [Icon rules](ICON_SYSTEM.md) govern vector assets.
- English, Persian and Arabic resources; test RTL, mixed script, pluralization, dynamic font sizing and screen-reader actions. Do not equate selected-state tint or a visible caption alone with accessibility.
- TV layouts are independently D-pad navigable; preserve focus restoration, safe overscan margins, remote controls, initial player focus and settings/playlist navigation.

## Media tools UX

Menu actions invoke MP3 extraction or navigate to trim/compress; jobs expose progress (including indeterminate), cancellation, terminal error/success and effective engine provenance. Keep requested/actual trim range distinction, real preset/target-size policies and output validation. Never claim lossless/frame-accurate trim absent evidence. Original-media deletion requires existing explicit user/system consent; no implicit overwrite or deletion. Configurable output folders default to Movies/Watermelon/compressed and Movies/Watermelon/trimmed; API <29 does not honor MediaStore RELATIVE_PATH, so surface the default Movies/Music limitation instead of promising custom folders. Keep permission denial and storage failure visible.

## Device and visual acceptance

Validate phone portrait/landscape, 320dp compact width, light/dark/system, 1.3x and larger font, en/fa/ar, gesture-navigation insets, TalkBack, loading/errors, long names, selection and navigation with mini-player visible. Capture matched screenshots using the same real content and settings. Test playback/seek, lock/unlock, queue, PiP, rotation, lifecycle, permission changes and source deletion. On TV test D-pad, SELECT/BACK, focus restoration, overscan and 720p/1080p/4K separately. Profile large-library scroll, thumbnail/tuner latency and low-memory behavior. No screenshot-backed or hardware acceptance is claimed by static design review.
