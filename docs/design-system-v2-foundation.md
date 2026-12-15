# Watermelon Design System V2 — Phase 1
Baseline: `2f6ae531c344061594096facc4b9f6ac2bd5d252` (main).

## Source audit and decisions
- Colors.kt: complete Material3 role projection already exists. Keep the six brand swatches, surface ladders and public aliases. Fix opaque action/foreground pairs where contrast is below 4.5:1: dark secondary (4.23 → 4.59), light tertiary (3.98 → 4.88), light error (use existing dark ink, 4.66). Fixed/dim pairs and accent-as-text need separate review; no blanket compliance claim.
- GlassTokens.kt: use the same local dark-theme flag as PlayerColors; background role follows the active scheme. Legacy raw tokens remain for compatibility. Selected/disabled opacity, compositing over video and existing button/icon variations remain follow-up work.
- Typography.kt: fill the four remaining slots (displayMedium, displaySmall, headlineLarge, headlineMedium) without altering existing styles. Retain the platform font and tabular timecode. Verify Persian/Arabic wrapping and text scaling on devices.
- Spacing.kt and Shapes.kt: retain existing 4dp spacing and 0–14dp industrial shape scale. Add 48dp phone and 64dp TV target guidelines; not yet enforced across existing controls.
- PlayerColors.kt: retain existing player palette and all playback contracts. Future review: contrast over variable video and focus-ring visibility.
- DesignSystemScreen.kt: active theme instead of forced dark, back action, semantic color pairs and all Glass roles, interactive selected/disabled samples, dark/light/RTL previews. Technical sample labels are retained as English identifiers; newly added user-facing headings and states have en/fa/ar resources.

## Scope / migration
No changes to navigation, media playback, preferences, ViewModels, storage, permissions, native code or dependency versions. New token names are additive. Existing raw palette values and public theme interfaces remain stable.
Next: capture actual before/after screenshots, audit Glass primitive call sites and interaction semantics, consolidate component state styling, then migrate screens incrementally.

## Verification gates
- Run `./gradlew :ui-presentation:testDebugUnitTest :ui-presentation:assembleDebug` and `./gradlew :ui-presentation:connectedDebugAndroidTest` on configured Android SDK/emulator.
- Inspect Settings → Design System in system/dark/light, en/fa/ar, forced RTL, compact width and large font. Check back and selected toggle; disabled must not activate.
- Capture baseline and changed screenshots at same viewport/theme/font scale; verify library, player and TV smoke flows.
- Automated contrast coverage only covers opaque primary/secondary/tertiary/error normal-text pairs. Test translucent surfaces and focus indicators on representative content and actual hardware.
- Build, instrumented tests and visual QA have not been executed in this connector-only session. Draft PR must remain unmerged until verified.
