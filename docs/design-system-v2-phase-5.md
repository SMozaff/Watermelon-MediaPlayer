# Phase 5 — Android TV
Baseline: 4c32be351ba70da75a160adb7aad8c272db2b9cf. Phase 4 build-judge passed; CodeQL was still running when work began.

- Reuse existing TV compositions and overscan resources; larger header and minimum 64dp focusable surfaces, readable focus borders.
- Restore focus by stable row identity on home and video catalogue; preserve lazy scroll and initial Play/Pause focus. Other TV screens retain existing traversal.
- Distinguish loading/error/empty catalogue states; maintain thumbnails and media preferences.
- Equal-width transport actions, shared overlay colors, readable timecodes and unknown-duration seek guard; hardware key handlers unchanged.
- Localize playlist dialogs and player hints/status in en/fa/ar; preserve playlist CRUD and settings actions. TV settings and visibility share overscan dimensions.
- Add focus-index unit tests. Verify on emulator/physical TV: D-pad navigation, SELECT, BACK, focus restoration after return/reorder, remote keys, disabled/empty catalogue, subtitle timing, settings dialogs, safe margins at different resolutions, large fonts and RTL.
- No local Android execution. Draft until all CI green. Full focus restoration for every settings/dialog action, Auto Sync status localization and hardware verification remain open.
