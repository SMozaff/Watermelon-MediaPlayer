# Phase 3 Deferred Validation Matrix

No tests/benchmarks/emulator/device runs were executed in this session by instruction.

## Required later validation

| Area | Command / action | Expected evidence | Status |
|---|---|---|---|
| Rust format | `cd rust && cargo fmt --all -- --check` | clean pass | Not run (fmt applied locally; check not separately recorded) |
| Rust lint | `cd rust && cargo clippy -p watermelon-media-engine --all-targets -- -D warnings` | clean pass | Not run |
| Rust tests | `cd rust && cargo test -p watermelon-media-engine --verbose` | pass incl. ABI/MP3 tests | **Partially run**: `cargo test -p watermelon-media-engine --quiet` PASS (14 passed, 0 failed) after Phase 3 changes |
| Android JVM tests | `./gradlew :media-tools:testDebugUnitTest :rust-native-bridge:test` | pass | Not run (no Android SDK/daemon in this environment) |
| Instrumentation compile | `./gradlew :media-tools:compileDebugAndroidTestKotlin :rust-native-bridge:compileDebugAndroidTestKotlin` | pass | Not run |
| Emulator bridge test | `./gradlew :rust-native-bridge:connectedDebugAndroidTest` (with native lib packaged) | pass, content:// FD path works | Not run |
| MP3 device validation | manual/device matrix per docs/release/mp3-device-validation.md | pass | Not run |
| ABI packaging | build arm64-v8a/armeabi-v7a/x86_64 `.so` with same NDK profile | artifacts + SHA-256 | Not run |
| Dependency verification | Gradle `--dependency-verification=strict` + metadata/SBOM refresh as needed | pass/reviewed | Not run |
| License review | legal/compliance review for Shine + java-lame combined work | approved record | Not run |

## Local checks actually run

- `cd rust && cargo test -p watermelon-media-engine --quiet` — **PASS** (14 passed; 0 failed).
- `cd rust && cargo check -p watermelon-media-engine` — **PASS** (warnings from vendored Symphonia code).
- No Gradle/Android builds executed (Android SDK not configured in this environment).
