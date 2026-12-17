# Phase 2 Known Issues and Deferred Validation

## Active

- PR #110 exact-candidate CI and x86_64 emulator instrumentation are pending.
- Physical ARM phone / Android TV load and performance evidence is unavailable and remains explicitly deferred.
- Phase 0 physical-device baseline and benchmark reconciliation remain open; Phase 2 does not rewrite those results.

## Resolved in remediation

- Raw pointer use-after-free risk on close-vs-run.
- Stale-handle dereference/double-free class.
- Borrowed result/error pointers crossing concurrent close.
- Release ABI fault-injection parameter.
- Kotlin mutable session-map race.
- Missing Android `content://` ownership adapter.
- Path-string-only source/staging alias check.
- Descriptor leak when a transferred fd reaches a stale native session.

## Remaining architectural limitation

Progress events remain in-process and are not streamed across FFI. Phase 3 may add a bounded event-drain API if real MP3 progress requires it. This is not a reason to weaken the Phase 2 lifecycle or ownership contract.
