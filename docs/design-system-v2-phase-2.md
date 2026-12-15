# Phase 2 — Shared component redesign

Baseline: bd2983896176a8e2bf63b0684bf781cc29d3e791 (Phase 1 merged). Scope: shared Compose components, not screen navigation architecture or media logic.

## Changes
- Shared control state policy (disabled > selected > normal), semantic Glass roles, visible focus border, readable selected ink and reusable media card style.
- Glass buttons: additive selected semantics, consistent state fills/borders, 48dp minimum for text buttons, preserve actions and API.
- Bottom navigation: observe back stack as Compose state, retain all destinations and folder reset behavior; use readable selected ink and remove duplicate icon label.
- Header: shared target sizing, decorative logo excluded from accessibility tree, allow title wrapping.
- Labeled toolbar actions: common selected/disabled/focus treatment, two-line captions, avoid duplicated icon labels; preserve authored artwork colors.
- Video cards: common surface and selection semantics, theme-aware play overlays and top-end menu anchor. Keep thumbnail sizes, menu callbacks and multi-selection logic.
- Folder cards: common card surface, localized file-count string, avoid epoch date for missing modification time. Preserve list icon/grid thumbnail distinction and caller interaction source.
- Mini-player: minimum rather than fixed row height; bounded video preview, shared shape radius, stronger title hierarchy. Keep compact controls and all playback callbacks.
- Status badges: dedicated thumbnail overlay role; preserve meanings and authored assets.

## Acceptance gates
Run unit and instrumented tests, inspect CI, then verify compact/wide phones, RTL en/fa/ar and large font; D-pad focus and restoration; navigate all tabs including folder reset; play/long-press/multi-select, anchored menus and media-tool dispatch; mini-player restore, pause, skip, mute, close and progress; verify badges over bright/dark thumbnails. Capture matched screenshots before/after. New tests are written but not executed here. No full accessibility claim; focus and contrast on hardware still need verification. File count uses a localized generic count label, not plural grammar; remaining metadata localization follows in Phase 3.
