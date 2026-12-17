# Phase 2 Bridge Contract

## ABI v2

Native library: `watermelon_media_engine`. `phase2_abi_version()` returns **2**.

ABI v2 hardens the original Phase 2 bridge:
- session values are opaque registry tokens, never caller-dereferenced pointers;
- registry entries are `Arc` owned so close cannot free an in-flight call;
- close removes the token first, making stale handles fail deterministically;
- results/errors are copied into caller-owned buffers rather than returning borrowed pointers;
- release FFI no longer exposes fault-injection parameters;
- an fd transferred by Android is adopted into Rust ownership before session lookup/validation.

## Exported contract

| Symbol | Purpose |
|---|---|
| `phase2_abi_version` | ABI negotiation |
| `phase2_create_session` | allocate opaque session token |
| `phase2_close_session` | remove token, cancel/close retained session |
| `phase2_session_state` | read lifecycle state; -1 for stale/invalid |
| `phase2_cancel_session` | cooperative cancellation |
| `phase2_run_stream_operation` | bounded Phase 2 test operation |
| `phase2_copy_last_result` | copy `Phase2Result` into caller storage |
| `phase2_copy_last_error` | copy UTF-8 diagnostic into caller buffer |

`Phase2Result` remains repr(C): status, error_code, input/output byte counts, two 32-byte SHA-256 digests, cancelled.

## Handle safety

The C-visible value is an integer token represented as `void*`; it is never dereferenced. Lookup clones an `Arc<SessionBox>`. Concurrent close removes the registry entry immediately but cannot destroy memory retained by an in-flight lookup. Reuse after close returns invalid-session behavior.

## Descriptor ownership

For `content://`, Android opens the provider descriptor, duplicates it with `ParcelFileDescriptor.dup`, then calls `detachFd()`. That detached duplicate is transferred to Rust. Rust adopts it as `OwnedFd` at ABI entry before session lookup, so every return path closes it exactly once. Kotlin closes the original provider PFD.

This follows Android's documented ownership contract: `detachFd()` transfers close responsibility to native code; `dup()` creates a distinct descriptor sharing the underlying open-file description.

## Source/staging safety

Before staging is created/truncated, path equality and existing-file device/inode identity are checked. Descriptor inputs are compared through their own `/proc/self/fd/<n>` metadata on Linux/Android. Alias detection rejects the request.

The native runtime writes only the staging destination and never publishes to MediaStore.

## Production boundary

The operation remains Phase-2-only test infrastructure. `RUST_NATIVE` is not registered as a production media-processing engine. MP3/trim/compression are later phases.
