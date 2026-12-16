# Phase 0 deterministic media fixtures

Phase 0 uses generated synthetic media instead of anonymous binary samples. `generate.sh` pins the exact FFmpeg build used to establish the fixture hashes; `verify.py` checks the generator hash, FFmpeg version, file set, SHA-256, sizes, probeability, container, duration and track metadata against `testdata/media/manifest.json`.

## Reproduce

On Debian 13 with package `ffmpeg=7:7.1.5-0+deb13u1`:

```bash
bash tools/media-fixtures/generate.sh testdata/media/generated
python3 tools/media-fixtures/verify.py
```

The generator refuses a different FFmpeg version by default. `ALLOW_FFMPEG_VERSION_MISMATCH=1` is available only for investigation; results produced under a different version are **not** accepted against the checked manifest.

## Provenance and licensing

All valid fixtures are synthesized from FFmpeg's built-in `testsrc2`, `sine` and `anullsrc` sources. Invalid fixtures are derived from those generated files or from fixed literal bytes. No third-party copyrighted media is committed. Fixture generation is test infrastructure only and does not add FFmpeg to the Android runtime or application distribution.

## Coverage

The manifest covers H.264/AAC MP4, HEVC/AAC, Matroska, 720p, 1080p, 5/30/60 fps, VFR, true portrait dimensions, 90° rotation metadata, short/long GOPs, mono/stereo/5.1 audio, 44.1/48 kHz, silent audio, no audio, audio-only input, two audio tracks, FFV1 as an intentionally unsupported codec case, zero-byte input, a truncated MP4 and a corrupt header.

The generated directory is intentionally untracked; CI and local verification regenerate it from source.
