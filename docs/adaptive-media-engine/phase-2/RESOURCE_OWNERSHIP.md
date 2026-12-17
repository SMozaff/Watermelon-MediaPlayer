# Phase 2 Resource Ownership

## Input (`content://` / fd)

- Android/Kotlin owns ContentResolver/URI permission checks. The bridge opens the descriptor and **duplicates** it (`detachFd`/dup) before passing to native; Kotlin closes its original as appropriate.
- Native `FdSource::from_raw_fd` takes ownership of the duplicated fd and closes it on drop. The fd is valid for the duration of the operation only.
- File-path inputs (`InputSource::Path`) are opened by Rust and closed on drop.
- Non-seekable/unsupported inputs: the test operation reads sequentially; non-readable sources return structured `InputUnreadable`/`PermissionDenied`/`ReadFailed` (no unbounded memory copy).

## Staging output

- Job manager allocates staging destination (Phase 1 contract). Native receives only the staging path/fd for the test operation and writes only there.
- The test operation uses `File::create` (truncate/create) and flushes before success. On failure/cancellation the runtime reports the error; cleanup policy (delete staging) remains the job-manager/adapter responsibility per Phase 1, except where explicitly added later.
- Source/staging alias (same path) is rejected (`InvalidRequest`).

## Session / handles

- One owner per session handle. `close_session` frees the handle; handle must not be reused after close.
- Native resources owned by a running operation (fd/file handles/buffers) are dropped when the operation returns.

## Callbacks / events

- No Kotlin callback crosses into native in the current FFI. Events are buffered in-process (`BoundedEventSink`) for Rust-side observation; future callback design must ensure no callback after close/cancel terminal state and no access to destroyed Kotlin objects.

## Process death

- In-process cleanup is best-effort; process death kills native state. No claim of in-process cleanup after process death.
