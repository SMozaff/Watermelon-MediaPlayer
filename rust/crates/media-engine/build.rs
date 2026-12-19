fn main() {
    // Compile vendored Shine MP3 encoder (LGPL-2.0-or-later; see third_party/shine/COPYING).
    // Source provenance: https://github.com/toots/shine (vendored snapshot, see docs/adaptive-media-engine/phase-3/DEPENDENCIES.md).
    // Use portable C kernels only for cross-ABI Android compatibility.
    let mut build = cc::Build::new();
    build
        .include("third_party/shine")
        .file("third_party/shine/bitstream.c")
        .file("third_party/shine/huffman.c")
        .file("third_party/shine/info.c")
        .file("third_party/shine/l3bitstream.c")
        .file("third_party/shine/l3loop.c")
        .file("third_party/shine/l3mdct.c")
        .file("third_party/shine/l3subband.c")
        .file("third_party/shine/layer3.c")
        .file("third_party/shine/precomputed_tables.c")
        .file("third_party/shine/psy.c")
        .file("third_party/shine/resample.c")
        .file("third_party/shine/reservoir.c")
        .file("third_party/shine/tables.c")
        // Both architecture files provide stubs on unsupported targets.
        .file("third_party/shine/kernels.c")
        .file("third_party/shine/kernels_arm.c")
        .file("third_party/shine/kernels_x86.c")
        .warnings(false);
    // Force portable path where supported by source.
    build.define("SHINE_PORTABLE", None);
    build.compile("shine_mp3");
    println!("cargo:rerun-if-changed=third_party/shine");

    // Phase 5 experimental compression shim. On Android this calls the real NDK
    // media APIs (MediaExtractor/MediaCodec/MediaMuxer); on host it compiles a
    // non-functional stub so host tests can still link the crate.
    let mut ndk = cc::Build::new();
    ndk.file("third_party/ndk_compress.c").warnings(false);
    ndk.compile("ndk_compress");

    // Phase 7 experimental native playback shim (AMediaExtractor/MediaCodec/ANativeWindow).
    let mut pb = cc::Build::new();
    pb.file("third_party/ndk_playback.c").warnings(false);
    pb.compile("ndk_playback");

    // build.rs runs on the host, so cfg!(target_os) would test the wrong OS.
    // Cargo exports the actual target OS for cross-compilation.
    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os == "android" {
        println!("cargo:rustc-cdylib-link-arg=-Wl,--no-undefined");
        println!("cargo:rustc-link-lib=mediandk");
        // dlsym resolves API-28-only codec introspection symbols at runtime
        // while the library remains loadable on the minSdk 24 baseline.
        println!("cargo:rustc-link-lib=dl");
        println!("cargo:rustc-link-lib=log");
        println!("cargo:rustc-link-lib=android");
    }
    println!("cargo:rerun-if-changed=third_party/ndk_compress.c");
    println!("cargo:rerun-if-changed=third_party/ndk_playback.c");
    println!("cargo:rerun-if-changed=build.rs");
}
