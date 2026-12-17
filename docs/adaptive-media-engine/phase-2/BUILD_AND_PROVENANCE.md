# Phase 2 Build and Provenance

## Toolchains (pinned / observed)

- Rust: stable toolchain via rustup (local: cargo/rustc 1.100.1 observed during implementation). CI should pin via `dtolnay/rust-toolchain` with explicit toolchain.
- Android Gradle Plugin: 9.4.0 (repo `gradle/libs.versions.toml`).
- Kotlin: 2.4.10.
- JNA: 5.19.1 (`net.java.dev.jna:jna` AAR) — same as existing UniFFI bindings.
- NDK: use repo-configured Android NDK in CI (record exact version from CI log when run).

## Build commands

Host (from `rust/`):

```sh
export PATH=$HOME/.cargo/bin:$PATH
cargo fmt --all -- --check
cargo clippy -p watermelon-media-engine --all-targets -- -D warnings
cargo test -p watermelon-media-engine
```

Android ABIs (CI / local with NDK configured):

```sh
rustup target add armv7-linux-androideabi aarch64-linux-android x86_64-linux-android
cargo ndk -t armeabi-v7a -t arm64-v8a -t x86_64 -o ../app/src/main/jniLibs build -p watermelon-media-engine --release
```

(Exact CI command may use cargo-ndk or NDK clang linkers directly; record actual command in CI log.)

## Artifacts

- `libwatermelon_media_engine.so` per ABI (name from cdylib `watermelon_media_engine`).
- Existing `libwatermelon_ffi.so` (subtitle UniFFI) is **not** overwritten by this phase.

## Provenance record (fill per build)

| Field | Value |
|---|---|
| source commit | (record exact candidate commit) |
| CI run URL | (record) |
| Rust toolchain | (record) |
| NDK version | (record) |
| targets | armv7-linux-androideabi, aarch64-linux-android, x86_64-linux-android |
| build flags | `--release` (record full) |
| SHA-256 per artifact | (record) |
| binding provenance | handwritten C ABI (no generated bindings); Kotlin JNA declarations in `:rust-native-bridge` |

## Reproducibility limitations

- Local builds depend on installed NDK/Rust; CI is the authoritative build environment.
- No claim of bit-identical reproducibility without pinned container/image digest evidence.
