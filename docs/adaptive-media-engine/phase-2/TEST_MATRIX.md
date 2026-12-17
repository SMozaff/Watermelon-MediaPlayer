# Phase 2 Test Matrix

## Final remediation candidate

| Area | Automated evidence |
|---|---|
| Rust format/lint/unit/FFI | `Host tests (fmt/clippy/test)` |
| arm64-v8a cross-build | Android ABI matrix |
| armeabi-v7a cross-build | Android ABI matrix |
| x86_64 cross-build | Android ABI matrix |
| Kotlin/JNA native load | `Android bridge instrumentation (x86_64)` |
| real content provider | `RustNativeBridgeInstrumentedTest.contentUri_crosses_kotlin_jna_rust_and_returns_exact_digest` |
| bytes + SHA-256 | independent Java `MessageDigest` vs Rust result |
| repeated lifecycle | repeated content-provider session instrumentation |
| stale handles | host FFI stale-handle tests |
| close-vs-reader lifetime | host concurrent registry test |
| transferred fd cleanup on stale session | host `stale_session_still_consumes_transferred_fd` |
| source/staging hardlink + fd alias | Rust source alias tests |

## Interpretation

Cross-building an ABI is not device execution. Only the x86_64 emulator job currently proves Android library loading and the Kotlin/JNA/Rust path. Physical ARM phone/TV execution remains pending and must not be inferred from cross-build success.

The final PR head must have a successful Phase 2 workflow run. Earlier local/PR #108 evidence is historical and is not substituted for the remediation candidate.
