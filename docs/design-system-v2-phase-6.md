# Phase 6 — Media Tools & Settings

Baseline: ecbaf8e3dd6a1ee89c11e0c6b009843f3e12e05d

## Scope
- Localize active-job summaries and progress wording in English, Persian and Arabic.
- Settings headings use shared typography, expansion state for accessibility and decorative arrows without redundant announcements.
- Choice menus expose selected-state semantics.
- Stable lazy-list item keys for settings categories.
- Compressor preset selection exposes radio-button semantics and selected state.

## Preservation
No changes to actual media operation execution, queueing, cancellation, trim ranges, compression estimates, output file locations, persistent settings schema, purchase gating or MediaStore.

## QA gate
Build, unit tests, Android lint, CodeQL; device review for screen readers, RTL, settings expansion, multiple active jobs and compressor presets. No local Android/device test has been executed.

## Follow-ups
Trim-range screen-reader actions, output-path validation and full TV settings focus restoration require additional design and device testing.
