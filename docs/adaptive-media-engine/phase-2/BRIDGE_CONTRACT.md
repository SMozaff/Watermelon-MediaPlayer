# Phase 2 Bridge Contract

## ABI

- Native library: `watermelon_media_engine` (cdylib, crate `watermelon-media-engine`).
- ABI version: `1` (`phase2_abi_version()` returns `1`).
- Version negotiation: the Kotlin bridge calls `phase2_abi_version()` before use and rejects any value != supported version. Native-side helper `abi::check_abi_version` returns `VersionMismatch`.

## Symbols (C ABI, panic-contained)

| Symbol | Signature (conceptual) | Notes |
|---|---|---|
| `phase2_abi_version` | `() -> i32` | ABI version. |
| `phase2_create_session` | `() -> *mut c_void` | Opaque session handle (`SessionBox`). |
| `phase2_close_session` | `(session)` | Idempotent; joins worker if any; frees handle. |
| `phase2_session_state` | `(session) -> i32` | 0 Created,1 Running,2 Succeeded,3 Failed,4 Cancelled,5 Closed,-1 invalid. |
| `phase2_cancel_session` | `(session) -> i32` | Idempotent cooperative cancel; 0 ok, -1 null. |
| `phase2_run_stream_operation` | `(session,input,fd,staging,chunk_size,progress_every,injection_mode) -> i32` | Runs bounded test operation inline on caller thread. Returns 0 on success; nonzero = error code. |
| `phase2_last_result` | `(session) -> *const Phase2Result` | Pointer owned by session; valid until next operation/close. |
| `phase2_last_error` | `(session) -> *const c_char` | Pointer owned by session; valid until next operation/close. |

`Phase2Result` (repr C): `status(i32), error_code(i32), input_bytes(u64), output_bytes(u64), input_digest([u8;32]), output_digest([u8;32]), cancelled(i32)`. Status: 0 success, 1 failure, 2 cancelled.

## Ownership / lifetime rules

- Session handle is created by Rust and owned by Rust; Kotlin holds an opaque pointer/id and must call `close` exactly-once-per-handle (idempotent in impl, but callers should treat as single owner).
- `last_result` / `last_error` pointers are borrowed from the session; do not free; do not use after next operation or close.
- `input`/`staging` strings are copied by the bridge call; Rust does not retain them after the call returns.
- For fd input: Kotlin opens/duplicates the `content://` descriptor and passes the fd; Rust takes ownership of the fd passed as `InputSource::Fd` (FdSource closes on drop). Kotlin must pass a duplicated fd it relinquishes.

## Cancellation / terminal rules

- `cancel` sets the cooperative flag and moves Created/Running to Cancelled. Worker observes flag before each chunk.
- `run_stream_operation` records terminal state: Succeeded / Failed / Cancelled. Late transitions are ignored by session state machine.
- Cancellation is distinguishable: error code 13 / category CANCELLED / result status 2.

## Errors

Stable codes (see `error.rs`): 1 INVALID_REQUEST, 2 INVALID_SESSION, 3 CLOSED_SESSION, 4 INPUT_UNREADABLE, 5 PERMISSION_DENIED, 6 UNSUPPORTED_INPUT, 7 READ_FAILED, 8 WRITE_FAILED, 9 IO, 10 INIT_FAILED, 11 VERSION_MISMATCH, 12 INTERNAL, 13 CANCELLED. Each maps to a Phase 1 category (INVALID_REQUEST/SOURCE_UNREADABLE/PERMISSION_DENIED/SOURCE_UNSUPPORTED/STORAGE_FULL/UNKNOWN/ENGINE_UNAVAILABLE/CANCELLED).

## What is NOT in this contract

- No MP3 encode/decode/trim/compression.
- No progress callback across FFI (progress is counted internally; throttled event sink is in-process). Bridge polls result/state.
- No bulk media buffer transfer.
