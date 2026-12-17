# Phase 3 Architecture

## Pipeline

1. `MediaJobManager` validates request, allocates manager-owned staging file, selects engine.
2. `RustMediaEngine` (only when explicitly registered/selected) accepts MP3 requests.
3. Kotlin opens source URI via `ContentResolver` (`content://`/`file://`/path) and duplicates the FD.
4. Duplicated FD ownership is transferred to Rust (`detachFd` -> native owned FD). Kotlin closes original PFD.
5. Rust validates request/session/state and source/staging alias safety.
6. Rust demuxes/decodes audio packets (Symphonia), converts to PCM16 mono/stereo and resamples to a Shine-supported rate when needed, encodes MP3 frames (Shine), writes only to staging path, flushes encoder/output.
7. Rust returns structured result (bytes/duration/error code/cancellation) over versioned ABI.
8. Kotlin maps result to `MediaEngineResult` / `MediaProcessingException`; on cancellation/error it cleans staging as appropriate.
9. `MediaJobManager` performs output validation/publication/terminal state/history. Rust never publishes.

## Cancellation

- Kotlin cancels the native session (`phase2_cancel_session`) and closes session in finally.
- Rust checks cancellation before work and between packet/frame boundaries.
- Cancellation is reported as cancellation (not generic failure).

## Memory bounds

- Bounded packet decode/PCM conversion buffers (per packet/frame).
- No whole-file PCM buffer.
- MP3 frames written incrementally to staging file.

## Unsupported/edge behavior

- Unsupported container/codec/channel layout/sample path -> structured unsupported/failed result.
- Invalid bitrate/request -> invalid-request error before processing.
- Source unreadable/permission denied -> structured source/permission failure.
- No trim/compress support in RustMediaEngine (selector rejects by capability).
