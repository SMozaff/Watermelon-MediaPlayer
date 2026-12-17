# Phase 2 Known Issues and Deferred Validation

## Deferred / blocked (not passed)

- **Android emulator/device load & instrumentation**: not executed in this environment (dl.google.com blocked; no Android SDK/NDK/emulator). CI workflow is added but results must be recorded from actual CI runs.
- **`content://` provider end-to-end test**: requires Android instrumentation (test provider). Host fd tests cover fd ownership logic only.
- **Physical ARM/TV device evidence**: blocked. Commands/evidence expected: install debug APK with `libwatermelon_media_engine.so` for device ABI, run instrumentation that loads library, checks `phase2_abi_version()==1`, runs test operation over a content:// item, verifies SHA-256 and cancellation; capture logcat + test XML.
- **Phase 0 acceptance** remains open (physical-device baseline, benchmark reconciliation). This phase does not mark Phase 0 accepted.
- **Phase 1 development exception** remains visible: no production RUST_NATIVE registration.

## Known limitations

- Progress events are buffered in-process (`BoundedEventSink`) but not streamed across FFI in this ABI; bridge observes final result/state.
- The FFI run path executes inline on caller thread (caller must use background thread). `Session::spawn` worker exists for Rust-side async use but is not exposed over C ABI.
- No streaming callback/poll API over FFI yet; Phase 3 may add a polled event drain if needed.
- `last_error`/`last_result` pointers are session-owned and invalid after next operation/close (documented).
- Staging cleanup on cancellation/failure is reported to caller; job-manager-owned cleanup policy remains authoritative.

## Risks

- ABI layout of `Phase2Result` must match Kotlin/JNA struct exactly; validated by host ABI smoke + should be validated by Android instrumentation.
- JNA struct mapping uses `ByteArray(32)` for digests — confirm on-device endianness/packing (byte arrays are safe).
