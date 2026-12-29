# Watermelon Icon System

Watermelon’s vector library now uses a unified **rounded, two-colour** system for operational controls, media tools, library actions, and state pairs. The system is designed to remain recognizable at 24 dp and to survive glyph tinting on phone and TV surfaces.

> **Core rule:** Operational icons are rounded two-colour glyphs. The renderer may tint them for state. Only the launcher and TV banner retain their separately documented large-surface geometry.

## Rendering contract

| Renderer | Use for | Colour behaviour |
|---|---|---|
| `WatermelonGlyph` | Navigation, toolbars, player transport, overflow, settings, library actions, and stateful controls | Caller supplies semantic tint for default, selected, disabled, or focused state. |
| `WatermelonArtwork` | Brand/feature art when authored colours must be preserved | Keeps authored colours; do not rely on tint to communicate state. |

New operational vectors must be compatible with the glyph path. New feature art must explicitly opt into `WatermelonArtwork`.

## Geometry and palette

| Property | Standard |
|---|---|
| Operational viewport | 24×24 dp |
| Optical boundary | Keep the visible form inside a consistent 2 dp optical inset |
| Geometry | Rounded caps and joins; compact silhouettes; no gradients or shadows |
| Main colours | Watermelon Red `#E63946` and Rind Green `#1F8B68` |
| State communication | Shape/fill difference first; tint is supporting evidence, never the only distinction |
| Detail | No internal detail that disappears at 24 dp |
| Launcher | Dedicated 108×108 viewport using the same two-colour brand language |
| TV banner | Preserved 320×180 composition; it is banner artwork, not a 24 dp icon |

## Canonical asset roles

| Meaning | Canonical asset | Role |
|---|---|---|
| Navigate back | `ic_arrow_back` | Single back-navigation glyph; the old exact duplicate was removed. |
| Overflow menu | `ic_more_vertical` | Vertical overflow; use horizontal overflow only in a documented layout. |
| Primary play | `ic_play` | Watermelon-red play form with green support bar. |
| Pause and transport | `ic_pause`, `ic_skip_next`, `ic_skip_previous`, `ic_fast_forward`, `ic_rewind` | Consistent rounded transport family. |
| Settings and utility | `ic_settings`, `ic_share`, `ic_delete`, `ic_edit`, `ic_refresh` | Shared red/green operational treatment. |
| Media tools | `ic_trim`, `ic_audio_extract`, `ic_compress_video`, `ic_screenshot_single` | Concrete tool metaphors; Trim must never use Screenshot. |
| State pairs | `ic_favorite`/`ic_favorite_off`, `ic_star`/`ic_star_off`, repeat, shuffle, volume, and lock pairs | Shape or fill changes supplement accessible labels. |

## Brand hierarchy

The **watermelon play symbol** is the master product mark for launcher and primary playback. The **cassette/VHS treatment** belongs only to the TV banner and retro-media surfaces. The TV banner is intentionally preserved as a 320×180 composition instead of being forced into the operational 24 dp system.

## Review checklist

Every new or changed vector must use the 24×24 viewport unless it is a documented large-surface asset, use only the approved red/green family, remain legible without its filename, have one canonical registry role, and be included in a three-icon contact-sheet review at 128 px rendering. The component using it must also provide a visible or accessible text label whenever the silhouette is ambiguous.

## Semantic tokens and contextual assets

Authored red is active/detail/destructive-cut accent; green is structural/supporting. Default, selected, disabled and focus colors come from component semantic tint. Carbon preview surfaces (#101614 / #1C2526) are not icon path colors. Theme-owned warning/destructive colors belong to component states, not routine vector decoration.



| Asset | Approved contextual role |
|---|---|
| `ic_confirm.xml` | User-initiated confirmation/submit action |
| `ic_check_circle.xml` | Completed/success result state |
| `ic_more_horizontal.xml` | Horizontal overflow in a documented horizontal layout |
| `ic_volume_medium.xml` | Medium-level volume indicator |
| `ic_volume_low.xml` | Low-level volume indicator |
| `ic_volume_mute.xml` | Muted state |
| `ic_volume_mute_off.xml` | Explicit unmuted state if needed |
| `ic_search.xml` | Library search affordance |
| `ic_edit.xml` | File/playlist edit action |
| `ic_refresh.xml` | Explicit re-index/refresh action |
| `ic_lock_open.xml` | Explicit unlock state |


These are permitted contextual roles, not an assertion that every variant currently has a live call site. Verify call sites before activating or removing variants. Remove retired registry entries and unreferenced duplicate drawables; do not introduce a second canonical back/overflow/play/settings role. The PR must include canonical action, renderer, viewport, color role, accessible label and 128 px three-icon contact-sheet preview. Historical asset decisions: [original manifest](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/ASSET_MANIFEST.md).
