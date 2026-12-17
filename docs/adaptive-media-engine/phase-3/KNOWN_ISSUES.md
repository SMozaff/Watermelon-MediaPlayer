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

- Experimental gate is local/internal (file/pref) and not a user-facing setting. No UI/remote config.
- Blocking JNI MP3 extraction is cancellable via session cancel flag (watched from coroutine cancellation), but cancellation is cooperative (observed at packet/frame checkpoints).
- CI workflow has a pre-existing `cargo ndk -P 24` flag incompatibility in the Android bridge instrumentation job (not fixed in this phase; CI repair deferred).
