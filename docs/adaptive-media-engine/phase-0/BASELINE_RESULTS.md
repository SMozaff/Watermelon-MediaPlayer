# Phase 0 — Baseline Results

This file contains measured values only. Projected Rust improvements, estimated device performance and marketing conclusions are prohibited.

## Historical host fixture-generation evidence (Phase 0)

Generator environment:
- FFmpeg: `7.1.5-0+deb13u1`;
- Debian package: `7:7.1.5-0+deb13u1`;
- generator SHA-256: `24bfd17afa62a8cfe1109347167724f749100b5cd20da1f4a7a0c84634ee361c`;
- deterministic fixtures: **21**;
- clean generation passes compared: **2**;
- byte-identical fixture hashes across the two clean passes: **21 / 21**.

Representative generated values:

| Fixture | Duration | Bytes | Key measured property |
| --- | ---: | ---: | --- |
| `h264_aac_720p_30` | 2000 ms | 1,395,870 | 1280×720, H.264/AAC, 30 fps |
| `h264_aac_1080p_30` | 1000 ms | 1,418,752 | 1920×1080, H.264/AAC, 30 fps |
| `h264_aac_320x180_60` | 2000 ms | 230,102 | 320×180, 60 fps |
| `h264_aac_vfr` | 3000 ms | 210,171 | r-frame 30, average 25 |
| `h264_aac_rotation_90` | 2000 ms | 375,567 | rotation side-data 90° |
| `h264_aac_5_1_48000` | 2000 ms | 157,421 | 6-channel AAC, 48 kHz |
| `truncated` | 2000 ms metadata | 76,700 | header remains probeable; payload truncated |
| `zero_byte` | n/a | 0 | expected probe failure |

The complete measured catalog and SHA-256 values are in `testdata/media/manifest.json` and `testdata/media/SHA256SUMS`.

## Android operation results

No current-final-head Android performance values are accepted in this file yet.

The next accepted rows must be sourced directly from:
- `raw-results.json`;
- `summary.json`;
- `device-capabilities.json`;

produced by the dedicated Phase 0 evidence workflow or a documented physical-device run on the exact candidate commit.

Until valid exact-candidate artifacts are reviewed, this file deliberately contains **no** MP3/trim/compression timing, memory, CPU or hardware-path numbers.

Separate detailed fixture reproduction record: [historical reproduction evidence](https://github.com/SMozaff/Watermelon-MediaPlayer/blob/c368d0e4f7db2e0ae4b862bca484affe5990e029/docs/adaptive-media-engine/phase-0/evidence/FIXTURE_REPRODUCTION.md). No physical device results have been accepted; see [Validation](../../VALIDATION.md).
