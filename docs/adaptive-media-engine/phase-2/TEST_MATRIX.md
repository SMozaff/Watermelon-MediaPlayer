# Phase 2 Test Matrix

## Rust host tests (implemented)

| Area | Test | Status |
|---|---|---|
| ABI version | `abi::tests::version_is_stable`, ffi `abi_version_is_exported_and_stable` | pass (local) |
| SHA-256 | `sha256::tests::standard_vectors`, incremental, two-block | pass |
| Session lifecycle | created/cancel/close/spawn/late-cancel/double-spawn/failed/panic-contained | pass |
| Stream op | copy to staging, cancellation, injected read error, source==staging rejection | pass |
| FFI | create/close, run success, missing input error, bad chunk size, alias rejection, null session, cancel null/state null, injected panic containment, version mismatch, error mapping | pass |

Commands (local evidence):

```sh
cd rust
export PATH=$HOME/.cargo/bin:$PATH
cargo test -p watermelon-media-engine
```

Result: 19 unit tests + 12 FFI host tests passed (see local run in this session).

## Kotlin/JVM tests (implemented)

`RustNativeBridgeTest` (fake port): version mismatch rejected, version exposed, session create, failure mapping, cancellation not reported as failure, cancel/close delegation. Compiled and run with kotlinc/JDK 17 locally (6 tests OK). Also runnable as `:rust-native-bridge:test` when Android SDK/Gradle available.

## Android instrumentation / emulator (NOT run locally)

Required by spec but not executed in this environment (dl.google.com blocked; no SDK/NDK/emulator):
- Native library load + version check on emulator.
- Real `content://` provider descriptor flow (duplicate fd, read, close).
- Real test operation bytes/digest on device/emulator.
- Cancellation/cleanup, invalid/closed descriptor, no source modification, repeated cycles.
- Coexistence with existing `libwatermelon_ffi.so`.

Status: **BLOCKED in local env; CI workflow authored**.

## ABI / device matrix

| ABI | Cross-build | ELF inspected | Device/emulator load |
|---|---|---|---|
| arm64-v8a | CI workflow | pending CI | pending |
| armeabi-v7a | CI workflow | pending CI | pending |
| x86_64 | CI workflow | pending CI | pending |

## Existing regressions

Not re-run locally (no Android SDK). CI must preserve existing required gates (assembleDebug, unit tests, media-tools instrumentation, migration parity, dependency verification, CodeQL as configured).
