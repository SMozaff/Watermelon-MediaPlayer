# Phase 2 Runtime Architecture

## Modules (`rust/crates/media-engine`)

- `abi.rs` — ABI version constant and compatibility check.
- `error.rs` — `NativeError`, stable codes, Phase 1 category mapping, safe descriptions.
- `session.rs` — `Session` state machine, cancel flag, worker spawn/join, panic containment in worker.
- `operation.rs` — bounded stream inspection/copy test operation; chunked read/write, SHA-256, throttled progress, cancellation polling, injection (read error/panic) for tests.
- `source.rs` — `InputSource` (Path/Fd) and `SourceHandle`; `FdSource` owns and closes fd.
- `events.rs` — `NativeEvent`, `ProgressPhase`, bounded event sink.
- `sha256.rs` — small incremental SHA-256 (no external dep).
- `ffi.rs` — `extern "C"` ABI: session create/close/state/cancel/run/result/error; panic-contained.

## Kotlin side (`:rust-native-bridge`)

- `RustNativeBridgePort` — small interface for JVM-testable fakes.
- `JnaRustNativeBridge` — JNA direct mapping to `phase2_*` symbols; keeps pointer map.
- `RustNativeBridge` — version negotiation, session creation, outcome mapping.
- `BridgeOutcome` — `OperationDone` / `OperationFailed`.

## Threading model

- The FFI `phase2_run_stream_operation` runs the operation inline on the calling thread and records terminal state before returning. The Kotlin/Android caller must invoke it off the main thread (dispatcher/background executor); the bridge API is synchronous.
- `Session::spawn` exists for Rust-side async worker use (joins on close) and is covered by host tests; the current FFI path uses the inline path to keep ownership/lifetime simple.
- Cancellation is cooperative (`AtomicBool` checked before each chunk) and idempotent.

## State machine

`Created -> Running -> Succeeded|Failed|Cancelled -> Closed`. `close()` is idempotent. `cancel()` is idempotent and moves active session to Cancelled. Terminal transitions only apply while Running (late events/results do not override).

## Data boundaries

- Commands/status/results cross FFI (small scalars/pointers to session-owned result).
- Bulk media bytes stay in native memory/file descriptors; no JSON/frame/PCM serialization across bridge.
