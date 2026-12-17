# Phase 4 Architecture

## Pipeline (stream copy)

1. `MediaJobManager` validates request, allocates manager-owned staging file, selects engine.
2. `RustMediaEngine` accepts TRIM only for conservatively supported MP4 requests (capability check) and only when registered by internal gate.
3. Kotlin opens source URI via `ContentResolver` and transfers duplicated FD to Rust (same ownership contract as Phase 3).
4. Rust opens seekable file, parses MP4 with `mp4` crate reader.
5. Rust selects supported tracks (H.264 video / AAC audio). Unsupported track layouts/codecs return structured unsupported errors.
6. Start boundary: nearest sync video sample at/before requested start (or first sync sample if none before). Audio start follows selected video start for A/V sync.
7. End boundary: first sample whose end >= requested end (or last sample).
8. Rust writes new MP4 via `mp4` writer, copies encoded samples, rebases `start_time` to segment start, preserves decode duration/rendering offset, flushes/finalizes.
9. Rust returns requested/actual range + bytes. Kotlin maps to `MediaEngineResult` with `actualTrimStartMs/EndMs` and `STREAM_COPY` processing path.
10. Manager validates output (non-empty, duration/range sanity) and publishes. Rust never publishes.

## Ownership

- Descriptors: Kotlin duplicates; Rust owns transferred FD.
- Session/cancellation: Rust session owns native work; Kotlin watches coroutine cancellation and calls cancel; close in finally.
- Staging/publication/history: `MediaJobManager`/`OutputFileStore` only.

## Fallback/selection

- No silent cross-engine retry.
- No silent transcode for stream-copy trim request.
- Android/Media3 trim remains registered and default.
