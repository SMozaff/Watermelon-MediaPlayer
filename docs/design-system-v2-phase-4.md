# Phase 4 — Playback experience

Baseline: f4cb34ce2992752f84f97c9ad96758e3e64b55e9. Phase 3 merged; build-judge and CodeQL passed for PR #89.

## Scope and design decisions
- Preserve existing phone layered architecture, Media3 intents, VHS and hold/gesture engine, queue resolution, subtitle sync, and player state contracts.
- Add a theme-independent dark overlay palette for transient feedback (hold speed, screenshot messages, level indicators and lock hint). Volume/brightness gain a numeric readout and range semantics.
- Tuner: retain dial tick spacing, sensitivity, visual height and release-only seek behavior while expanding default touch/semantics height to 48dp. Both seek bars disable actions for unknown duration and reject nonfinite accessibility input. Standard seek callbacks stay current across recompositions; no state writes in draw.
- Transport: compact spacing on narrow widths, same previous/restart/next semantics, hours-aware timecode, shared type hierarchy. Overlay double tap reads current playing state.
- Quick Tools: existing Glass controls give speed, aspect and orientation explicit selected state; callbacks and option sets unchanged. Shared sheet rows use transparent containers and heading semantics.
- Lock: retain dual drag behavior; provide a confirmation-based accessibility custom action for users who cannot perform simultaneous drags.
- New labels localized en/fa/ar; add instrumentation coverage for both seek controls.

## QA gate
Compile and run unit/instrumented tests. Verify portrait/landscape, RTL, light/dark, large font, bright/dark video, unknown duration, tuner taps/drag/cancel/disposal, standard scrub, lock/unlock, double tap, FF/FR holds, subtitles, PiP, background, screenshot, speed/aspect/orientation and queue progression. Test TalkBack custom unlock and seek actions on device. No local Android build or device execution in this session. TV player changes, a new visible queue panel, and wider subtitle redesign remain deferred.
