# Phase 3 — Media library discovery

Baseline: e97c779115641111abe2d699b697749a4da60f75. Phase 2 was merged despite a failed build; the compile logs identify missing stringResource import in FolderListItem.kt. This PR adds the import. Rebuild before claiming resolution.

## Scope
Phone video/folder/playlist screens share a labeled search field, clear action, result count and no-match state. Video search supports name, parent folder and extension, including Favorites, Recently Added, Continue Watching and user playlists via existing VideoListScreen routes. All three video layouts use the same filtered collection. Folder search preserves existing section order and hides empty sections. Playlist search preserves system playlist visibility and existing create/rename/delete behavior.
- Search state is saveable. List/grid position resets on query changes but restores on navigation recreation under existing guards.
- Search is disabled while batch selection is active. Select all selects exactly the visible IDs still present in the view model. Existing playback queue resolution uses the complete sorted collection deliberately (search is discovery, not a queue filter); Continue Watching behavior is unchanged.
- Folder sort uses the existing radio-semantic rows; playlist counts use existing localized resources. New strings are en/fa/ar.
- No repository/indexer changes, no navigation route changes, no TV screen changes. Full home redesign, advanced filters, large-library performance profiling, Tetris scroll restoration and TV search are deferred.

## Verification
Unit coverage for query matching. Compile, run tests and check CI; verify actual screen search/clear/no-match states, selection scope and cancellation, all layout modes, empty/error/loading distinction, back navigation and playlist CRUD, RTL and large fonts. Confirm full sorted playback queue and Continue Watching behavior. No device or local Gradle execution in this connector session. Keep draft until green.
