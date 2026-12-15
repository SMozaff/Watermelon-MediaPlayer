# Watermelon Player — visual overhaul V3

## Design direction
A cinematic studio rather than a collection of generic Material cards.

- **Hero:** high-contrast carbon/ink editorial masthead, watermelon-red signature rail and disc symbol; actual localized title, filtered result count and supporting copy. This is used on Folders, Videos and Playlists.
- **Header:** flat brand lockup, compact action cluster, baseline signature gradient and 48dp controls. All original callbacks preserved.
- **Dock:** single unified surface with persistent labels and a distinct top-edge active marker; no five unrelated floating capsules.
- **Media:** quieter card backdrop, stronger selected state, library content remains the hierarchy.
- **TV:** overscan-safe screen headers now use a matching surface and signature accent line.

## Engineering boundaries
All visual surfaces are native Jetpack Compose, not screenshots or images. No app routes, Media3 pipeline, file format, folder index, search, data models, accessibility callbacks or Rust/VHS code were modified.

## Visual QA
1. Compare dark and light phone themes in folders, all-videos, playlist, favorites, settings.
2. Verify Arabic and Persian title ellipsis at large accessibility font scales and five-tab navigation on small devices.
3. Verify tabs' selected state, back, jobs and settings actions; check search result counts while filtering.
4. Verify TV folder home and every destination header at 720p and 1080p with D-pad focus.
5. Check list/grid/Tetris item legibility, selection and context menus, including low contrast and empty library.
6. Build and instrumented tests / lint / CodeQL must pass before merge.

This code change intentionally delivers visible, user-facing surfaces rather than only token refactors. It still requires screenshots or emulator recordings for design review; those were not created in this environment.
