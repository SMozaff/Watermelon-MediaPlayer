fn main() {
    // Compile vendored Shine MP3 encoder (LGPL-2.0-or-later; see third_party/shine/COPYING).
    // Source provenance: https://github.com/toots/shine (vendored snapshot, see docs/adaptive-media-engine/phase-3/DEPENDENCIES.md).
    // Use portable C kernels only for cross-ABI Android compatibility.
    let mut build = cc::Build::new();
    build
        .include("third_party/shine")
        .file("third_party/shine/bitstream.c")
        .file("third_party/shine/huffman.c")
        .file("third_party/shine/l3bitstream.c")
        .file("third_party/shine/l3loop.c")
        .file("third_party/shine/l3mdct.c")
        .file("third_party/shine/l3subband.c")
        .file("third_party/shine/layer3.c")
        .file("third_party/shine/reservoir.c")
        .file("third_party/shine/tables.c")
        // kernels.c provides portable C implementations; arch-specific kernels are excluded.
        .file("third_party/shine/kernels.c")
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
    if cfg!(target_os = "android") {
        println!("cargo:rustc-link-lib=mediandk");
        println!("cargo:rustc-link-lib=log");
    }
    println!("cargo:rerun-if-changed=third_party/ndk_compress.c");
    println!("cargo:rerun-if-changed=build.rs");
}
