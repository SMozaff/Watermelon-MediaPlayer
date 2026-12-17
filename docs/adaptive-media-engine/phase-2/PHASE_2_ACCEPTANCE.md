# Phase 2 Acceptance

## Disposition

**PHASE 2 INCOMPLETE (implementation landed; device/emulator acceptance pending).**

Reason: code + host tests + JVM bridge tests are implemented locally, but required Android emulator/device evidence and CI run evidence were not obtainable in this environment (no Android SDK/NDK/emulator; dl.google.com blocked). No claim of device acceptance.

## Gate checklist

### Runtime
- [x] Rust media-engine crate exists and is integrated (`rust/crates/media-engine`, workspace member).
- [x] A real bounded native test operation executes end to end (host FFI test copies input to staging, verifies bytes/digest).
- [x] Session states and one-terminal-outcome rules implemented and tested.
- [x] Cancellation, close and late-event behavior tested.
- [x] Native panic containment tested (injected panic; FFI catch_unwind).
- [x] Errors map to structured Kotlin/Phase 1 outcomes (stable codes + category mapping).

### Android bridge and resources
- [ ] Native library loads and version negotiation works on an available Android emulator. (CI authored; not run here)
- [ ] `content://` input exercised through a real Android provider. (not run)
- [x] Descriptor/output ownership documented; fd ownership implemented in Rust (`FdSource` owns fd). Device proof pending.
- [x] Staging/source safety verified (source==staging rejected; staging-only write). Host-level.
- [ ] Kotlin coroutine cancellation reaches native work. (bridge supports cancel call; end-to-end instrumentation pending)
- [x] No test engine selectable as production Rust media processing (no registry registration; module not wired into app).
- [ ] Existing subtitle native functionality remains intact on device/CI. (not run here)

### Build and evidence
- [ ] All currently supported Android ABI targets build in CI. (workflow added)
- [ ] ABI artifacts inspected and checksummed. (pending CI)
- [ ] Binding/library provenance recorded and verified. (template recorded)
- [x] Host Rust tests pass locally. `:rust-native-bridge` JVM tests pass locally.
- [ ] Existing required CI gates pass on exact candidate. (pending)
- [x] Device load tests distinguished from cross-builds (documented).
- [x] Missing physical ARM/TV evidence listed as blocked, not passed.

### Handoff and governance
- [x] Phase 2 docs/test matrix reflect actual results.
- [x] Phase 0 deferred evidence remains visible.
- [x] Phase 3 handoff is actionable.
- [ ] PR contains exact commit, test and artifact links. (to be created/updated)
- [x] No unsupported native media capability claimed.

## Evidence (local)

- `cd rust && cargo test -p watermelon-media-engine` — 19 unit + 12 FFI tests passed.
- Kotlin bridge JVM tests — 6 passed (kotlinc + JUnit, local).
- `cargo fmt --all -- --check` (rust/) — pass after formatting.
- `cargo clippy -p watermelon-media-engine --all-targets -- -D warnings` — pass.
