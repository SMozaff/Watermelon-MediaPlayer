# Phase 4 Known Issues / Limits

- Supported native trim scope is narrow/conservative: MP4 container with H.264/AVC video and/or AAC audio tracks only. Other codecs/containers/track layouts return unsupported.
- Subtitle/metadata/extra track preservation is not implemented; unsupported layouts are rejected rather than silently dropped.
- Rotation/display matrix and some MP4 metadata/edit-list nuances may not be fully preserved by the minimal mp4 writer path (needs validation).
- Start is aligned to nearest sync video sample at/before requested start (or first sync). This is keyframe-aligned, not frame-accurate.
- End is aligned to sample boundary covering requested end; audio/video are aligned by shared start reference but packet-boundary behavior needs fixture validation.
- Large files are processed by sample copy loop; mp4-rust reader may seek/read per sample (performance not measured).
- No device/runtime validation; not accepted/released.
