# Phase 2 Acceptance

## Current disposition

**PHASE 2 INCOMPLETE — safety remediation implemented; exact-candidate CI/emulator evidence pending.**

PR #109 landed the first remediation. PR #110 contains the follow-up fd-ownership and emulator-verification work. Do not start Phase 3 until PR #110's exact candidate is green and reviewed.

## Remediated findings

- [x] Raw-pointer session lifetime replaced by registry-backed opaque tokens + Arc in-flight ownership.
- [x] Stale/double-close handles rejected.
- [x] close/cancel/state/result/error FFI paths panic-contained.
- [x] Borrowed result/error pointers removed in ABI v2.
- [x] Kotlin session map made concurrent.
- [x] Test-only `injection_mode` removed from release ABI.
- [x] Existing-file source/staging aliases checked by device/inode, including fd-to-path.
- [x] Android `ContentResolver` adapter implemented using duplicate + detach ownership transfer.
- [x] Transferred fd adopted by Rust before session lookup so stale-session rejection cannot leak it.
- [x] Android instrumentation authored with a real test ContentProvider and independent SHA-256 assertion.
- [x] CI emulator job authored to build exact x86_64 Rust artifact into jniLibs and run bridge instrumentation.

## Evidence still required

- [ ] Rust fmt/clippy/tests green on the final PR #110 head.
- [ ] Kotlin/JVM bridge tests green on final head.
- [ ] x86_64 Android emulator loads `libwatermelon_media_engine.so`.
- [ ] Real `content://` provider test crosses Kotlin -> JNA -> Rust -> Kotlin and validates bytes + SHA-256.
- [ ] All three Android ABI cross-builds succeed and artifacts/checksums are captured.
- [ ] Existing migration/device parity and build/security gates are green or any external failure is explicitly diagnosed.
- [ ] Physical ARM phone/TV load evidence remains a release/device acceptance requirement; do not mark it passed without hardware.

## Phase 3 gate

**BLOCKED until the exact-candidate automated evidence above is green.** Physical ARM/TV evidence may remain separately documented as device acceptance pending, but native memory safety and emulator bridge proof are not waivable implementation details.
