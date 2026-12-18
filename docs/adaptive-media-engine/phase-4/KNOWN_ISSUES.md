# Phase 4 Known Issues / Limits

- Supported native trim scope is narrow/conservative: MP4 container with H.264/AVC video and/or AAC audio tracks only. Other codecs/containers/track layouts return unsupported.
- Subtitle/metadata/extra track preservation is not implemented. Recognized movie/track metadata, edit lists, nonidentity display matrices, and fragmented inputs are rejected. The parser can skip unknown boxes, so this is not a guarantee of preserving or detecting all metadata.
- Start is aligned to nearest sync video sample at/before requested start (or first sync). This is keyframe-aligned, not frame-accurate.
- End is aligned to a sample boundary covering the requested end. The writer cannot represent different initial track offsets; requests with unequal selected track start times are rejected. Exact A/V synchronization and packet-boundary behavior still require validation.
- Large files are processed by sample copy loop; mp4-rust reader may seek/read per sample (performance not measured).
- No device/runtime validation; not accepted/released.
