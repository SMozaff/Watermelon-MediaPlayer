# Watermelon Studio V3.2 — Playback & playlists

Base: 0325265ed47c03af60638961d71318c7a522db48

## Tangible changes
- Mini-player is now a cohesive 14dp-rounded studio surface with a red brand rail, framed video preview, accent circular play/pause button, and a 3dp progress indicator.
- Playlist cards gain a consistent status rail, dedicated icon tile, larger title hierarchy and long-title truncation.
- UI uses real playback state, playlist data and all existing callbacks. No fake content and no media-engine changes.

## Device acceptance checklist
- Mini-player compact/noncompact widths, large fonts, play/pause, next/previous, mute, dismiss, restore and progress.
- Playlist long names and type badges in dark/light modes, Arabic/Persian layout directions, create/edit/delete actions.
- Build, lint, unit tests, player regression, migration gate and CodeQL all green.
- This is not a screenshot-backed UI review; device verification is required before merge.
