# Settings Contract (Phase 6)

## Storage (`watermelon_prefs`)

| Key | Type | Default | Meaning |
|---|---|---:|---|
| `mt_engine_preference` | string | `auto` | Global engine preference (`auto`/`android`/`rust`) |
| `mt_engine_mp3_override` | string | `inherit` | MP3 extraction override (`inherit`/`auto`/`android`/`rust`) |
| `mt_engine_trim_override` | string | `inherit` | Trim override (`inherit`/`auto`/`android`/`rust`) |
| `mt_engine_compress_override` | string | `inherit` | Compression override (`inherit`/`auto`/`android`/`rust`) |
| `mt_engine_auto_fallback` | bool | `false` | Allow one eligible alternate-engine fallback |

Unknown/missing values fall back to defaults.

## UI surfaces

- Phone: `SettingsScreen` / `EngineSection` in `ui-presentation`.
- TV: `TvSettingsScreen` engine section with D-pad focusable rows/dialog-less cycling.

Both surfaces expose default engine, per-operation overrides, automatic fallback, capability report, engine health reset, restore defaults, and Rust experimental notice.

## Apply behavior

Policy is read for new job submissions (manager policy provider + submission snapshot). Running jobs keep their captured policy/selection.
