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
    println!("cargo:rerun-if-changed=build.rs");
}
