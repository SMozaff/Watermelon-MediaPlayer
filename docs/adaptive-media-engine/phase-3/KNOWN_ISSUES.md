# Phase 3 Known Issues / Limits

- Native MP3 path not validated on emulator/device in this session.
- Rust extraction currently targets common cases supported by vendored Symphonia decoders (MP3/AAC/PCM in MP4/MP3 containers). Unsupported codecs/containers return structured unsupported errors.
- Channel handling supports mono/stereo output; multichannel downmixed to stereo. Behavior needs device/fixture validation.
- Resampling is linear/interpolated to a supported Shine rate when needed; quality/perf not benchmarked.
- Shine encoder is C code compiled via `cc` build script; Android NDK cross-build not executed here.
- `cargo clippy -D warnings` not run; vendored Symphonia emits warnings.
- No Gradle dependency verification metadata / SBOM refresh performed.
- LGPL compliance for Shine (and existing java-lame) requires legal review before distribution.
- Phase 2 acceptance remains incomplete per its own acceptance record.
