# Android Phone Visual Redesign V3 — Media Library & Navigation

Baseline 2f3e2c679ebbe536154f9938f68d646f8ad1f772. The phone experience is the priority; TV layouts are unchanged.

## Before / after contract
Before: narrow glass app bar, outline search, small count label and a compact 72dp Material navigation bar; toolbar and media results appear in a flat uninterrupted stack.
After: a full-width editorial collection masthead with a primary accent icon and large live result count, high contrast search block, increased list separation, stronger title hierarchy and a floating five-destination navigation rail with a branded selected capsule. The new hierarchy is deliberately visible in both light and dark themes. All labels localize en/fa/ar.

Preserved: routes, back-stack restoration and Folders reset, active selection dock, search/filter, sort, view options, item sizing and pinch, Tetris/list/grid, playlist actions, loading/error/empty states, playback callbacks and player engine. The overview figure is the filtered result count. No TV routes changed.

## QA
Capture matched 1080x2400 portrait screenshots of Folders, Videos and Playlists before/after; verify on device with system/dark/light mode, font scale 1.3x, RTL (fa/ar), smallest-width 320dp, gesture navigation, mini-player visible, selection modes and long folder names. Test all five navigation destinations, returning from player, sort and view changes, refresh, delete confirmation, playlists CRUD and search clear. Check that the floating rail never overlaps the mini-player or system gesture area.

This is a source-only branch; the screenshots, physical-device smoke tests and compiled APK require CI execution.
